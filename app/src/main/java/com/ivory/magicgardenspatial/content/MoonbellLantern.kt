package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.CoreModelTemplates
import com.ivory.magicgardenspatial.domain.model.DecorModelFit
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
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
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.CancellationException

/**
 * v1.1 Moonbell Lantern, the first wall item. The supplied model (`models/decor/moonbell_wall.glb`, fitted by
 * [DecorModelFit]: 0.30 m tall, about 0.25 m wide and 0.19 m deep) is shown when it is loaded, with a warm glow
 * on the light bud inside its bell. Otherwise PLACEHOLDER art from SDK primitives (0.22 x 0.44 x 0.25 m): a small
 * wall mount, a curled stem and a hanging bell with the same glow.
 *
 * Frame of a wall item: the root is the **back-centre** of the item, on the wall; +z points out of the wall
 * into the room, +y is up. The item occupies x in -W/2..W/2, y in -H/2..H/2 and z in 0..D. The collider is one
 * box centred on the root, so it also reaches D behind the wall, which nothing can point at.
 */
internal object MoonbellLantern {
    const val WIDTH = 0.22f
    const val HEIGHT = 0.44f
    const val DEPTH = 0.25f
    /** The glow: an inner light and a wide faint halo, as fractions of full opacity. */
    const val GLOW_OPACITY = 0.85f
    const val HALO_OPACITY = 0.16f
    /** The entity that holds the supplied model (scale and pivot from [DecorModelFit]); its halo's radius. */
    const val MODEL_HOLDER = "MoonbellModel"
    const val MODEL_HALO_RADIUS = 0.10f

    private val bell = Color4(0.86f, 0.89f, 0.96f, 1f)
    private val rim = Color4(0.74f, 0.79f, 0.92f, 1f)
    private val stem = Color4(0.45f, 0.58f, 0.36f, 1f)
    private val mount = Color4(0.36f, 0.30f, 0.24f, 1f)
    private val warm = Color4(1.00f, 0.84f, 0.50f, 1f)

    fun create(id: String, transform: PotTransform, model: Entity? = null): DecorInstance {
        val root = Entity().apply { setName("MoonbellLantern_${id.replace('-', '_')}") }
        try {
            val fit = DecorModelFit.Lantern
            if (model != null) {
                root.addChild(Entity().apply {
                    setName(MODEL_HOLDER); transform().setPosition(Vector3(fit.offset.x, fit.offset.y, fit.offset.z)).setScaleVector(Vector3(fit.scale, fit.scale, fit.scale)); addChild(model)
                })
                // The warm glow sits on the light bud inside the bell; a wide faint halo around it.
                val bud = DecorModelFit.LanternBud
                glow(root, Vector3(bud.x, bud.y, bud.z), DecorModelFit.LANTERN_BUD_RADIUS_SOURCE * fit.scale * 1.15f, Vector3(bud.x, bud.y, bud.z), MODEL_HALO_RADIUS)
            } else placeholder(root)
            root.components.set(InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(root)
            // One box centred on the root (it also reaches behind the wall, which nothing can point at).
            val box = if (model != null) Vector3(fit.size.x, fit.size.y, fit.size.z * 2f) else Vector3(WIDTH, HEIGHT, DEPTH * 2f)
            root.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(box)), physicsMaterial = PhysicsMaterialResource()))
            root.applyTransform(transform)
            DecorModelDiagnostics.created.incrementAndGet()
            return DecorInstance(id, root, SpatialObjectType.MOONBELL_LANTERN)
        } catch (e: Exception) { model?.let { runCatching { it.destroy() } }; root.destroy(); throw e }
    }

    /** The glow, always gently on: an inner light and a wide faint halo. Each has its own mesh and material. */
    private fun glow(root: Entity, at: Vector3, radius: Float, haloAt: Vector3, haloRadius: Float) {
        fun light(opacity: Float) = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(warm); setOpacity(opacity); setDepthWrite(false) }
        root.addChild(ModelEntity(MeshResource.createSphere(radius), light(GLOW_OPACITY)).apply { setName("MoonbellGlow"); transform().setPosition(at) })
        root.addChild(ModelEntity(MeshResource.createSphere(haloRadius), light(HALO_OPACITY)).apply { setName("MoonbellHalo"); transform().setPosition(haloAt) })
    }

    private fun placeholder(root: Entity) {
        fun paint(c: Color4) = UnlitMaterial.create().apply { setBaseColor(c) }
        // Wall mount: a small disc flat against the wall.
        root.addChild(ModelEntity(MeshResource.createCylinder(0.014f, 0.045f), paint(mount)).apply {
            setName("WallMount"); transform().setPosition(Vector3(0f, 0.12f, 0.007f)).setQuaternion(Quat(0.70710677f, 0f, 0f, 0.70710677f))
        })
        // Curled stem: beads along an arc that leaves the mount, rises, comes forward and curls under.
        val centreY = 0.12f; val centreZ = 0.09f; val radius = 0.08f
        var endY = 0f; var endZ = 0f
        for (i in 0..11) {
            val a = Math.toRadians(i * 230.0 / 11.0)
            endY = centreY + radius * sin(a).toFloat(); endZ = centreZ - radius * cos(a).toFloat()
            root.addChild(ModelEntity(MeshResource.createSphere(0.012f - 0.0004f * i), paint(stem)).apply {
                setName("Stem$i"); transform().setPosition(Vector3(0f, endY, endZ))
            })
        }
        // The bell hangs from the tip of the stem.
        root.addChild(ModelEntity(MeshResource.createCylinder(0.034f, 0.004f), paint(stem)).apply {
            setName("Hanger"); transform().setPosition(Vector3(0f, endY - 0.017f, endZ))
        })
        val bellY = endY - 0.034f - 0.085f
        root.addChild(ModelEntity(MeshResource.createSphere(0.085f), paint(bell)).apply {
            setName("Bell"); transform().setPosition(Vector3(0f, bellY, endZ)).setScaleVector(Vector3(1f, 1.12f, 1f))
        })
        root.addChild(ModelEntity(MeshResource.createCylinder(0.018f, 0.098f), paint(rim)).apply {
            setName("BellRim"); transform().setPosition(Vector3(0f, bellY - 0.082f, endZ))
        })
        // The glow, always gently on: a light under the bell's mouth and a wide faint halo around the bell.
        glow(root, Vector3(0f, bellY - 0.095f, endZ), 0.045f, Vector3(0f, bellY - 0.03f, endZ), 0.125f)
    }
}

/** Instrumentation-facing evidence. It cannot say how an item looks. */
internal object DecorModelDiagnostics {
    val created = AtomicInteger()
    /** Items made from a supplied GLB, per object type name, and failures to use one (the placeholder was used). */
    val fromModel = ConcurrentHashMap<String, AtomicInteger>()
    val modelFailures = AtomicInteger()
    /** Items whose supplied model was measured in the scene and had the expected bounds. */
    val boundsChecked = AtomicInteger()
}

/**
 * v1.1 final decoration models. A type with a catalog entry (`SpatialAssetCatalog.MushroomClusterModel`,
 * `MoonbellLanternModel`) is made from its model; a null entry, a file that does not load or a model whose
 * measured bounds are not the expected ones leaves the type on its placeholder. The root and every saved pose
 * stay as they are; the model is only the picture.
 *
 * Files as supplied: 1 unit tall, pivot at the bottom-centre, +y up, front +z (the lantern's flat back is -z).
 * [DecorModelFit] holds the scale and pivot applied on the holder entity:
 * - `models/decor/mushroom_cluster.glb`: floor item, 0.24 m wide (0.32 m tall), bottom-centre 0.10 m below the root.
 * - `models/decor/moonbell_wall.glb`: wall item, 0.30 m tall, its back-centre on the root, +z out of the wall.
 */
internal class DecorModels private constructor(private val templates: Map<SpatialObjectType, Pair<SpatialAssetDefinition, Entity>>) {
    /** Main thread. A fresh copy of the supplied model for [type] with no ray target of its own, or null (placeholder). */
    fun copy(type: SpatialObjectType): Entity? {
        val (asset, template) = templates[type] ?: return null
        val made = CoreModelTemplates.copy(asset, template)
        if (made == null) { DecorModelDiagnostics.modelFailures.incrementAndGet(); return null }
        fun strip(e: Entity) {
            if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
            if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
            e.getChildren().forEach(::strip)
        }
        strip(made)
        DecorModelDiagnostics.fromModel.getOrPut(type.name) { AtomicInteger() }.incrementAndGet()
        return made
    }
    val types: Set<SpatialObjectType> get() = templates.keys

    /**
     * Main thread, after [instance] is in the scene. The bounds check of an import: a supplied model whose
     * measured bounds are not the expected ones ([DecorModelFit]) is not used. Empty bounds (a hidden container)
     * say nothing and pass. @return false when the model must be replaced by the placeholder.
     */
    fun boundsOk(instance: DecorInstance): Boolean {
        val (holderName, fit) = when (instance.type) {
            SpatialObjectType.MUSHROOM_CLUSTER -> MushroomClusterPlaceholder.MODEL_HOLDER to DecorModelFit.Mushroom
            SpatialObjectType.MOONBELL_LANTERN -> MoonbellLantern.MODEL_HOLDER to DecorModelFit.Lantern
            else -> return true
        }
        val holder = instance.root.getChildren().firstOrNull { it.getName() == holderName } ?: return true
        val b = holder.getVisualBounds(instance.root, true, true)
        if (b.isEmpty()) { Log.i("MagicGardenDecor", "DECOR_MODEL_BOUNDS type=${instance.type} id=${instance.id} result=empty"); return true }
        val ok = DecorModelFit.matches(fit, PotVector(b.min.x, b.min.y, b.min.z), PotVector(b.max.x, b.max.y, b.max.z))
        val line = "DECOR_MODEL_BOUNDS type=${instance.type} id=${instance.id} result=${if (ok) "ok" else "mismatch"} min=${b.min} max=${b.max} expectedMin=${fit.min} expectedMax=${fit.max}"
        if (ok) { DecorModelDiagnostics.boundsChecked.incrementAndGet(); Log.i("MagicGardenDecor", line) }
        else { DecorModelDiagnostics.modelFailures.incrementAndGet(); Log.w("MagicGardenDecor", line) }
        return ok
    }

    companion object {
        /** Tests only: a catalog entry to use for a type in place of the (absent) final model. */
        @Volatile var testOverride: Map<SpatialObjectType, SpatialAssetDefinition> = emptyMap()
        fun entries(): Map<SpatialObjectType, SpatialAssetDefinition> = buildMap {
            SpatialAssetCatalog.MushroomClusterModel?.let { put(SpatialObjectType.MUSHROOM_CLUSTER, it) }
            SpatialAssetCatalog.MoonbellLanternModel?.let { put(SpatialObjectType.MOONBELL_LANTERN, it) }
            MagicDoor.asset?.let { put(SpatialObjectType.MAGIC_DOOR, it) }
            putAll(testOverride)
        }
        /** Never throws except for cancellation. A model that cannot be loaded leaves its type on the placeholder. */
        suspend fun load(loader: AssetModelLoader): DecorModels {
            val made = mutableMapOf<SpatialObjectType, Pair<SpatialAssetDefinition, Entity>>()
            for ((type, asset) in entries()) try { made[type] = asset to CoreModelTemplates.template(loader, asset) }
                catch (e: CancellationException) { throw e }
                catch (e: Throwable) { DecorModelDiagnostics.modelFailures.incrementAndGet(); Log.w("MagicGardenDecor", "DECOR_MODEL_FAILED type=$type asset=${asset.assetPath}", e) }
            Log.i("MagicGardenDecor", "DECOR_MODELS_READY types=${made.keys}")
            return DecorModels(made)
        }
    }
}
