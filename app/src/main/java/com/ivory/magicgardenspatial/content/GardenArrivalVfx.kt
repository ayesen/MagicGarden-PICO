package com.ivory.magicgardenspatial.content

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalPlan
import com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalTuning
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.animation.AnimationBindTarget
import com.pico.spatial.core.ecs.animation.AnimationPlayConfig
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.animation.AnimationTransitionMode
import com.pico.spatial.core.ecs.animation.EaseType
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "MagicGardenArrival"

/** Instrumentation-facing evidence of the enter-garden transition. */
internal object GardenArrivalDiagnostics {
    /** Workspace send-offs started (stars created around the Magic Tree). */
    val sendOffs = AtomicInteger()
    /** Plants wrapped for growth, by type name. */
    val prepared = ConcurrentHashMap<String, AtomicInteger>()
    /** Growths confirmed running by native scale readback, by type name. */
    val confirmed = ConcurrentHashMap<String, AtomicInteger>()
    /** Growths ended, by type name, with the reason of the last one ("done", "forced", "interrupted:..."). */
    val finished = ConcurrentHashMap<String, String>()
    /** Scale of the growth pivot after the last end, by type name; always 1. */
    val restScale = ConcurrentHashMap<String, Float>()
    /** Plants currently small or growing. */
    val arriving = ConcurrentHashMap.newKeySet<String>()
    /** Native readback: no star or pivot entity has a collider or an interactable. */
    @Volatile var inputFree = true
    val bursts = AtomicInteger()
    val burstsClosed = AtomicInteger()
    val failures = AtomicInteger()
    /** Plant types in the order they were admitted, over all garden entries of this process. */
    val order = java.util.concurrent.CopyOnWriteArrayList<String>()
    /** Times the "Growing your garden…" hint was shown. */
    val hints = AtomicInteger()
    fun count(map: ConcurrentHashMap<String, AtomicInteger>, key: String) { map.getOrPut(key) { AtomicInteger() }.incrementAndGet() }
}

private val PLAY = AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f)
private fun v(value: Float) = Vector3(value, value, value)
/** A scale of exactly 0 gives a degenerate transform; this is small enough to be invisible. */
private const val HIDDEN = 0.02f

/** One gold four-point star entity with its own mesh and its own material. */
private fun goldStar(name: String, size: Float): ModelEntity {
    val mesh = MeshResource.createWithMeshModel(GuideSparkleScene.model(size), BoundingBox(Vector3(0f, 0f, 0f),
        Vector3(size / 2, size / 2, size / 2)), name)
    val material = try {
        UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
            // GardenPalette.MagicGold (#EFCB80).
            setBaseColor(Color4(0xEF / 255f, 0xCB / 255f, 0x80 / 255f, 1f)); setCullingMode(MaterialCullingMode.NONE)
            setDepthTest(true); setDepthWrite(false); setOpacity(GardenArrivalTuning.STAR_OPACITY)
        }
    } catch (e: Throwable) { mesh.close(); throw e }
    val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
    entity.setName(name)
    return entity
}

/**
 * A one-shot ring of small gold four-point stars that rise beside a plant and fade by shrinking. Visual only:
 * no collider, no interactable. Children of [parent] (a plant root), so they follow the plant. Every star owns
 * its own mesh and material; [close] stops the tweens, closes their resources and destroys the subtree.
 *
 * The SDK drops `playAnimation` on an entity that is not yet part of the enabled scene, so the stars are
 * created hidden (tiny) and [start] is called on a later poll. Main thread only.
 */
private class StarBurst(private val label: String, parent: Entity, bounds: BoundingBox, count: Int, private val size: Float,
    private val rise: Float, private val ms: Long) {
    private class Star(val spot: Entity, val model: ModelEntity, val delay: Float)
    private val anchor = Entity().apply { setName("ArrivalStars_$label") }
    private val stars = mutableListOf<Star>()
    private val controllers = mutableListOf<AnimationPlaybackController>()
    private val resources = mutableListOf<AnimationResource>()
    val createdAt = SystemClock.uptimeMillis()
    var startedAt = 0L; private set
    private var closed = false

    init {
        try {
            val bottom = bounds.center.y - bounds.size.y / 2
            GardenArrivalPlan.spots(count).forEachIndexed { index, place ->
                val (dx, dz) = GardenArrivalPlan.offset(place, bounds.size.x / 2, bounds.size.z / 2, GardenArrivalTuning.STAR_GAP_M + size / 2)
                val spot = Entity().apply { setName("ArrivalStarSpot_${label}_$index") }
                anchor.addChild(spot)
                spot.transform().setPosition(Vector3(bounds.center.x + dx, bottom + place.height * bounds.size.y, bounds.center.z + dz))
                    .setScaleVector(v(HIDDEN))
                val model = star(index)
                spot.addChild(model)
                stars += Star(spot, model, place.delay)
            }
            parent.addChild(anchor)
            if ((stars.flatMap { listOf(it.spot, it.model) } + anchor).any {
                    it.components[CollisionComponent::class.java] != null || it.components[InteractableComponent::class.java] != null })
                GardenArrivalDiagnostics.inputFree = false
            GardenArrivalDiagnostics.bursts.incrementAndGet()
        } catch (e: Throwable) {
            try { anchor.getParent()?.removeChild(anchor); anchor.destroy() } catch (_: Exception) {}
            throw e
        }
    }

    private fun star(index: Int) = goldStar("ArrivalStar_${label}_$index", size)

    val started get() = startedAt != 0L
    fun expired(now: Long) = started && now - startedAt >= ms + 300

    /** Each star appears, rises and shrinks away; the stars start one shortly after another. */
    fun start(now: Long) {
        if (closed || started) return
        startedAt = now
        val seconds = ms / 1000f
        fun tween(name: String, target: AnimationBindTarget, from: Vector3, to: Vector3, duration: Float, delay: Float, ease: EaseType) =
            AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = name, bindTarget = target,
                from = from, to = to, duration = duration, delay = delay, easeType = ease)).also { resources += it }
        stars.forEachIndexed { index, star ->
            val wait = star.delay * seconds * 0.3f
            val life = seconds * 0.7f
            controllers += star.model.playAnimation(tween("ArrivalStarRise_${label}_$index", AnimationBindTarget.bindPosition(),
                Vector3(0f, 0f, 0f), Vector3(0f, rise, 0f), life, wait, EaseType.EASE_OUT), PLAY)
            val appear = tween("ArrivalStarIn_${label}_$index", AnimationBindTarget.bindScale(), v(HIDDEN), v(1f), life * 0.3f, wait, EaseType.EASE_OUT)
            val fade = tween("ArrivalStarOut_${label}_$index", AnimationBindTarget.bindScale(), v(1f), v(HIDDEN), life * 0.7f, 0f, EaseType.EASE_IN)
            controllers += star.spot.playAnimation(AnimationResource.sequence(listOf(appear, fade)).also { resources += it }, PLAY)
        }
    }

    /** True once a started star has left its rest position or size (native readback). */
    fun moving() = stars.any { it.model.transform().position.y > rise * 0.02f || it.spot.transform().scaleVector.x > HIDDEN * 1.5f }

    fun close() {
        if (closed) return
        closed = true
        for (controller in controllers) try { controller.stop() } catch (e: Exception) { Log.w(TAG, "ARRIVAL_STAR_STOP_FAILED label=$label", e) }
        for (resource in resources) try { resource.close() } catch (_: Exception) {}
        controllers.clear(); resources.clear()
        try { anchor.enabled = false; anchor.getParent()?.removeChild(anchor); anchor.destroy() }
        catch (e: Exception) { Log.w(TAG, "ARRIVAL_STAR_DESTROY_FAILED label=$label", e) }
        GardenArrivalDiagnostics.burstsClosed.incrementAndGet()
    }
}

/**
 * Workspace half of the enter-garden transition: gold stars rise around the Magic Tree while the menu shows
 * "Opening the garden…". Visual only. The owner calls [sync] regularly and [close] before the scene is destroyed.
 */
internal class GardenSendOffScene {
    private var burst: StarBurst? = null

    fun play(tree: SpatialObjectInstance?) {
        close()
        tree ?: return
        if (!tree.root.enabled) return
        try {
            val bounds = tree.visualBounds(tree.root)
            if (bounds.isEmpty()) return
            val t = GardenArrivalTuning
            burst = StarBurst("SendOff", tree.root, bounds, t.SEND_OFF_STARS, t.SEND_OFF_SIZE_M, t.SEND_OFF_RISE_M, t.SEND_OFF_MS)
            GardenArrivalDiagnostics.sendOffs.incrementAndGet()
            Log.i(TAG, "GARDEN_SEND_OFF stars=${t.SEND_OFF_STARS} holdMs=${t.SEND_OFF_HOLD_MS}")
        } catch (e: Exception) { GardenArrivalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "GARDEN_SEND_OFF_FAILED", e) }
    }

    /** [shown] is false once the Workspace is hidden: the stars are released, not kept for the return. */
    fun sync(shown: Boolean) {
        val current = burst ?: return
        val now = SystemClock.uptimeMillis()
        try {
            if (!shown || current.expired(now)) { close(); return }
            if (!current.started && now - current.createdAt >= SEND_OFF_SETTLE_MS) current.start(now)
        } catch (e: Exception) { GardenArrivalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "GARDEN_SEND_OFF_FAILED stage=sync", e); close() }
    }

    fun close() { burst?.close(); burst = null }

    private companion object { const val SEND_OFF_SETTLE_MS = 80L }
}

/**
 * Garden half of the enter-garden transition: each core plant starts small and grows to its size on a native
 * scale tween, with a short burst of stars, one plant after another. Visual only.
 *
 * - **What is scaled.** Not the plant root: its transform is the saved pose, and its collider, panels and
 *   anchors hang under it. [prepare] puts a pivot entity at the bottom centre of the plant's visual, moves the
 *   visual under it with the same placement, and scales the pivot. The pivot stays (at scale 1) afterwards.
 *   The plant's saved pose, collider and hit targets are never touched.
 * - **Never left small.** The pivot returns to exactly 1 when the growth ends, when the tween cannot be
 *   confirmed by native readback, on any error, when the plant or the space is hidden, when the plant is
 *   dragged, when an Ivy tool starts and on [close].
 * - **Bounds.** While a plant is small its visual bounds are small. [arriving] tells the owner, which hides
 *   that plant's panels and holds surface placement until the growth has ended.
 *
 * Main thread only. [prepare] is called in the same Main slice that admits the plant, before a frame shows it.
 */
internal class PlantArrivalScene(private val space: String,
    /** Multiplies the star size and rise (Workspace plants are smaller). */
    private val starScale: Float = 1f, private val changed: (Set<SpatialObjectType>) -> Unit) {
    /** Diagnostics of the garden keep their plain type names; another space's entries carry its name. */
    private val prefix = if (space == "Full") "" else "$space:"
    private class Growth(val plant: SpatialObjectInstance, val pivot: Entity, val startAt: Long, val burst: StarBurst?) {
        val controllers = mutableListOf<AnimationPlaybackController>()
        val resources = mutableListOf<AnimationResource>()
        var startedAt = 0L
        var starts = 0
        var confirmed = false
    }

    private val growths = LinkedHashMap<String, Growth>()
    private val bursts = mutableListOf<StarBurst>()
    private var previousStart: Long? = null
    private var closed = false
    /** True once a plant of this entry is visible: its growth has started, or it was admitted without one. */
    var begun = false; private set
    /**
     * v1.1 portal: no growth starts before this time (uptime milliseconds). The entry portal sets it so that the
     * plants grow in when the portal has opened. 0 = no hold. Bounded by the caller; never a reason to keep a plant small.
     */
    @Volatile var holdUntil = 0L

    val arriving: Set<SpatialObjectType> get() = growths.values.map { it.plant.type }.toSet()

    fun prepare(plant: SpatialObjectInstance) {
        if (closed || growths.containsKey(plant.id)) return
        GardenArrivalDiagnostics.order += prefix + plant.type.name
        try { wrap(plant) } finally { if (!growths.containsKey(plant.id) && plant.root.enabled) begun = true }
    }

    private fun wrap(plant: SpatialObjectInstance) {
        val visual = plant.visual ?: return
        if (!plant.root.enabled) return // A plant that is hidden (not unlocked yet) does not grow in.
        val name = prefix + plant.type.name
        var pivot: Entity? = null
        try {
            val bounds = visual.getVisualBounds(plant.root, true, true)
            if (bounds.isEmpty()) return
            val base = Vector3(bounds.center.x, bounds.center.y - bounds.size.y / 2, bounds.center.z)
            val at = visual.transform().position
            val scale = visual.transform().scaleVector
            val made = Entity().apply { setName("PlantArrivalPivot_$name") }
            pivot = made
            plant.root.addChild(made)
            made.transform().setPosition(base)
            made.addChild(visual)
            // The same placement as before, now expressed under the pivot (which has no rotation and scale 1).
            visual.transform().setPosition(at - base).setScaleVector(scale)
            val after = visual.getVisualBounds(plant.root, true, true)
            check((after.center - bounds.center).let { kotlin.math.abs(it.x) + kotlin.math.abs(it.y) + kotlin.math.abs(it.z) } < 0.002f &&
                kotlin.math.abs(after.size.y - bounds.size.y) < 0.002f) { "Visual moved when wrapped: $bounds -> $after" }
            made.transform().setScaleVector(v(GardenArrivalTuning.GROW_START_SCALE))
            if (made.components[CollisionComponent::class.java] != null || made.components[InteractableComponent::class.java] != null)
                GardenArrivalDiagnostics.inputFree = false
            val t = GardenArrivalTuning
            val burst = try { StarBurst("${space}_${plant.type.name}", plant.root, bounds, t.BURST_STARS, t.BURST_SIZE_M * starScale, t.BURST_RISE_M * starScale, t.BURST_MS) }
                catch (e: Exception) { GardenArrivalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "PLANT_ARRIVAL_STARS_FAILED type=$name", e); null }
            val now = SystemClock.uptimeMillis()
            val startAt = GardenArrivalPlan.startAt(now, previousStart)
            previousStart = startAt
            growths[plant.id] = Growth(plant, made, startAt, burst)
            GardenArrivalDiagnostics.count(GardenArrivalDiagnostics.prepared, name)
            GardenArrivalDiagnostics.arriving += name
            Log.i(TAG, "PLANT_ARRIVAL_PREPARED space=$space type=$name startInMs=${startAt - now} bounds=$bounds")
            changed(arriving)
        } catch (e: Exception) {
            GardenArrivalDiagnostics.failures.incrementAndGet()
            Log.w(TAG, "PLANT_ARRIVAL_FAILED space=$space type=$name stage=prepare", e)
            try { pivot?.transform()?.setScaleVector(v(1f)) } catch (_: Exception) {}
        }
    }

    /** [shown] is false while the space is hidden; [draggingId] is the plant in the player's hand, if any. */
    fun sync(shown: Boolean, draggingId: String?, painting: Boolean) {
        val now = SystemClock.uptimeMillis()
        bursts.removeAll { burst -> (!shown || burst.expired(now)).also { if (it) burst.close() } }
        for (growth in growths.values.toList()) try {
            when {
                !shown -> finish(growth, "interrupted:hidden")
                !growth.plant.root.enabled -> finish(growth, "interrupted:plant_hidden")
                painting -> finish(growth, "interrupted:ivy")
                draggingId == growth.plant.id -> finish(growth, "interrupted:drag")
                growth.startedAt == 0L -> if (now >= maxOf(growth.startAt, holdUntil)) start(growth, now)
                now - growth.startedAt >= GardenArrivalTuning.GROW_MS + END_MARGIN_MS -> finish(growth, "done")
                !growth.confirmed && now - growth.startedAt >= CONFIRM_AFTER_MS -> {
                    if (growth.pivot.transform().scaleVector.x > GardenArrivalTuning.GROW_START_SCALE * 1.5f) {
                        growth.confirmed = true
                        GardenArrivalDiagnostics.count(GardenArrivalDiagnostics.confirmed, prefix + growth.plant.type.name)
                        Log.i(TAG, "PLANT_ARRIVAL_GROWING space=$space type=${growth.plant.type} confirmed=true starts=${growth.starts} starsMoving=${growth.burst?.moving()}")
                    } else if (growth.starts < MAX_STARTS) {
                        Log.w(TAG, "PLANT_ARRIVAL_GROWING space=$space type=${growth.plant.type} confirmed=false starts=${growth.starts} retry=true")
                        stop(growth); start(growth, now)
                    } else finish(growth, "forced")
                }
            }
        } catch (e: Exception) {
            GardenArrivalDiagnostics.failures.incrementAndGet()
            Log.w(TAG, "PLANT_ARRIVAL_FAILED space=$space type=${growth.plant.type} stage=sync", e)
            finish(growth, "forced")
        }
    }

    /** Ends every growth now at full size (a drag or an Ivy tool is starting). */
    fun finishAll(reason: String) { for (growth in growths.values.toList()) finish(growth, "interrupted:$reason") }

    fun close() {
        if (closed) return
        finishAll("closed"); closed = true
        bursts.forEach { it.close() }; bursts.clear()
    }

    private fun start(growth: Growth, now: Long) {
        val t = GardenArrivalTuning
        growth.starts++; growth.startedAt = now; begun = true
        fun scale(name: String, from: Float, to: Float, seconds: Float, ease: EaseType) =
            AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = name, bindTarget = AnimationBindTarget.bindScale(),
                from = v(from), to = v(to), duration = seconds, easeType = ease)).also { growth.resources += it }
        val total = t.GROW_MS / 1000f
        val label = "PlantArrival_${space}_${growth.plant.type.name}"
        val resource = if (t.GROW_OVERSHOOT > 1.001f) AnimationResource.sequence(listOf(
            scale("${label}_grow", t.GROW_START_SCALE, t.GROW_OVERSHOOT, total * 0.72f, EaseType.EASE_OUT_CUBIC),
            scale("${label}_settle", t.GROW_OVERSHOOT, 1f, total * 0.28f, EaseType.EASE_INOUT))).also { growth.resources += it }
        else scale("${label}_grow", t.GROW_START_SCALE, 1f, total, EaseType.EASE_OUT_CUBIC)
        growth.controllers += growth.pivot.playAnimation(resource, PLAY)
        growth.burst?.takeIf { !it.started }?.let { try { it.start(now) } catch (e: Exception) { Log.w(TAG, "PLANT_ARRIVAL_STARS_FAILED type=${growth.plant.type} stage=start", e) } }
        Log.i(TAG, "PLANT_ARRIVAL_START space=$space type=${growth.plant.type} start=${growth.starts} ms=${t.GROW_MS}")
    }

    private fun stop(growth: Growth) {
        for (controller in growth.controllers) try { controller.stop() } catch (e: Exception) { Log.w(TAG, "PLANT_ARRIVAL_STOP_FAILED type=${growth.plant.type}", e) }
        for (resource in growth.resources) try { resource.close() } catch (_: Exception) {}
        growth.controllers.clear(); growth.resources.clear()
    }

    private fun finish(growth: Growth, reason: String) {
        if (growths.remove(growth.plant.id) == null) return
        val name = prefix + growth.plant.type.name
        stop(growth)
        try { growth.pivot.transform().setScaleVector(v(1f)) } catch (e: Exception) { Log.e(TAG, "PLANT_ARRIVAL_RESTORE_FAILED type=$name", e) }
        // A finished growth leaves its stars to end on their own; an interrupted one takes them away.
        growth.burst?.let { if (reason == "done" && !closed) bursts += it else it.close() }
        val rest = try { growth.pivot.transform().scaleVector.x } catch (_: Exception) { Float.NaN }
        GardenArrivalDiagnostics.finished[name] = reason
        GardenArrivalDiagnostics.restScale[name] = rest
        GardenArrivalDiagnostics.arriving -= name
        Log.i(TAG, "PLANT_ARRIVAL_END space=$space type=$name reason=$reason confirmed=${growth.confirmed} scale=$rest")
        changed(arriving)
    }

    private companion object {
        const val CONFIRM_AFTER_MS = 250L
        const val END_MARGIN_MS = 150L
        const val MAX_STARTS = 2
    }
}

/** Workspace grow-in: the plants that have already grown in during this app run. In memory only. */
internal object SharedArrivalSeen {
    private val ids = java.util.Collections.synchronizedSet(HashSet<String>())
    /** True the first time [id] is asked for. */
    fun first(id: String): Boolean = ids.add(id)
    val count: Int get() = ids.size
}
