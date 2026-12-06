package com.ivory.magicgardenspatial.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.MeadowAssets
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalPlan
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowLook
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowPlan
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowTuning
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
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
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val TAG = "MagicGardenMeadow"

/** Instrumentation-facing evidence of the meadow. It cannot say how the meadow looks. */
internal object MagicMeadowDiagnostics {
    val created = AtomicInteger()
    val released = AtomicInteger()
    /** Growth steps started, and those confirmed running by native scale readback. */
    val grows = AtomicInteger()
    val confirmed = AtomicInteger()
    val hides = AtomicInteger()
    val failures = AtomicInteger()
    /** Radius the meadow has settled at; 0 while hidden or growing from nothing. */
    @Volatile var radius = 0f
    @Volatile var rings = 0
    @Volatile var growing = false
    /** Native readback after the last settle: edge length of the ground quad and scale of each tuft ring. */
    @Volatile var groundSize = 0f
    @Volatile var ringScales: List<Float> = emptyList()
    @Volatile var centre: SurfacePoint? = null
    /** Native readback: no meadow entity has a collider or an interactable. */
    @Volatile var inputFree = true
    @Volatile var entities = 0
    @Volatile var ringNodes = 0
    /** Milliseconds of the last load: texture decode (IO worker), tufts model, and the Main slice that builds the entities. */
    @Volatile var textureMs = 0L
    @Volatile var modelMs = 0L
    @Volatile var buildMs = 0L
    /** The "Room meadow" setting as the garden last applied it (always true in the Immersive Garden). */
    @Volatile var settingOn = true
    /** v1.1 final look: the meadow's own ground picture is used (false: the grass picture, when its own failed). */
    @Volatile var magicGround = false
    /** Flower models and built flowers made, and the flower groups shown (one per tuft ring). */
    @Volatile var kitFlowers = 0
    @Volatile var builtFlowers = 0
    @Volatile var flowerRings = 0
    /** Native readback after the last settle: the height scale of each shown tuft ring, and the scale of each flower group. */
    @Volatile var ringHeights: List<Float> = emptyList()
    @Volatile var flowerScales: List<Float> = emptyList()
}

/**
 * v1.1 Magic Meadow: a painted round ground and a few low-poly grass tufts on the detected floor around the
 * Full Space Magic Tree. Display only.
 *
 * - **Entities.** One anchor under the garden scene root, one ground quad (own mesh, material and texture) and
 *   one clone of the tufts model with its ring nodes. No collider and no interactable anywhere, so no ray, plant
 *   drag, Ivy stroke or panel bar can meet it.
 * - **Growth.** The ground spreads from the centre on a native scale tween and each new tuft ring rises after
 *   it. Tweens are started only once the anchor has been enabled for a moment (the SDK drops `playAnimation` on
 *   entities that are not in the enabled scene). When a step has ended the exact end values are written, the
 *   tweens are closed, and nothing runs until the next change.
 * - **Hidden.** With no target (no floor, tree held or not standing on the floor, space hidden) the anchor is
 *   disabled. A meadow that comes back grows in from its centre.
 *
 * Main thread only. The owner calls [sync] a few times per second and [close] before the scene is destroyed.
 */
internal class MagicMeadowScene(private val space: String) {
    private class Rig(val anchor: Entity, val ground: ModelEntity, val texture: MeadowAssets.Ground?, val magic: TextureResource?, val holder: Entity, val rings: List<Entity>,
        /** v1.1 final look: one group of flowers per tuft ring (empty when they could not be made), shown with its ring. */
        val extras: List<Entity>, val graded: Boolean) {
        var extrasShown = 0
        val controllers = mutableListOf<AnimationPlaybackController>()
        val resources = mutableListOf<AnimationResource>()
        var centre: SurfacePoint? = null
        var radius = 0f
        var ringsShown = 0
        var enabledAt = 0L
        var growUntil = 0L
        var growFromSize = 0f
        var checkAt = 0L
        var checked = false
    }

    private var rig: Rig? = null
    private var closed = false
    val ready get() = rig != null

    /**
     * Creates the hidden rig. Never throws except for cancellation: a failure is logged and the garden simply has
     * no meadow. [attach] puts the anchor under the garden scene root and returns false for a stale scene.
     */
    suspend fun load(context: Context, loader: AssetModelLoader, attach: (Entity) -> Boolean) {
        if (rig != null || closed) return
        val d = MagicMeadowDiagnostics
        var owned: MeadowAssets.Ground? = null
        var magic: TextureResource? = null
        var model: Entity? = null
        var anchor: Entity? = null
        try {
            val t0 = SystemClock.elapsedRealtime()
            // The shared painted-grass texture (one per process, reference counted: the Grass Patches use it too).
            // v1.1 final: the meadow's own ground picture; the grass picture when that cannot be loaded.
            magic = try { MeadowAssets.loadMagic(context) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.w(TAG, "MEADOW_MAGIC_GROUND_FAILED space=$space", e); null }
            val held = if (magic == null) MeadowAssets.acquire(context).also { owned = it } else null
            val texture = magic ?: held!!.texture
            currentCoroutineContext().ensureActive()
            val flowerTemplates = try { GrassPatchKit.kitFlowerTemplates(context, loader) } catch (e: CancellationException) { throw e } catch (e: Throwable) { Log.w(TAG, "MEADOW_FLOWER_MODELS_UNAVAILABLE space=$space", e); null }
            currentCoroutineContext().ensureActive()
            val t1 = SystemClock.elapsedRealtime()
            model = loader.instantiate(SpatialAssetCatalog.MeadowTufts)
            currentCoroutineContext().ensureActive()
            val t2 = SystemClock.elapsedRealtime()
            if (closed) throw CancellationException("Meadow closed while loading")
            val made = Entity().apply { setName("MagicMeadow_$space"); enabled = false }
            anchor = made
            val ground = ground(texture)
            made.addChild(ground)
            ground.transform().setPosition(Vector3(0f, MagicMeadowTuning.LIFT_M, 0f)).setScaleVector(Vector3(HIDDEN_SIZE, 1f, HIDDEN_SIZE))
            val holder = Entity().apply { setName("MagicMeadowTufts_$space") }
            made.addChild(holder)
            holder.transform().setScaleVector(v(MagicMeadowPlan.tuftsScale))
            holder.addChild(model)
            val all = mutableListOf<Entity>()
            fun walk(e: Entity) { all += e; e.getChildren().forEach(::walk) }
            walk(made)
            // Imported nodes stay visual: nothing in the meadow may take a ray.
            for (e in all) {
                if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
                if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
            }
            val named = MagicMeadowTuning.RING_OUTER_M.indices.map { i -> all.firstOrNull { it.getName() == "Ring_$i" } }
            // Without the ring nodes the whole tufts model is one ring that is shown from the second size on.
            val rings = if (named.all { it != null }) named.filterNotNull() else listOf(model)
            rings.forEach { it.transform().setScaleVector(v(HIDDEN)) }
            val graded = named.all { it != null }
            // Flowers, one group per ring. A failure leaves the meadow without them.
            val extras = try { flowers(made, flowerTemplates) } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                d.failures.incrementAndGet(); Log.w(TAG, "MEADOW_FLOWERS_FAILED space=$space", e)
                made.getChildren().filter { it.getName().startsWith("MagicMeadowFlowers_") }.forEach { runCatching { made.removeChild(it); it.destroy() } }
                d.kitFlowers = 0; d.builtFlowers = 0; emptyList()
            }
            d.flowerRings = extras.size; d.magicGround = magic != null
            all.clear(); walk(made)
            if (closed) throw CancellationException("Meadow closed while loading")
            if (!attach(made)) throw CancellationException("Stale garden scene")
            d.inputFree = all.none { it.components[CollisionComponent::class.java] != null || it.components[InteractableComponent::class.java] != null }
            d.entities = all.size; d.ringNodes = named.count { it != null }
            d.textureMs = t1 - t0; d.modelMs = t2 - t1; d.buildMs = SystemClock.elapsedRealtime() - t2
            rig = Rig(made, ground, held, magic, holder, rings, extras, graded); owned = null; magic = null
            d.created.incrementAndGet()
            Log.i(TAG, "MEADOW_READY space=$space textureMs=${d.textureMs} modelMs=${d.modelMs} buildMs=${d.buildMs} entities=${d.entities} " +
                "ringNodes=${d.ringNodes} models=${all.count { it.components[ModelComponent::class.java] != null }} inputFree=${d.inputFree}")
        } catch (e: Throwable) {
            try { (anchor ?: model)?.let { it.getParent()?.removeChild(it); it.destroy() } } catch (_: Exception) {}
            if (anchor != null && model != null && model.getParent() == null) try { model.destroy() } catch (_: Exception) {}
            try { owned?.let(MeadowAssets::release) } catch (_: Exception) {}
            try { magic?.let(MeadowAssets::closeMagic) } catch (_: Exception) {}
            if (e is CancellationException) throw e
            d.failures.incrementAndGet()
            Log.w(TAG, "MEADOW_LOAD_FAILED space=$space", e)
        }
    }

    /** [target] null hides the meadow. Cheap when nothing changed: a few comparisons, no native call. */
    fun sync(target: MagicMeadowPlan.Target?) {
        val r = rig ?: return
        val now = SystemClock.uptimeMillis()
        try {
            if (target == null) { if (r.enabledAt != 0L) hide(r, "no_target"); return }
            val at = r.centre
            if (r.enabledAt != 0L && at != null) {
                if (abs(at.x - target.centre.x) + abs(at.z - target.centre.z) > MagicMeadowTuning.MOVE_EPSILON_M) hide(r, "tree_moved")
                else if (abs(at.y - target.centre.y) > FLOOR_EPSILON_M) {
                    // The floor estimate changed under a tree that did not move: follow it, no new growth.
                    r.centre = SurfacePoint(at.x, target.centre.y, at.z)
                    r.anchor.transform().setPosition(Vector3(at.x, target.centre.y, at.z))
                    MagicMeadowDiagnostics.centre = r.centre
                }
            }
            if (r.enabledAt == 0L) {
                rest(r, 0f, 0)
                r.centre = target.centre
                r.anchor.transform().setPosition(Vector3(target.centre.x, target.centre.y, target.centre.z))
                r.anchor.enabled = true; r.enabledAt = now
                MagicMeadowDiagnostics.centre = target.centre
                return // The tweens start on a later sync, once the entities are part of the enabled scene.
            }
            if (r.growUntil != 0L) {
                if (!r.checked && now >= r.checkAt) {
                    r.checked = true
                    val moving = abs(r.ground.transform().scaleVector.x - r.growFromSize) > 0.002f
                    if (moving) MagicMeadowDiagnostics.confirmed.incrementAndGet()
                    Log.i(TAG, "MEADOW_GROWING space=$space confirmed=$moving groundSize=${r.ground.transform().scaleVector.x} from=${r.growFromSize}")
                }
                if (now >= r.growUntil) settle(r)
                return
            }
            if (now - r.enabledAt < GardenArrivalPlan.SETTLE_MS) return
            if (abs(target.radius - r.radius) > 0.005f) grow(r, target.radius, now)
        } catch (e: Exception) {
            MagicMeadowDiagnostics.failures.incrementAndGet()
            Log.w(TAG, "MEADOW_FAILED space=$space stage=sync", e)
            release(r)
        }
    }

    fun close() { closed = true; rig?.let(::release) }

    private fun grow(r: Rig, radius: Float, now: Long) {
        val t = MagicMeadowTuning
        stop(r)
        val fromSize = r.ground.transform().scaleVector.x
        val toSize = MagicMeadowPlan.groundSize(radius)
        play(r, r.ground, "MeadowGround_$space", Vector3(fromSize, 1f, fromSize), Vector3(toSize, 1f, toSize), t.GROW_MS, 0L, EaseType.EASE_OUT_CUBIC)
        val want = wanted(r, radius)
        var end = t.GROW_MS
        var rising = 0
        r.rings.forEachIndexed { i, ring ->
            val shown = i < r.ringsShown
            val show = i < want
            if (show && !shown) {
                val delay = t.RING_DELAY_MS + 180L * rising++
                play(r, ring, "MeadowRing${i}_$space", v(HIDDEN), full(r, i), t.RING_MS, delay, EaseType.EASE_OUT_CUBIC)
                end = maxOf(end, delay + t.RING_MS)
            } else if (!show && shown) play(r, ring, "MeadowRing${i}_$space", full(r, i), v(HIDDEN), 300L, 0L, EaseType.EASE_IN)
        }
        // The flowers of a ring rise a moment after its grass.
        val flowersWanted = minOf(MagicMeadowPlan.rings(radius), r.extras.size)
        var opening = 0
        r.extras.forEachIndexed { i, group ->
            val shown = i < r.extrasShown
            val show = i < flowersWanted
            if (show && !shown) {
                val delay = t.RING_DELAY_MS + 250L + 180L * opening++
                play(r, group, "MeadowFlowers${i}_$space", v(HIDDEN), v(1f), t.RING_MS, delay, EaseType.EASE_OUT_CUBIC)
                end = maxOf(end, delay + t.RING_MS)
            } else if (!show && shown) play(r, group, "MeadowFlowers${i}_$space", v(1f), v(HIDDEN), 300L, 0L, EaseType.EASE_IN)
        }
        r.extrasShown = flowersWanted
        r.growFromSize = fromSize; r.radius = radius; r.ringsShown = want
        r.growUntil = now + end + END_MARGIN_MS; r.checkAt = now + CONFIRM_AFTER_MS; r.checked = false
        MagicMeadowDiagnostics.grows.incrementAndGet(); MagicMeadowDiagnostics.growing = true; MagicMeadowDiagnostics.radius = 0f
        Log.i(TAG, "MEADOW_GROW space=$space radius=$radius rings=$want fromSize=$fromSize toSize=$toSize ms=$end")
    }

    private fun wanted(r: Rig, radius: Float) =
        if (r.rings.size == MagicMeadowTuning.RING_OUTER_M.size) MagicMeadowPlan.rings(radius) else if (MagicMeadowPlan.rings(radius) > 1) 1 else 0

    /** The exact end values, whatever the tweens did. After this nothing in the meadow is animated. */
    private fun settle(r: Rig) {
        stop(r)
        rest(r, r.radius, r.ringsShown)
        r.growUntil = 0L
        val d = MagicMeadowDiagnostics
        d.growing = false; d.radius = r.radius; d.rings = r.ringsShown
        d.groundSize = r.ground.transform().scaleVector.x
        d.ringScales = r.rings.map { it.transform().scaleVector.x }
        d.ringHeights = r.rings.take(r.ringsShown).map { it.transform().scaleVector.y }
        d.flowerScales = r.extras.map { it.transform().scaleVector.x }
        Log.i(TAG, "MEADOW_GROWN space=$space radius=${r.radius} rings=${r.ringsShown} groundSize=${d.groundSize} ringScales=${d.ringScales} centre=${r.centre}")
    }

    private fun rest(r: Rig, radius: Float, rings: Int) {
        val size = if (radius > 0f) MagicMeadowPlan.groundSize(radius) else HIDDEN_SIZE
        r.ground.transform().setScaleVector(Vector3(size, 1f, size))
        r.rings.forEachIndexed { i, ring -> ring.transform().setScaleVector(if (i < rings) full(r, i) else v(HIDDEN)) }
        val flowersShown = if (radius > 0f) minOf(MagicMeadowPlan.rings(radius), r.extras.size) else 0
        r.extras.forEachIndexed { i, group -> group.transform().setScaleVector(v(if (i < flowersShown) 1f else HIDDEN)) }
        r.radius = radius; r.ringsShown = rings; r.extrasShown = flowersShown
    }

    private fun hide(r: Rig, reason: String) {
        stop(r)
        r.anchor.enabled = false
        r.enabledAt = 0L; r.growUntil = 0L
        rest(r, 0f, 0)
        val d = MagicMeadowDiagnostics
        d.hides.incrementAndGet(); d.growing = false; d.radius = 0f; d.rings = 0
        Log.i(TAG, "MEADOW_HIDDEN space=$space reason=$reason")
    }

    private fun play(r: Rig, entity: Entity, name: String, from: Vector3, to: Vector3, ms: Long, delayMs: Long, ease: EaseType) {
        val resource = AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = name,
            bindTarget = AnimationBindTarget.bindScale(), from = from, to = to, duration = ms / 1000f, delay = delayMs / 1000f, easeType = ease))
        r.resources += resource
        r.controllers += entity.playAnimation(resource, PLAY)
    }

    private fun stop(r: Rig) {
        for (controller in r.controllers) try { controller.stop() } catch (e: Exception) { Log.w(TAG, "MEADOW_STOP_FAILED space=$space", e) }
        for (resource in r.resources) try { resource.close() } catch (_: Exception) {}
        r.controllers.clear(); r.resources.clear()
    }

    private fun release(old: Rig) {
        if (rig === old) rig = null
        stop(old)
        try { old.anchor.enabled = false; old.anchor.getParent()?.removeChild(old.anchor); old.anchor.destroy() }
        catch (e: Exception) { Log.w(TAG, "MEADOW_DESTROY_FAILED space=$space", e) }
        // The ground material that used the shared texture is gone: this rig's reference is given back.
        try { old.texture?.let(MeadowAssets::release); old.magic?.let(MeadowAssets::closeMagic) } catch (e: Exception) { Log.w(TAG, "MEADOW_TEXTURE_CLOSE_FAILED space=$space", e) }
        val d = MagicMeadowDiagnostics
        d.released.incrementAndGet(); d.growing = false; d.radius = 0f; d.rings = 0
        Log.i(TAG, "MEADOW_RELEASED space=$space")
    }

    /** A shown tuft ring: as wide as modelled, tall near the tree and short at the edge ([MagicMeadowLook.RING_HEIGHT]). */
    private fun full(r: Rig, i: Int) = if (r.graded) Vector3(1f, MagicMeadowLook.RING_HEIGHT.getOrElse(i) { 1f }, 1f) else v(1f)

    private fun solid(name: String, positions: List<Vector3>, indices: List<Int>, c: com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint): ModelEntity {
        val lo = Vector3(positions.minOf { it.x }, positions.minOf { it.y }, positions.minOf { it.z }); val hi = Vector3(positions.maxOf { it.x }, positions.maxOf { it.y }, positions.maxOf { it.z })
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, List(positions.size) { Vector2(0.5f, 0.5f) })
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox((lo + hi) * 0.5f, (hi - lo) * 0.5f + Vector3(0.001f, 0.001f, 0.001f)), name)
        val material = try { UnlitMaterial.create().apply { setBaseColor(Color4(c.r, c.g, c.b, 1f)); setCullingMode(MaterialCullingMode.NONE) } } catch (e: Throwable) { mesh.close(); throw e }
        return try { ModelEntity(mesh, material).apply { setName(name) } } catch (e: Throwable) { material.close(); mesh.close(); throw e }
    }

    /**
     * v1.1 final look: the meadow's flowers, one group per tuft ring under [anchor] (positions in metres from the
     * tree). Flower models of the nature kit when [templates] has them, and small built flowers in the ring's two
     * colours. Each group starts hidden and is shown with its ring. Visual only: no collider, no interactable.
     * Built one ring per Main slice, before the hidden anchor is put in the scene.
     */
    private suspend fun flowers(anchor: Entity, templates: Map<String, Pair<com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition, Entity>>?): List<Entity> {
        val look = MagicMeadowLook; val d = MagicMeadowDiagnostics
        var kit = 0; var built = 0
        val groups = MagicMeadowTuning.RING_OUTER_M.indices.map { ring ->
            val group = Entity().apply { setName("MagicMeadowFlowers_${ring}_$space") }
            anchor.addChild(group)
            group.transform().setPosition(Vector3(0f, MagicMeadowTuning.LIFT_M, 0f)).setScaleVector(v(HIDDEN))
            if (templates != null) for ((n, stand) in look.kit.filter { it.ring == ring }.withIndex()) {
                val (asset, template) = templates[stand.file] ?: continue
                val copy = com.ivory.magicgardenspatial.content.assets.CoreModelTemplates.copy(asset, template) ?: continue
                val at = Entity().apply { setName("MagicMeadowFlower_${ring}_$n") }
                try {
                    val nodes = mutableListOf<Entity>()
                    fun walk(e: Entity) { nodes += e; e.getChildren().forEach(::walk) }
                    walk(copy)
                    for (e in nodes) {
                        if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
                        if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
                    }
                    CutoutMaterials.apply(copy, stand.file)
                    val b = copy.getVisualBounds(null, true, true)
                    val tall = b.max.y - b.min.y
                    check(!b.isEmpty() && tall.isFinite() && tall > 1e-4f) { "bounds of ${stand.file}" }
                    val k = stand.height / tall
                    copy.transform().setPosition(Vector3(-(b.min.x + b.max.x) / 2, -b.min.y, -(b.min.z + b.max.z) / 2))
                    at.transform().setPosition(Vector3(stand.x, 0f, stand.z)).setScaleVector(Vector3(k, k, k))
                        .setQuaternion(com.pico.spatial.core.math.Quat(0f, kotlin.math.sin(stand.yaw / 2f), 0f, kotlin.math.cos(stand.yaw / 2f)))
                    at.addChild(copy); group.addChild(at); kit++
                } catch (e: Exception) { runCatching { copy.destroy() }; runCatching { at.destroy() }; throw e }
            }
            val mine = look.built.filter { it.ring == ring }
            if (mine.isNotEmpty()) {
                val sp = ArrayList<Vector3>(); val si = ArrayList<Int>()
                for (f in mine) {
                    val from = sp.size; val w = 0.003f
                    for (k in 0 until 3) { val a = 2 * Math.PI * k / 3; val x = (w * Math.cos(a)).toFloat(); val z = (w * Math.sin(a)).toFloat()
                        sp.add(Vector3(f.x + x, 0f, f.z + z)); sp.add(Vector3(f.x + x * 0.7f, f.height, f.z + z * 0.7f)) }
                    for (k in 0 until 3) { val a = from + 2 * k; val b = from + 2 * ((k + 1) % 3); si.addAll(listOf(a, b, a + 1, b, b + 1, a + 1)) }
                }
                group.addChild(solid("MagicMeadowStems_${ring}_$space", sp, si, com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.stem))
                val (first, second) = look.RING_COLOURS[ring % look.RING_COLOURS.size]
                for (other in listOf(false, true)) {
                    val pp = ArrayList<Vector3>(); val pi = ArrayList<Int>()
                    for (f in mine.filter { it.second == other }) for (k in 0 until f.petals) {
                        val a = f.turn + 2 * Math.PI.toFloat() * k / f.petals; val dx = kotlin.math.cos(a); val dz = kotlin.math.sin(a)
                        val r = f.head; val w = r * 0.42f; val from = pp.size
                        pp.add(Vector3(f.x, f.height, f.z))
                        pp.add(Vector3(f.x + dx * r * 0.55f - dz * w, f.height + r * 0.22f, f.z + dz * r * 0.55f + dx * w))
                        pp.add(Vector3(f.x + dx * r, f.height + r * 0.34f, f.z + dz * r))
                        pp.add(Vector3(f.x + dx * r * 0.55f + dz * w, f.height + r * 0.22f, f.z + dz * r * 0.55f - dx * w))
                        pi.addAll(listOf(from, from + 1, from + 2, from, from + 2, from + 3))
                    }
                    if (pp.isNotEmpty()) group.addChild(solid("MagicMeadowPetals${if (other) "B" else "A"}_${ring}_$space", pp, pi, look.COLOURS[if (other) second else first]))
                }
                val hp = ArrayList<Vector3>(); val hi = ArrayList<Int>()
                for (f in mine) {
                    val from = hp.size; val r = f.head * 0.30f; val y = f.height + 0.002f
                    hp.add(Vector3(f.x, y + r * 0.9f, f.z))
                    for (k in 0 until 4) { val a = Math.PI / 2 * k; hp.add(Vector3(f.x + (r * Math.cos(a)).toFloat(), y, f.z + (r * Math.sin(a)).toFloat())) }
                    for (k in 0 until 4) hi.addAll(listOf(from, from + 1 + (k + 1) % 4, from + 1 + k))
                }
                group.addChild(solid("MagicMeadowHearts_${ring}_$space", hp, hi, look.HEART))
                built += mine.size
            }
            // One ring per Main slice: the meadow is still hidden, and the garden's frames are not held up.
            kotlinx.coroutines.yield()
            if (closed) throw CancellationException("Meadow closed while loading")
            group
        }
        d.kitFlowers = kit; d.builtFlowers = built
        return groups
    }

    /** A 1 m square in the floor plane; its scale is the meadow's size. Own mesh and own material. */
    private fun ground(texture: TextureResource): ModelEntity {
        val h = 0.5f
        val model = MeshModel(listOf(Vector3(-h, 0f, -h), Vector3(h, 0f, -h), Vector3(h, 0f, h), Vector3(-h, 0f, h)),
            listOf(0, 2, 1, 0, 3, 2), List(4) { Vector3(0f, 1f, 0f) }, List(4) { Vector4(1f, 0f, 0f, 1f) },
            listOf(Vector2(0f, 0f), Vector2(1f, 0f), Vector2(1f, 1f), Vector2(0f, 1f)))
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(h, 0.01f, h)), "MagicMeadowGround_$space")
        val material = try {
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                val b = MagicMeadowTuning.GROUND_BRIGHTNESS
                setBaseColorTexture(texture); setBaseColor(Color4(b, b, b, 1f)); setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true); setDepthWrite(false); setOpacity(MagicMeadowTuning.GROUND_OPACITY)
            }
        } catch (e: Throwable) { mesh.close(); throw e }
        val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
        entity.setName("MagicMeadowGround_$space")
        return entity
    }

    private companion object {
        val PLAY = AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f)
        /** A scale of exactly 0 gives a degenerate transform; these are small enough to be invisible under the trunk. */
        const val HIDDEN = 0.02f
        const val HIDDEN_SIZE = 0.02f
        const val FLOOR_EPSILON_M = 0.015f
        const val CONFIRM_AFTER_MS = 300L
        const val END_MARGIN_MS = 150L
        fun v(value: Float) = Vector3(value, value, value)
    }
}
