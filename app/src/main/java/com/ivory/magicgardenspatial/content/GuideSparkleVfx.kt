package com.ivory.magicgardenspatial.content

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning
import com.ivory.magicgardenspatial.ui.onboarding.GuideSparkleLayout
import com.ivory.magicgardenspatial.ui.onboarding.GuideStarGeometry
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.animation.AnimationBindTarget
import com.pico.spatial.core.ecs.animation.AnimationPlayConfig
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.animation.AnimationTransitionMode
import com.pico.spatial.core.ecs.animation.EaseType
import com.pico.spatial.core.ecs.animation.RepeatMode
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val TAG = "MagicGardenGuide"

/** Instrumentation-facing state of the plant sparkles. */
internal object GuideSparkleDiagnostics {
    /** Plant type the sparkles are on, per space ("Shared", "Full"); absent while none exist. */
    val active = ConcurrentHashMap<String, String>()
    /** Plant type whose sparkle drift is confirmed moving by native position readback, per space. */
    val moving = ConcurrentHashMap<String, String>()
    /** Native readback at creation: no sparkle entity has a collider or an interactable. */
    val inputFree = ConcurrentHashMap<String, Boolean>()
    /** Number of stars currently on the plant, per space. */
    val stars = ConcurrentHashMap<String, Int>()
    val created = AtomicInteger()
    val closed = AtomicInteger()
    val failures = AtomicInteger()
}

/**
 * v1.1 guide sparkles: a few small gold four-point stars floating around the plant the current guide step
 * asks the player to open. Visual only.
 *
 * - **No input.** No star has a collider or an interactable, so a ray passes through to the plant. The stars
 *   are children of the plant's root, next to the plant's own visual: plant bounds (which measure the
 *   visual), panel placement, saved poses and hit targets are unchanged, and they follow a dragged plant.
 * - **Ownership.** Every star entity owns its own mesh and its own material; nothing is shared between
 *   stars or with another entity. [close] stops the tweens, closes the tween resources, then destroys the
 *   subtree. The owner must call [close] before it destroys the scene.
 * - **Animation.** The SDK drops `playAnimation` on a disabled entity without an error. Stars are only
 *   created while the plant's root is enabled and the space is shown, the tweens start on a later [sync]
 *   than the one that created the entities, and the drift is confirmed by reading a native position back.
 *   When the plant or the space is hidden the stars are closed, and rebuilt when it is shown again.
 *
 * Main thread only. Call [sync] regularly (a slow poll is enough).
 */
internal class GuideSparkleScene(private val space: String, private val scale: Float) {
    /** [spot] has the fixed place and the twinkle (scale) tween; [model] drifts up and down under it. */
    private class Star(val spot: Entity, val model: ModelEntity, val slower: Float)
    private class Rig(val plant: SpatialObjectInstance, val anchor: Entity, val stars: List<Star>, val createdAt: Long) {
        val controllers = mutableListOf<AnimationPlaybackController>()
        val animations = mutableListOf<AnimationResource>()
        var startedAt = 0L
        var starts = 0
        var confirmed = false
    }

    private var rig: Rig? = null
    /** A plant whose sparkles could not be built is not retried on every poll. */
    private var failed: SpatialObjectInstance? = null
    private val size get() = GuideAttentionTuning.SPARKLE_SIZE_M * scale
    private val drift get() = GuideAttentionTuning.SPARKLE_DRIFT_M * scale

    /** [plant] is the plant to open or null; [shown] is false while the space or its plant UI is hidden. */
    fun sync(plant: SpatialObjectInstance?, shown: Boolean) {
        val want = plant?.takeIf { shown && it.root.enabled }
        rig?.let { if (it.plant !== want) release(it) }
        if (want == null) { failed = null; return }
        if (rig == null && failed !== want) {
            try { rig = create(want) } catch (e: Exception) {
                failed = want; GuideSparkleDiagnostics.failures.incrementAndGet()
                Log.w(TAG, "GUIDE_SPARKLE_FAILED space=$space plant=${want.type}", e)
            }
            return // The tweens start on a later sync, once the new entities are part of the enabled scene.
        }
        val current = rig ?: return
        try { animate(current) } catch (e: Exception) {
            GuideSparkleDiagnostics.failures.incrementAndGet()
            Log.w(TAG, "GUIDE_SPARKLE_FAILED space=$space plant=${want.type} stage=animate", e)
            release(current); failed = want
        }
    }

    fun close() { rig?.let(::release); failed = null }

    private fun create(plant: SpatialObjectInstance): Rig? {
        val bounds = plant.visualBounds(plant.root)
        if (bounds.isEmpty()) return null // Not measurable yet; the next sync retries.
        val anchor = Entity().apply { setName("GuideSparkles_$space") }
        val stars = mutableListOf<Star>()
        try {
            val gap = GuideAttentionTuning.SPARKLE_GAP_M * scale + size / 2
            val bottom = bounds.center.y - bounds.size.y / 2
            GuideSparkleLayout.spots(GuideAttentionTuning.SPARKLE_COUNT).forEachIndexed { index, place ->
                val angle = place.angleDeg * PI / 180
                val spot = Entity().apply { setName("GuideSparkleSpot_${space}_$index") }
                anchor.addChild(spot)
                spot.transform().setPosition(Vector3(
                    bounds.center.x + (cos(angle) * (bounds.size.x / 2 + gap)).toFloat(),
                    bottom + place.height * bounds.size.y,
                    bounds.center.z + (sin(angle) * (bounds.size.z / 2 + gap)).toFloat()))
                val model = star(index)
                spot.addChild(model)
                stars += Star(spot, model, place.slower)
            }
            plant.root.addChild(anchor)
            val made = Rig(plant, anchor, stars, SystemClock.uptimeMillis())
            GuideSparkleDiagnostics.created.incrementAndGet()
            GuideSparkleDiagnostics.active[space] = plant.type.name
            GuideSparkleDiagnostics.stars[space] = stars.size
            GuideSparkleDiagnostics.inputFree[space] = (stars.flatMap { listOf(it.spot, it.model) } + anchor).all {
                it.components[com.pico.spatial.core.ecs.CollisionComponent::class.java] == null &&
                    it.components[com.pico.spatial.core.ecs.InteractableComponent::class.java] == null
            }
            Log.i(TAG, "GUIDE_SPARKLE_SHOWN space=$space plant=${plant.type} stars=${stars.size} sizeM=$size")
            return made
        } catch (e: Throwable) {
            // Every star already built is under the anchor and goes with it.
            try { anchor.getParent()?.removeChild(anchor); anchor.destroy() } catch (_: Exception) {}
            throw e
        }
    }

    /** One star entity with its own mesh and its own material. */
    private fun star(index: Int): ModelEntity {
        val mesh = MeshResource.createWithMeshModel(model(size), BoundingBox(Vector3(0f, 0f, 0f),
            Vector3(size / 2, size / 2, size / 2)), "GuideSparkle_${space}_$index")
        val material = try {
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(GOLD_R, GOLD_G, GOLD_B, 1f)); setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true); setDepthWrite(false); setOpacity(GuideAttentionTuning.SPARKLE_OPACITY)
            }
        } catch (e: Throwable) { mesh.close(); throw e }
        val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
        entity.setName("GuideSparkle_${space}_$index")
        return entity
    }

    /** Starts the tweens once the entities have been in the enabled scene for a moment, then confirms by readback. */
    private fun animate(rig: Rig) {
        val now = SystemClock.uptimeMillis()
        if (rig.controllers.isEmpty()) {
            if (now - rig.createdAt < START_SETTLE_MS || rig.starts >= MAX_STARTS) return
            val tuning = GuideAttentionTuning
            rig.starts++; rig.startedAt = now
            rig.stars.forEachIndexed { index, star ->
                play(rig, star.model, TweenAnimation.createTweenAnimation(name = "GuideSparkleDrift_${space}_$index",
                    bindTarget = AnimationBindTarget.bindPosition(), from = Vector3(0f, -drift, 0f), to = Vector3(0f, drift, 0f),
                    duration = tuning.SPARKLE_DRIFT_HALF_PERIOD_S * star.slower, repeatMode = RepeatMode.REVERSE, repeatCount = 100_000,
                    easeType = EaseType.EASE_INOUT))
                val small = tuning.SPARKLE_TWINKLE_MIN_SCALE
                play(rig, star.spot, TweenAnimation.createTweenAnimation(name = "GuideSparkleTwinkle_${space}_$index",
                    bindTarget = AnimationBindTarget.bindScale(), from = Vector3(1f, 1f, 1f), to = Vector3(small, small, small),
                    duration = tuning.SPARKLE_TWINKLE_HALF_PERIOD_S * star.slower, repeatMode = RepeatMode.REVERSE, repeatCount = 100_000,
                    easeType = EaseType.EASE_INOUT))
            }
            return
        }
        if (rig.confirmed || now - rig.startedAt < CONFIRM_AFTER_MS) return
        // A running drift holds a star away from its rest position for all but an instant of each cycle.
        if (rig.stars.any { abs(it.model.transform().position.y) > drift * 0.02f }) {
            rig.confirmed = true
            GuideSparkleDiagnostics.moving[space] = rig.plant.type.name
            Log.i(TAG, "GUIDE_SPARKLE_DRIFT space=$space plant=${rig.plant.type} confirmed=true starts=${rig.starts}")
        } else if (now - rig.startedAt >= RESTART_AFTER_MS) {
            val retry = rig.starts < MAX_STARTS
            Log.w(TAG, "GUIDE_SPARKLE_DRIFT space=$space plant=${rig.plant.type} confirmed=false starts=${rig.starts} retry=$retry")
            // A bounded number of restarts; the last tweens are left running and the stars stay visible either way.
            if (retry) stop(rig) else rig.confirmed = true
        }
    }

    private fun play(rig: Rig, entity: Entity, tween: TweenAnimation) {
        val resource = AnimationResource.generateWithTweenAnimation(tween)
        rig.animations += resource // Tracked first: closed with the rig even when the start throws.
        rig.controllers += entity.playAnimation(resource, AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f))
    }

    private fun stop(rig: Rig) {
        for (controller in rig.controllers) try { controller.stop() } catch (e: Exception) { Log.w(TAG, "GUIDE_SPARKLE_STOP_FAILED space=$space", e) }
        for (animation in rig.animations) try { animation.close() } catch (_: Exception) {}
        rig.controllers.clear(); rig.animations.clear()
    }

    /** Teardown order: stop the tweens, close their resources, disable, detach, destroy the subtree. */
    private fun release(old: Rig) {
        if (rig === old) rig = null
        stop(old)
        try { old.anchor.enabled = false; old.anchor.getParent()?.removeChild(old.anchor); old.anchor.destroy() }
        catch (e: Exception) { Log.w(TAG, "GUIDE_SPARKLE_DESTROY_FAILED space=$space", e) }
        GuideSparkleDiagnostics.closed.incrementAndGet()
        GuideSparkleDiagnostics.active.remove(space, old.plant.type.name)
        GuideSparkleDiagnostics.moving.remove(space, old.plant.type.name)
        GuideSparkleDiagnostics.stars.remove(space)
        Log.i(TAG, "GUIDE_SPARKLE_HIDDEN space=$space plant=${old.plant.type}")
    }

    companion object {
        // GardenPalette.MagicGold (#EFCB80).
        private const val GOLD_R = 0xEF / 255f
        private const val GOLD_G = 0xCB / 255f
        private const val GOLD_B = 0x80 / 255f
        private const val START_SETTLE_MS = 250L
        private const val CONFIRM_AFTER_MS = 400L
        private const val RESTART_AFTER_MS = 2_500L
        private const val MAX_STARTS = 3

        /** Two crossed flat stars (one facing Z, one facing X), so a star is never edge-on from the front or the side. */
        internal fun model(size: Float): MeshModel {
            val p = GuideStarGeometry.points
            val n = GuideStarGeometry.vertexCount
            val positions = List(n) { Vector3(p[2 * it] * size, p[2 * it + 1] * size, 0f) } +
                List(n) { Vector3(0f, p[2 * it + 1] * size, p[2 * it] * size) }
            val uvs = List(2 * n) { Vector2(p[2 * (it % n)] + 0.5f, p[2 * (it % n) + 1] + 0.5f) }
            val indices = GuideStarGeometry.triangles.toList() + GuideStarGeometry.triangles.map { it + n }
            val normals = List(n) { Vector3(0f, 0f, 1f) } + List(n) { Vector3(1f, 0f, 0f) }
            val tangents = List(n) { Vector4(1f, 0f, 0f, 1f) } + List(n) { Vector4(0f, 0f, 1f, 1f) }
            return MeshModel(positions, indices, normals, tangents, uvs)
        }
    }
}
