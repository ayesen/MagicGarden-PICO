package com.ivory.magicgardenspatial.content

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.PortalAssets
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

/**
 * Where a door's light goes, in the frame of the entity it hangs under: +z is the door's front, +y up, metres.
 * Pure numbers; [MagicDoorLightPlan] makes them.
 */
internal data class DoorLightSpot(
    /** The round window: centre and radius. */
    val windowX: Float, val windowY: Float, val windowRadius: Float,
    /** The swirl behind the window lies at this z (inside the door's thickness); null = this door has no open window. */
    val swirlZ: Float?,
    /** The door leaf: half-width, bottom, the height where its round top begins, and the z just in front of its face. */
    val leafHalfWidth: Float, val leafBottom: Float, val leafSpring: Float, val leafZ: Float,
    /** The light that pours out is drawn at this z (in front of everything of the door). */
    val pourZ: Float)

/** The measured places of the light on the two doors. Pure. */
internal object MagicDoorLightPlan {
    /**
     * magicdoor.glb as supplied on 2026-12-04, measured where its height is 1 (bottom-centre pivot, front +z):
     * the four window panes are open, together a circle of radius 0.115 about (0.002, 0.639); the leaf is 0.49
     * wide, from 0.16 up, its round top begins at 0.61; its face is at z -0.079 and it is 0.18 thick; the stone
     * frame's face is at -0.034.
     */
    const val MODEL_ASPECT_WIDTH = 0.762f
    const val MODEL_ASPECT_DEPTH = 0.589f
    const val ASPECT_TOLERANCE = 0.08f
    /**
     * Round 7 (headset check of 2026-12-05): the picture behind the Magic Door's round window (a patch of the sky
     * with the swirl over it) showed on the headset as a flat beige shape in the upper half of the window, not as a
     * golden swirl. How it looks cannot be checked on the emulator, so it is not shown: the window is open (one
     * sees through the door), and the edge light, the sparkles and the pour of light stay. true brings it back.
     */
    const val WINDOW_DISC = false
    /** [height]: the fitted height in metres; [bottom]: the y of the model's bottom under the parent. */
    fun item(height: Float, bottom: Float) = DoorLightSpot(0.002f * height, bottom + 0.639f * height, 0.115f * height, if (WINDOW_DISC) -0.17f * height else null,
        0.245f * height, bottom + 0.16f * height, bottom + 0.61f * height, -0.070f * height, 0.02f * height)
    /** The light fits only the model it was measured on: another model's proportions get none. */
    fun fits(width: Float, height: Float, depth: Float) =
        kotlin.math.abs(width / height - MODEL_ASPECT_WIDTH) <= ASPECT_TOLERANCE && kotlin.math.abs(depth / height - MODEL_ASPECT_DEPTH) <= ASPECT_TOLERANCE

    /**
     * The house wall's door (house_wall.glb fitted to [houseWidth] x [houseHeight], its wall face on the wall
     * line): the leaf is 0.18 of the model's width, 0.37 of its 0.558 height tall with a round top; its small
     * window (painted, not open) is at 0.30 of the height. The frame stands 0.13 m in front of the wall face.
     */
    fun house(houseWidth: Float, houseHeight: Float): DoorLightSpot {
        val k = houseHeight / 0.558f
        return DoorLightSpot(0f, 0.30f * k, 0.035f * houseWidth, null, 0.09f * houseWidth, 0.03f * k, 0.28f * k, 0.10f, 0.16f)
    }

    /** The leaf's outline from its bottom left, over the round top, to its bottom right: (x, y) points. */
    fun outline(spot: DoorLightSpot, arcSteps: Int = 12): List<Pair<Float, Float>> {
        val r = spot.leafHalfWidth
        val points = mutableListOf(-r to spot.leafBottom)
        for (i in 0..arcSteps) { val a = Math.PI * (1.0 - i.toDouble() / arcSteps); points += (cos(a) * r).toFloat() to spot.leafSpring + (sin(a) * r).toFloat() }
        points += r to spot.leafBottom
        return points
    }
    const val GAP_WIDTH_FRACTION = 0.16f   // of the leaf's half-width: how wide the light at the leaf's edge is
    const val SWIRL_TURN_S = 26f
    const val POUR_MS = 400L
    val SPARK_WAITS_S = listOf(3.7f, 5.9f, 8.3f)
}

/** Instrumentation-facing evidence. It cannot say how the light looks. */
internal object MagicDoorLightDiagnostics {
    val attached = AtomicInteger()
    val closed = AtomicInteger()
    val pours = AtomicInteger()
    val failures = AtomicInteger()
    /** Lights that exist now, and how many of them have a swirl. */
    @Volatile var live = 0
    @Volatile var swirls = 0
    @Volatile var inputFree = true
    @Volatile var lastSky = "none"
    @Volatile var lastPourKey: String? = null
}

/**
 * v1.1 Magic Door light (2026-12-04): behind the door's open round window a slowly turning golden swirl over the
 * garden's sky, a soft light along the edge of the leaf, a few sparkles now and then; when the player goes
 * through ([pour]), light pours out of the window and the edge for [MagicDoorLightPlan.POUR_MS] before the portal.
 *
 * Visual only: textured quads with no collider and no interactable, children of the door they belong to, so they
 * move, turn and disappear with it. The swirl and its sky are single-sided: nothing of them is seen from behind.
 * The textures are the portal's shared ones and the preloaded sky; none is closed here. Native tweens only.
 * Main thread only.
 */
internal object MagicDoorLight {
    private const val TAG = "MagicGardenDoorLight"
    private const val HIDDEN = 0.02f
    private val PLAY = AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f)
    private fun v(value: Float) = Vector3(value, value, value)
    private fun about(deg: Float): Quat { val r = Math.toRadians(deg.toDouble()) / 2; return Quat(0f, 0f, sin(r).toFloat(), cos(r).toFloat()) }

    private class Rig(val anchor: Entity, val flash: ModelEntity, val edge: ModelEntity?, val swirl: Boolean) {
        val controllers = mutableListOf<AnimationPlaybackController>()
        val resources = mutableListOf<AnimationResource>()
    }
    private val rigs = LinkedHashMap<String, Rig>()
    private val waiting = LinkedHashMap<String, Pair<Entity, DoorLightSpot>>()
    private var textures: PortalAssets.Textures? = null
    private val handler = Handler(Looper.getMainLooper())
    /** The preloaded sky's base picture, when it is ready; set by the garden screen. */
    @Volatile var sky: (() -> TextureResource?)? = null

    /** The garden's portal textures are ready (or, with null, about to be released: every light is closed first). */
    fun textures(ready: PortalAssets.Textures?) {
        if (ready == null) { closeAll(); textures = null; return }
        textures = ready
        for ((key, wanted) in waiting.toList()) { waiting.remove(key); attach(key, wanted.first, wanted.second) }
    }

    /** Gives the door under [parent] its light, now or as soon as the textures are there. */
    fun attach(key: String, parent: Entity, spot: DoorLightSpot) {
        close(key)
        val t = textures
        if (t == null || t.closed) { waiting[key] = parent to spot; return }
        val anchor = Entity().apply { setName("MagicDoorLight_$key") }
        val rig: Rig
        try {
            val all = mutableListOf<Entity>(anchor)
            var hasSwirl = false
            spot.swirlZ?.let { z ->
                val side = spot.windowRadius * 2.5f
                val picture = try { sky?.invoke() } catch (_: Exception) { null }
                MagicDoorLightDiagnostics.lastSky = if (picture != null) "picture" else "colour"
                // The garden's sky ahead, around the horizon (a patch of the preloaded panorama), or its colour.
                val back = quad("MagicDoorSky_$key", side, side, picture, if (picture != null) floatArrayOf(0.46f, 0.36f, 0.54f, 0.52f) else null,
                    if (picture != null) Color4(1f, 1f, 1f, 1f) else Color4(0.67f, 0.70f, 0.90f, 1f), 1f, false)
                back.transform().setPosition(Vector3(spot.windowX, spot.windowY, z))
                val swirl = quad("MagicDoorSwirl_$key", side, side, t.swirl, null, Color4(1f, 0.90f, 0.62f, 1f), 0.85f, false)
                swirl.transform().setPosition(Vector3(spot.windowX, spot.windowY, z + 0.004f))
                anchor.addChild(back); anchor.addChild(swirl); all += back; all += swirl
                hasSwirl = true
            }
            val edge = try { edge("MagicDoorEdge_$key", spot, t.flash) } catch (e: Exception) { Log.w(TAG, "DOOR_LIGHT_EDGE_FAILED key=$key", e); null }
            edge?.let { anchor.addChild(it); all += it }
            val sparks = MagicDoorLightPlan.SPARK_WAITS_S.mapIndexed { index, _ ->
                val a = Math.toRadians(listOf(35.0, 160.0, 265.0)[index])
                val spotEntity = Entity().apply { setName("MagicDoorSparkSpot_${key}_$index") }
                spotEntity.transform().setPosition(Vector3(spot.windowX + (cos(a) * spot.windowRadius * 1.25).toFloat(),
                    spot.windowY + (sin(a) * spot.windowRadius * 1.25).toFloat(), spot.pourZ)).setScaleVector(v(HIDDEN))
                spotEntity.addChild(quad("MagicDoorSpark_${key}_$index", spot.windowRadius * 0.55f, spot.windowRadius * 0.55f, t.spark, null, Color4(1f, 1f, 1f, 1f), 1f, true))
                anchor.addChild(spotEntity); all += spotEntity
                spotEntity
            }
            val flashSize = spot.windowRadius * 9f
            val flash = quad("MagicDoorPour_$key", flashSize, flashSize, t.flash, null, Color4(1f, 0.95f, 0.78f, 1f), 0.95f, true)
            flash.transform().setPosition(Vector3(spot.windowX, spot.windowY, spot.pourZ + 0.01f)).setScaleVector(v(HIDDEN))
            anchor.addChild(flash); all += flash
            if (all.any { it.components[CollisionComponent::class.java] != null || it.components[InteractableComponent::class.java] != null })
                MagicDoorLightDiagnostics.inputFree = false
            parent.addChild(anchor)
            rig = Rig(anchor, flash, edge, hasSwirl)
            rigs[key] = rig
            // The tweens.
            if (hasSwirl) anchor.getChildren().firstOrNull { it.getName() == "MagicDoorSwirl_$key" }?.let { swirl ->
                val third = MagicDoorLightPlan.SWIRL_TURN_S / 3
                val parts = (0 until 3).map { i -> tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorSpin_${key}_$i", bindTarget = AnimationBindTarget.bindRotation(),
                    from = about(-120f * i), to = about(-120f * (i + 1)), duration = third, easeType = EaseType.LINEAR)) }
                play(rig, swirl, AnimationResource.sequence(parts).also { rig.resources += it }.repeat(100_000).also { rig.resources += it })
            }
            edge?.let { play(rig, it, tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorEdgeBreath_$key",
                bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = 0.30f, to = 0.62f, duration = 2.6f,
                repeatMode = RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT))) }
            sparks.forEachIndexed { index, s ->
                val wait = MagicDoorLightPlan.SPARK_WAITS_S[index]
                val parts = listOf(
                    tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorSparkWait_${key}_$index", bindTarget = AnimationBindTarget.bindScale(),
                        from = v(HIDDEN), to = v(HIDDEN), duration = wait, easeType = EaseType.LINEAR)),
                    tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorSparkOn_${key}_$index", bindTarget = AnimationBindTarget.bindScale(),
                        from = v(HIDDEN), to = v(1f), duration = 0.35f, easeType = EaseType.EASE_OUT)),
                    tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorSparkOff_${key}_$index", bindTarget = AnimationBindTarget.bindScale(),
                        from = v(1f), to = v(HIDDEN), duration = 0.70f, easeType = EaseType.EASE_IN)))
                play(rig, s, AnimationResource.sequence(parts).also { rig.resources += it }.repeat(100_000).also { rig.resources += it })
            }
            MagicDoorLightDiagnostics.attached.incrementAndGet()
            sync()
            Log.i(TAG, "DOOR_LIGHT key=$key state=attached swirl=$hasSwirl edge=${edge != null} sky=${MagicDoorLightDiagnostics.lastSky} entities=${all.size}")
        } catch (e: Exception) {
            MagicDoorLightDiagnostics.failures.incrementAndGet()
            Log.w(TAG, "DOOR_LIGHT_FAILED key=$key", e)
            rigs.remove(key)?.let(::release) ?: runCatching { anchor.getParent()?.removeChild(anchor); anchor.destroy() }
            sync()
        }
    }

    /** Light pours out of the window and the leaf's edge. The caller goes on to the portal after [MagicDoorLightPlan.POUR_MS]. */
    fun pour(key: String) {
        val rig = rigs[key] ?: return
        try {
            val seconds = MagicDoorLightPlan.POUR_MS / 1000f
            play(rig, rig.flash, tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorPour_$key", bindTarget = AnimationBindTarget.bindScale(),
                from = v(0.12f), to = v(1f), duration = seconds, easeType = EaseType.EASE_OUT)))
            rig.edge?.let { play(rig, it, tween(rig, TweenAnimation.createTweenAnimation(name = "MagicDoorEdgePour_$key",
                bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = 0.62f, to = 1f, duration = seconds, easeType = EaseType.EASE_OUT))) }
            MagicDoorLightDiagnostics.pours.incrementAndGet(); MagicDoorLightDiagnostics.lastPourKey = key
            Log.i(TAG, "DOOR_LIGHT key=$key state=pour ms=${MagicDoorLightPlan.POUR_MS}")
            // If the way through does not open after all, the light goes back to rest.
            handler.postDelayed({ if (rigs[key] === rig) runCatching { rig.flash.transform().setScaleVector(v(HIDDEN)) } }, 2500)
        } catch (e: Exception) { MagicDoorLightDiagnostics.failures.incrementAndGet(); Log.w(TAG, "DOOR_LIGHT_POUR_FAILED key=$key", e) }
    }

    fun has(key: String) = rigs.containsKey(key)

    /** The door [key] is going away (taken back, replaced): its light's tweens end and its entities are destroyed. */
    fun close(key: String) {
        waiting.remove(key)
        rigs.remove(key)?.let { release(it); MagicDoorLightDiagnostics.closed.incrementAndGet(); sync() }
    }

    fun closeAll() { for (key in (rigs.keys + waiting.keys).toList()) close(key) }

    private fun release(rig: Rig) {
        for (c in rig.controllers) runCatching { c.stop() }
        for (r in rig.resources) runCatching { r.close() }
        rig.controllers.clear(); rig.resources.clear()
        runCatching { rig.anchor.getParent()?.removeChild(rig.anchor) }
        runCatching { rig.anchor.destroy() }
    }
    private fun sync() { MagicDoorLightDiagnostics.live = rigs.size; MagicDoorLightDiagnostics.swirls = rigs.values.count { it.swirl } }
    private fun tween(rig: Rig, animation: TweenAnimation) = AnimationResource.generateWithTweenAnimation(animation).also { rig.resources += it }
    private fun play(rig: Rig, entity: Entity, resource: AnimationResource) { rig.controllers += entity.playAnimation(resource, PLAY) }

    /** [uv]: left, top, right, bottom of the picture's part; null = all of it. [bothSides] false: seen from the front (+z) only. */
    private fun quad(name: String, width: Float, height: Float, texture: TextureResource?, uv: FloatArray?, colour: Color4, opacity: Float, bothSides: Boolean): ModelEntity {
        val w = width / 2; val h = height / 2
        val (l, top, r, bottom) = uv?.toList() ?: listOf(0f, 0f, 1f, 1f)
        val model = MeshModel(listOf(Vector3(-w, -h, 0f), Vector3(w, -h, 0f), Vector3(w, h, 0f), Vector3(-w, h, 0f)),
            listOf(0, 1, 2, 0, 2, 3), List(4) { Vector3(0f, 0f, 1f) }, List(4) { Vector4(1f, 0f, 0f, 1f) },
            listOf(Vector2(l, bottom), Vector2(r, bottom), Vector2(r, top), Vector2(l, top)))
        return entity(name, model, w, h, texture, colour, opacity, bothSides)
    }

    /** A band along the leaf's outline, brightest at the outline and fading toward the middle of the leaf. */
    private fun edge(name: String, spot: DoorLightSpot, glow: TextureResource): ModelEntity {
        val outline = MagicDoorLightPlan.outline(spot)
        val width = spot.leafHalfWidth * MagicDoorLightPlan.GAP_WIDTH_FRACTION
        val cx = 0f; val cy = spot.leafSpring
        val positions = mutableListOf<Vector3>(); val uvs = mutableListOf<Vector2>(); val indices = mutableListOf<Int>()
        outline.forEachIndexed { i, (x, y) ->
            // Inward: toward the leaf's own axis (below the round top), toward the top's centre (on it).
            val (ix, iy) = if (y <= cy) (if (x < 0) 1f else -1f) to 0f else { val dx = cx - x; val dy = cy - y; val n = kotlin.math.hypot(dx, dy).coerceAtLeast(1e-4f); dx / n to dy / n }
            positions += Vector3(x, y, 0f); positions += Vector3(x + ix * width, y + iy * width, 0f)
            // The glow picture is a soft round light: its centre on the outline, its rim inward.
            uvs += Vector2(0.5f, 0.5f); uvs += Vector2(0.5f, 0.97f)
            if (i > 0) { val a = (i - 1) * 2; indices += listOf(a, a + 1, a + 2, a + 1, a + 3, a + 2) }
        }
        val top = spot.leafSpring + spot.leafHalfWidth
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 0f, 1f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        // The box is the strip's own (the door's measured footprint must stay the door's).
        return entity(name, model, spot.leafHalfWidth + 0.02f, (top - spot.leafBottom) / 2 + 0.02f, glow, Color4(1f, 0.92f, 0.66f, 1f), 0.45f, true, (top + spot.leafBottom) / 2).apply {
            transform().setPosition(Vector3(0f, 0f, spot.leafZ))
        }
    }

    private fun entity(name: String, model: MeshModel, halfX: Float, halfY: Float, texture: TextureResource?, colour: Color4, opacity: Float, bothSides: Boolean, centreY: Float = 0f): ModelEntity {
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, centreY, 0f), Vector3(halfX, halfY, 0.002f)), name)
        val material = try {
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                texture?.let { setBaseColorTexture(it) }; setBaseColor(colour)
                setCullingMode(if (bothSides) MaterialCullingMode.NONE else MaterialCullingMode.BACK)
                setDepthTest(true); setDepthWrite(false); setOpacity(opacity)
            }
        } catch (e: Throwable) { mesh.close(); throw e }
        val made = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
        made.setName(name)
        return made
    }
}
