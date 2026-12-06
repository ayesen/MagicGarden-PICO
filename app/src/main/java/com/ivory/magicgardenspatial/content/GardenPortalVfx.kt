package com.ivory.magicgardenspatial.content

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.PortalAssets
import com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan
import com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalTuning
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
import com.pico.spatial.core.ecs.animation.MaterialTarget
import com.pico.spatial.core.ecs.animation.RepeatMode
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val TAG = "MagicGardenPortal"

/** Instrumentation-facing evidence of the portal. */
internal object GardenPortalDiagnostics {
    /** Portals made for an entry and for a leave; portals whose pass started; portals released (entities destroyed). */
    val enters = AtomicInteger()
    val leaves = AtomicInteger()
    val passes = AtomicInteger()
    val released = AtomicInteger()
    val failures = AtomicInteger()
    /** Entries that went on without a portal (no textures in time, an Ivy mode). */
    val skipped = AtomicInteger()
    /** Entities and animation resources that exist now. Both are 0 when no portal is shown. */
    val entities = AtomicInteger()
    val animations = AtomicInteger()
    /** No portal entity ever had a collider or an interactable. */
    @Volatile var inputFree = true
    /** Native readback: the swirl turned, and the disc grew, after their tweens were started. Null until checked. */
    @Volatile var spin: Boolean? = null
    @Volatile var grew: Boolean? = null
    /** Centre and turn of the last portal (session root metres), and how long the last leave took from call to return. */
    @Volatile var lastCentre: Vector3? = null
    @Volatile var lastYaw = 0f
    @Volatile var lastLeaveMs = -1L
    val live get() = enters.get() + leaves.get() - released.get()
}

private val PLAY = AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f)
private fun v(value: Float) = Vector3(value, value, value)
/** A scale of exactly 0 gives a degenerate transform; this is small enough to be invisible. */
private const val HIDDEN = 0.02f
private fun about(deg: Float): Quat { val r = Math.toRadians(deg.toDouble()) / 2; return Quat(0f, 0f, sin(r).toFloat(), cos(r).toFloat()) }

/**
 * The portal for entering and leaving the garden: a vertical disc in front of the player with a rotating
 * golden-green swirl, a glowing rim and a few sparkles. Visual only.
 *
 * - **Entities.** Textured quads under one anchor, a child of the garden scene root. No collider and no
 *   interactable, so it never takes a ray (Ivy or UI). Every quad owns its mesh and material; the textures are
 *   the shared process-level ones ([PortalAssets]) and are never closed here.
 * - **Animation.** Native tween timelines only (scale, position, rotation, material opacity); Kotlin starts and
 *   expires them. A tween is started only after the new entities were part of the enabled scene for a moment.
 *   A full turn is a sequence of rotations of at most 120 degrees.
 * - **Lifetime.** [close] stops the tweens, closes their resources and destroys the whole subtree; nothing of a
 *   portal is kept for the next one.
 *
 * Main thread only. One portal at a time.
 */
internal class GardenPortalScene(private val space: String) {
    private class Rig(val kind: String, val anchor: Entity, val mover: Entity, val scaler: Entity, val swirl: ModelEntity, val rim: ModelEntity,
        val sparks: List<Pair<Entity, ModelEntity>>, val flash: ModelEntity?, val count: Int, val createdAt: Long) {
        val controllers = mutableListOf<AnimationPlaybackController>()
        val resources = mutableListOf<AnimationResource>()
        val faded = mutableListOf<ModelEntity>()
        var startedAt = 0L
        var passingAt = 0L
        var checked = false
    }

    private var rig: Rig? = null
    val active get() = rig != null
    /** The entry portal is open and has not started to pass the player yet. */
    val opening get() = rig?.let { it.kind == "enter" && it.passingAt == 0L } == true

    private fun quad(name: String, size: Float, texture: TextureResource, opacity: Float): ModelEntity {
        val h = size / 2
        val model = MeshModel(listOf(Vector3(-h, -h, 0f), Vector3(h, -h, 0f), Vector3(h, h, 0f), Vector3(-h, h, 0f)),
            listOf(0, 1, 2, 0, 2, 3), List(4) { Vector3(0f, 0f, 1f) }, List(4) { Vector4(1f, 0f, 0f, 1f) },
            listOf(Vector2(0f, 1f), Vector2(1f, 1f), Vector2(1f, 0f), Vector2(0f, 0f)))
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(h, h, 0.002f)), name)
        val material = try {
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColorTexture(texture); setBaseColor(Color4(1f, 1f, 1f, 1f)); setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true); setDepthWrite(false); setOpacity(opacity)
            }
        } catch (e: Throwable) { mesh.close(); throw e }
        val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
        entity.setName(name)
        return entity
    }

    private fun build(kind: String, textures: PortalAssets.Textures, place: GardenPortalPlan.Place, attach: (Entity) -> Boolean): Rig? {
        check(!textures.closed) { "Portal textures closed" }
        val t = GardenPortalTuning
        val anchor = Entity().apply { setName("GardenPortal_${space}_$kind") }
        try {
            val mover = Entity().apply { setName("GardenPortalMover_$space") }
            val scaler = Entity().apply { setName("GardenPortalScaler_$space") }
            anchor.addChild(mover); mover.addChild(scaler)
            val swirl = quad("GardenPortalSwirl_$space", t.DIAMETER_M * t.SWIRL_FRACTION, textures.swirl, t.SWIRL_OPACITY)
            val rim = quad("GardenPortalRim_$space", t.DIAMETER_M / 0.86f, textures.rim, 1f) // The ring is drawn at 0.86 of the texture's half-size.
            scaler.addChild(swirl); scaler.addChild(rim)
            rim.transform().setPosition(Vector3(0f, 0f, 0.004f))
            val sparks = if (kind == "enter") GardenPortalPlan.sparks(t.SPARKS).mapIndexed { index, spark ->
                val (x, y) = GardenPortalPlan.rim(spark.angleDeg, t.DIAMETER_M / 2)
                val spot = Entity().apply { setName("GardenPortalSparkSpot_${space}_$index") }
                scaler.addChild(spot)
                spot.transform().setPosition(Vector3(x, y, 0.01f)).setScaleVector(v(HIDDEN))
                val model = quad("GardenPortalSpark_${space}_$index", t.SPARK_SIZE_M, textures.spark, 1f)
                spot.addChild(model)
                spot to model
            } else emptyList()
            val flash = if (kind == "leave") quad("GardenPortalFlash_$space", t.FLASH_SIZE_M, textures.flash, 1f).also {
                anchor.addChild(it); it.transform().setPosition(Vector3(0f, 0f, 0.02f)).setScaleVector(v(HIDDEN))
            } else null
            scaler.transform().setScaleVector(v(HIDDEN))
            val c = place.centre
            anchor.transform().setPosition(Vector3(c.x, c.y, c.z)).setQuaternion(Quat(0f, sin(place.yaw / 2), 0f, cos(place.yaw / 2)))
            if (!attach(anchor)) { anchor.destroy(); return null }
            val all = listOf(anchor, mover, scaler, swirl, rim) + sparks.flatMap { listOf(it.first, it.second) } + listOfNotNull(flash)
            if (all.any { it.components[CollisionComponent::class.java] != null || it.components[InteractableComponent::class.java] != null })
                GardenPortalDiagnostics.inputFree = false
            GardenPortalDiagnostics.entities.addAndGet(all.size)
            GardenPortalDiagnostics.lastCentre = Vector3(c.x, c.y, c.z); GardenPortalDiagnostics.lastYaw = place.yaw
            return Rig(kind, anchor, mover, scaler, swirl, rim, sparks, flash, all.size, SystemClock.uptimeMillis())
        } catch (e: Throwable) {
            try { anchor.getParent()?.removeChild(anchor); anchor.destroy() } catch (_: Exception) {}
            throw e
        }
    }

    private fun play(rig: Rig, entity: Entity, resource: AnimationResource) {
        rig.resources += resource; GardenPortalDiagnostics.animations.incrementAndGet()
        rig.controllers += entity.playAnimation(resource, PLAY)
    }
    private fun scale(name: String, from: Float, to: Float, seconds: Float, delay: Float = 0f, ease: EaseType = EaseType.LINEAR) =
        AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = name, bindTarget = AnimationBindTarget.bindScale(),
            from = v(from), to = v(to), duration = seconds, delay = delay, easeType = ease))
    /** A spin about the disc's own axis as one sequence of short rotations. The parts are closed with the rig. */
    private fun spin(rig: Rig, entity: Entity, name: String, segments: List<GardenPortalPlan.Segment>) {
        if (segments.isEmpty()) return
        val parts = segments.mapIndexed { index, s ->
            AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "${name}_$index", bindTarget = AnimationBindTarget.bindRotation(),
                from = about(s.fromDeg), to = about(s.toDeg), duration = s.seconds, easeType = EaseType.LINEAR)).also { rig.resources += it; GardenPortalDiagnostics.animations.incrementAndGet() }
        }
        play(rig, entity, AnimationResource.sequence(parts))
    }
    private fun fade(rig: Rig, model: ModelEntity, name: String, from: Float, seconds: Float) {
        play(rig, model, AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = name,
            bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = from, to = 0f, duration = seconds, easeType = EaseType.EASE_IN)))
        rig.faded += model
    }

    /**
     * Entering: makes the portal, hidden as a point. [sync] opens it a moment later and lets it pass the player
     * when the garden is ready. Returns false (and makes nothing) when it cannot be shown.
     */
    fun enter(textures: PortalAssets.Textures, place: GardenPortalPlan.Place, attach: (Entity) -> Boolean): Boolean {
        close()
        return try {
            rig = build("enter", textures, place, attach)
            (rig != null).also { if (it) { GardenPortalDiagnostics.enters.incrementAndGet(); Log.i(TAG, "GARDEN_PORTAL space=$space kind=enter state=created centre=${place.centre} yaw=${place.yaw}") } }
        } catch (e: Exception) { GardenPortalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "GARDEN_PORTAL_FAILED space=$space kind=enter stage=create", e); close(); false }
    }

    /** Call regularly. [shown]: the garden is shown; [gardenReady]: a plant has started to appear, or none will. */
    fun sync(shown: Boolean, gardenReady: Boolean) {
        val current = rig ?: return
        if (current.kind != "enter") return
        val now = SystemClock.uptimeMillis()
        val t = GardenPortalTuning
        try {
            if (!shown) { close(); return }
            if (current.startedAt == 0L) { if (now - current.createdAt >= t.SETTLE_MS) open(current, now); return }
            if (current.passingAt != 0L) { if (now - current.passingAt >= t.PASS_MS + 120) close(); return }
            if (!current.checked && now - current.startedAt >= 500) {
                current.checked = true
                val q = current.swirl.transform().quaternion
                GardenPortalDiagnostics.spin = kotlin.math.abs(q.z) > 0.02f
                GardenPortalDiagnostics.grew = current.scaler.transform().scaleVector.x > HIDDEN * 3
                Log.i(TAG, "GARDEN_PORTAL space=$space kind=enter state=open spin=${GardenPortalDiagnostics.spin} grew=${GardenPortalDiagnostics.grew} scale=${current.scaler.transform().scaleVector.x}")
            }
            if (GardenPortalPlan.pass(now - current.startedAt, gardenReady, now - current.createdAt)) pass(current, now)
        } catch (e: Exception) { GardenPortalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "GARDEN_PORTAL_FAILED space=$space kind=enter stage=sync", e); close() }
    }

    private fun open(rig: Rig, now: Long) {
        val t = GardenPortalTuning
        rig.startedAt = now
        play(rig, rig.scaler, scale("GardenPortalOpen_$space", HIDDEN, 1f, t.OPEN_MS / 1000f, ease = EaseType.EASE_OUT))
        spin(rig, rig.swirl, "GardenPortalSpin_$space", GardenPortalPlan.spin(t.TURNS.toFloat(), t.TURNS * t.TURN_S))
        spin(rig, rig.rim, "GardenPortalRimSpin_$space", GardenPortalPlan.spin(t.TURNS / t.RIM_SLOWER, t.TURNS * t.TURN_S, clockwise = true))
        val places = GardenPortalPlan.sparks(t.SPARKS)
        rig.sparks.forEachIndexed { index, (spot, model) ->
            val place = places[index]
            val (ox, oy) = GardenPortalPlan.rim(place.angleDeg, t.SPARK_DRIFT_M)
            val wait = t.OPEN_MS / 1000f * 0.5f + place.delay * t.SPARK_S
            play(rig, model, AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "GardenPortalSparkDrift_${space}_$index",
                bindTarget = AnimationBindTarget.bindPosition(), from = Vector3(0f, 0f, 0f), to = Vector3(ox, oy, t.SPARK_FORWARD_M), duration = t.SPARK_S, delay = wait,
                repeatMode = RepeatMode.RESTART, repeatCount = 100_000, easeType = EaseType.EASE_OUT)))
            // Appears at the rim, is largest half way and has shrunk away when the drift starts again.
            play(rig, spot, AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "GardenPortalSparkSize_${space}_$index",
                bindTarget = AnimationBindTarget.bindScale(), from = v(HIDDEN), to = v(1f), duration = t.SPARK_S / 2, delay = wait,
                repeatMode = RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT)))
        }
        Log.i(TAG, "GARDEN_PORTAL space=$space kind=enter state=opening sparks=${rig.sparks.size}")
    }

    /** The portal grows past the player and fades. */
    private fun pass(rig: Rig, now: Long) {
        val t = GardenPortalTuning
        rig.passingAt = now
        val seconds = t.PASS_MS / 1000f
        val size = rig.scaler.transform().scaleVector.x.coerceIn(HIDDEN, 1f)
        play(rig, rig.scaler, scale("GardenPortalPassSize_$space", size, t.PASS_SCALE, seconds, ease = EaseType.EASE_IN))
        play(rig, rig.mover, AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "GardenPortalPassMove_$space",
            bindTarget = AnimationBindTarget.bindPosition(), from = Vector3(0f, 0f, 0f), to = Vector3(0f, 0f, t.DISTANCE_M + t.PASS_BEYOND_M), duration = seconds, easeType = EaseType.EASE_IN)))
        fade(rig, rig.swirl, "GardenPortalPassFade_$space", t.SWIRL_OPACITY, seconds)
        fade(rig, rig.rim, "GardenPortalPassRimFade_$space", 1f, seconds)
        rig.sparks.forEachIndexed { index, (_, model) -> fade(rig, model, "GardenPortalPassSparkFade_${space}_$index", 1f, seconds * 0.6f) }
        GardenPortalDiagnostics.passes.incrementAndGet()
        Log.i(TAG, "GARDEN_PORTAL space=$space kind=enter state=passing openMs=${now - rig.startedAt} fromScale=$size")
    }

    /**
     * Leaving: the portal appears in front of the player, spins faster, shrinks to a point and ends in a small
     * flash. Suspends for [GardenPortalTuning.LEAVE_TOTAL_MS] and returns with everything destroyed. [started] is
     * called when the closing begins (the leave sound). Returns false when no portal could be shown (no wait then).
     */
    suspend fun leave(textures: PortalAssets.Textures?, place: GardenPortalPlan.Place, attach: (Entity) -> Boolean, started: () -> Unit): Boolean {
        close()
        val begun = SystemClock.uptimeMillis()
        val t = GardenPortalTuning
        var cued = false
        try {
            val made = textures?.takeIf { !it.closed }?.let { build("leave", it, place, attach) }
            if (made == null) { started(); cued = true; return false }
            rig = made
            GardenPortalDiagnostics.leaves.incrementAndGet()
            Log.i(TAG, "GARDEN_PORTAL space=$space kind=leave state=created centre=${place.centre} yaw=${place.yaw}")
            delay(t.LEAVE_SETTLE_MS)
            if (rig !== made) return false
            made.startedAt = SystemClock.uptimeMillis()
            val appear = t.LEAVE_APPEAR_MS / 1000f; val shut = t.LEAVE_CLOSE_MS / 1000f; val flash = t.FLASH_MS / 1000f
            val grow = scale("GardenPortalLeaveIn_$space", HIDDEN, 1f, appear, ease = EaseType.EASE_OUT)
            val shrink = scale("GardenPortalLeaveOut_$space", 1f, HIDDEN, shut, ease = EaseType.EASE_IN)
            made.resources += grow; made.resources += shrink; GardenPortalDiagnostics.animations.addAndGet(2)
            play(made, made.scaler, AnimationResource.sequence(listOf(grow, shrink)))
            spin(made, made.swirl, "GardenPortalLeaveSpin_$space", GardenPortalPlan.spin(t.LEAVE_TURNS, appear + shut, t.LEAVE_ACCELERATION))
            made.flash?.let { glow ->
                val up = scale("GardenPortalFlashIn_$space", HIDDEN, 1f, flash / 2, delay = appear + shut - flash / 2, ease = EaseType.EASE_OUT)
                val down = scale("GardenPortalFlashOut_$space", 1f, HIDDEN, flash / 2, ease = EaseType.EASE_IN)
                made.resources += up; made.resources += down; GardenPortalDiagnostics.animations.addAndGet(2)
                play(made, glow, AnimationResource.sequence(listOf(up, down)))
            }
            started(); cued = true
            Log.i(TAG, "GARDEN_PORTAL space=$space kind=leave state=closing")
            delay(t.LEAVE_APPEAR_MS + t.LEAVE_CLOSE_MS + t.FLASH_MS / 2)
            return true
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) {
            GardenPortalDiagnostics.failures.incrementAndGet(); Log.w(TAG, "GARDEN_PORTAL_FAILED space=$space kind=leave", e)
            if (!cued) started()
            return false
        } finally {
            close()
            GardenPortalDiagnostics.lastLeaveMs = SystemClock.uptimeMillis() - begun
        }
    }

    /** Stops every tween, closes the animation resources and destroys every entity of the portal. Idempotent. */
    fun close() {
        val old = rig ?: return
        rig = null
        for (controller in old.controllers) try { controller.stop() } catch (e: Exception) { Log.w(TAG, "GARDEN_PORTAL_STOP_FAILED space=$space", e) }
        for (resource in old.resources) try { resource.close() } catch (_: Exception) {}
        GardenPortalDiagnostics.animations.addAndGet(-old.resources.size)
        old.controllers.clear(); old.resources.clear()
        try { old.anchor.enabled = false; old.anchor.getParent()?.removeChild(old.anchor); old.anchor.destroy() }
        catch (e: Exception) { Log.w(TAG, "GARDEN_PORTAL_DESTROY_FAILED space=$space", e) }
        GardenPortalDiagnostics.entities.addAndGet(-old.count)
        GardenPortalDiagnostics.released.incrementAndGet()
        Log.i(TAG, "GARDEN_PORTAL space=$space kind=${old.kind} state=released livedMs=${SystemClock.uptimeMillis() - old.createdAt}")
    }
}
