package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.surface.PlantFootprint
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import java.util.concurrent.atomic.AtomicInteger

/**
 * v1.1 Magic Door: a floor item of the room garden, about 1.4 m tall (2 m until 2026-12-05). Tapped, it shows an "Enter" button that
 * leads to the Immersive Garden through the portal; it is moved, turned and taken back like every other item.
 *
 * The supplied model (`../MagicGardenAssets/MagicDoor/magic_door.glb`, packaged by
 * `Tools/Immersive/sync_courtyard.py`; any size, +y up, front +z) is shown when it is packaged and loads: it is
 * scaled to [HEIGHT] from its measured bounds, its bottom-centre on the floor. Otherwise the PLACEHOLDER arch
 * built here from SDK primitives.
 *
 * Frame: the floor is [ROOT_ABOVE_FLOOR] below the root, as it was when the door was 2 m tall, so a door saved by
 * an earlier build still stands on its floor (no save is converted). The [WIDTH] x [HEIGHT] x [DEPTH] collider box
 * stands on the floor under the root. +z is the door's front.
 */
internal object MagicDoor {
    const val WIDTH = 0.70f
    const val HEIGHT = com.ivory.magicgardenspatial.domain.decor.MagicDoorSize.HEIGHT_M
    const val DEPTH = 0.17f
    /** The root's height above the floor: half the height of the first, 2 m door. Saved poses depend on it. */
    const val ROOT_ABOVE_FLOOR = com.ivory.magicgardenspatial.domain.decor.MagicDoorSize.ROOT_ABOVE_FLOOR_M
    const val MODEL_HOLDER = "MagicDoorModel"
    /** The file name in the packaged manifest (`models/courtyard/manifest.properties`). */
    const val FILE = "magic_door.glb"
    /** Relative to the root; used before an instance exists (first placement). */
    val footprint = PlantFootprint(SurfacePoint(-WIDTH / 2, -ROOT_ABOVE_FLOOR, -DEPTH / 2), SurfacePoint(WIDTH / 2, HEIGHT - ROOT_ABOVE_FLOOR, DEPTH / 2))
    /** The packaged model, when the manifest lists one. Set once at app start; null = the placeholder. */
    @Volatile var asset: SpatialAssetDefinition? = null

    val created = AtomicInteger()
    val fromModel = AtomicInteger()
    val modelFailures = AtomicInteger()
    /** The last door made from a model: its measured size after the fit, in metres. */
    @Volatile var lastFitted: List<Float>? = null

    private val stone = Color4(0.74f, 0.71f, 0.66f, 1f)
    private val stoneDark = Color4(0.58f, 0.55f, 0.51f, 1f)
    private val gold = Color4(0.96f, 0.80f, 0.36f, 1f)
    private val glow = Color4(0.62f, 0.86f, 0.98f, 1f)

    /** [model]: a copy of the supplied model with no parent, or null. */
    fun create(id: String, transform: PotTransform, model: Entity? = null): DecorInstance {
        val root = Entity().apply { setName("MagicDoor_${id.replace('-', '_')}") }
        try {
            val bottom = -ROOT_ABOVE_FLOOR
            var used = false
            if (model != null) try {
                // Its own bounds, before it is parented anywhere.
                val b = model.getVisualBounds(null, true, true)
                val w = b.max.x - b.min.x; val h = b.max.y - b.min.y; val d = b.max.z - b.min.z
                check(!b.isEmpty() && listOf(w, h, d).all { it.isFinite() && it > 1e-4f }) { "bounds ${b.min}..${b.max}" }
                val k = HEIGHT / h
                // A model far wider or deeper than a door is not shown as one.
                check(w * k <= 2.5f * WIDTH && d * k <= 1.5f) { "not door-shaped: ${w * k} x $HEIGHT x ${d * k}" }
                root.addChild(Entity().apply {
                    setName(MODEL_HOLDER)
                    transform().setPosition(Vector3(-(b.min.x + b.max.x) / 2 * k, bottom - b.min.y * k, -(b.min.z + b.max.z) / 2 * k)).setScaleVector(Vector3(k, k, k))
                    addChild(model)
                })
                used = true; fromModel.incrementAndGet(); lastFitted = listOf(w * k, h * k, d * k)
                // The light of the door (swirl behind the window, edge light, sparkles) is placed by the supplied
                // model's measured proportions; a model of other proportions gets none.
                if (MagicDoorLightPlan.fits(w, h, d)) MagicDoorLight.attach(id, root, MagicDoorLightPlan.item(HEIGHT, bottom))
                else Log.i("MagicGardenDecor", "MAGIC_DOOR_LIGHT_SKIPPED id=$id reason=proportions")
                Log.i("MagicGardenDecor", "MAGIC_DOOR_MODEL id=$id source=${b.min}..${b.max} scale=$k fitted=${w * k}x${h * k}x${d * k}")
            } catch (e: Exception) {
                modelFailures.incrementAndGet(); runCatching { model.destroy() }
                Log.w("MagicGardenDecor", "MAGIC_DOOR_MODEL_FAILED id=$id usingPlaceholder=true", e)
            }
            if (!used) placeholder(root, bottom)
            root.components.set(InteractableComponent())
            // The system's own highlight while a ray or hand points at the door (the SDK gives no hover callback).
            runCatching { root.components.set(com.pico.spatial.core.ecs.HoverEffectComponent()) }
            root.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(Vector3(WIDTH, HEIGHT, DEPTH)).offsetByTranslation(Vector3(0f, bottom + HEIGHT / 2, 0f))), physicsMaterial = PhysicsMaterialResource()))
            root.applyTransform(transform)
            created.incrementAndGet()
            return DecorInstance(id, root, SpatialObjectType.MAGIC_DOOR)
        } catch (e: Exception) { MagicDoorLight.close(id); root.destroy(); throw e }
    }

    /** A stone arch with a softly glowing opening: two posts, a stepped round top, a gold keystone. Flat colours. */
    private fun placeholder(root: Entity, bottom: Float) {
        fun paint(c: Color4) = UnlitMaterial.create().apply { setBaseColor(c) }
        fun box(name: String, x: Float, y: Float, sx: Float, sy: Float, sz: Float, c: Color4, z: Float = 0f) =
            root.addChild(ModelEntity(MeshResource.createBox(Vector3(sx, sy, sz)), paint(c)).apply { setName(name); transform().setPosition(Vector3(x, bottom + y, z)) })
        val k = HEIGHT / 2f // The arch was drawn for a 2 m door.
        val post = 0.14f * k; val inner = WIDTH - 2 * post; val spring = 1.45f * k
        box("Threshold", 0f, 0.03f * k, WIDTH, 0.06f * k, DEPTH, stoneDark)
        for (side in listOf(-1f, 1f)) box(if (side < 0) "PostLeft" else "PostRight", side * (WIDTH - post) / 2, spring / 2, post, spring, DEPTH * 0.8f, stone)
        // The round top, as five blocks along a half circle.
        val r = (WIDTH - post) / 2
        for (i in 0 until 5) {
            val a = Math.PI * (i + 0.5) / 5
            box("Arch$i", (Math.cos(a) * r).toFloat(), spring + (Math.sin(a) * r).toFloat() * ((HEIGHT - spring - 0.07f * k) / r), 0.26f * k, 0.14f * k, DEPTH * 0.8f, if (i == 2) gold else stone)
        }
        // The opening: a faint glow, so the arch reads as a way through.
        root.addChild(ModelEntity(MeshResource.createBox(Vector3(inner, spring + 0.30f * k, 0.01f)),
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(glow); setOpacity(0.38f); setDepthWrite(false) }).apply {
            setName("DoorGlow"); transform().setPosition(Vector3(0f, bottom + 0.06f * k + (spring + 0.30f * k) / 2, 0f))
        })
    }
}
