package com.ivory.magicgardenspatial.content

import com.ivory.magicgardenspatial.domain.model.DecorModelFit
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.surface.PlantFootprint
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3

/** A placed decorative item. Its root holds the pose, the collider and the interactable, like a core plant. */
internal class DecorInstance(override val id: String, override val root: Entity, override val type: SpatialObjectType, private val onDestroy: (() -> Unit)? = null) : SpatialObjectInstance {
    override fun dragging(active: Boolean) {}
    override fun destroy() {
        // Whatever the item runs natively (a Flower Patch's fireflies) is stopped and closed before its entities go.
        try { onDestroy?.invoke() } catch (_: Exception) {}
        try { root.getParent()?.removeChild(root) } catch (_: Exception) {}
        root.destroy()
    }
}

/**
 * v1.1 Mushroom Cluster. The supplied model (`models/decor/mushroom_cluster.glb`, fitted by [DecorModelFit]) is
 * shown when it is loaded; otherwise this PLACEHOLDER art from SDK primitives (flat colours, 0.20 m tall on a
 * 0.22 m moss base). The root is at the centre of the 0.24 x 0.20 x 0.24 m collider box; the base is 0.10 m
 * below it. The model keeps the root, that box and every saved pose; it is 0.32 m tall, so a second box
 * covers the part above the first.
 */
internal object MushroomClusterPlaceholder {
    const val HEIGHT = 0.20f
    const val WIDTH = 0.24f
    /** The entity that holds the supplied model (scale and pivot from [DecorModelFit]). */
    const val MODEL_HOLDER = "MushroomModel"
    /** Relative to the root; used before an instance exists (first placement). */
    val footprint = PlantFootprint(SurfacePoint(-WIDTH / 2, -HEIGHT / 2, -WIDTH / 2), SurfacePoint(WIDTH / 2, HEIGHT / 2, WIDTH / 2))

    private class Mushroom(val x: Float, val z: Float, val stem: Float, val stemRadius: Float, val cap: Float, val colour: Color4)
    private val rose = Color4(0.80f, 0.42f, 0.44f, 1f)
    private val coral = Color4(0.91f, 0.55f, 0.43f, 1f)
    private val pale = Color4(0.96f, 0.90f, 0.78f, 1f)
    private val mushrooms = listOf(
        Mushroom(-0.015f, 0.000f, 0.120f, 0.016f, 0.058f, rose),
        Mushroom(0.060f, 0.030f, 0.075f, 0.013f, 0.044f, coral),
        Mushroom(-0.065f, 0.040f, 0.055f, 0.011f, 0.036f, rose),
        Mushroom(0.035f, -0.055f, 0.090f, 0.012f, 0.040f, coral),
        Mushroom(-0.045f, -0.050f, 0.035f, 0.009f, 0.026f, pale),
    )

    /** [model]: a copy of the supplied final model (pivot at its bottom-centre), shown in place of the placeholder. */
    fun create(id: String, transform: PotTransform, model: Entity? = null): DecorInstance {
        val root = Entity().apply { setName("MushroomCluster_${id.replace('-', '_')}") }
        try {
            val bottom = -HEIGHT / 2
            val fit = DecorModelFit.Mushroom
            if (model != null) root.addChild(Entity().apply {
                setName(MODEL_HOLDER); transform().setPosition(Vector3(fit.offset.x, fit.offset.y, fit.offset.z)).setScaleVector(Vector3(fit.scale, fit.scale, fit.scale)); addChild(model)
            })
            else {
            fun paint(c: Color4) = UnlitMaterial.create().apply { setBaseColor(c) }
            root.addChild(ModelEntity(MeshResource.createCylinder(0.012f, 0.11f), paint(Color4(0.33f, 0.47f, 0.26f, 1f))).apply {
                setName("MossBase"); transform().setPosition(Vector3(0f, bottom + 0.006f, 0f))
            })
            val cream = Color4(0.93f, 0.88f, 0.76f, 1f)
            for ((index, m) in mushrooms.withIndex()) {
                root.addChild(ModelEntity(MeshResource.createCylinder(m.stem, m.stemRadius), paint(cream)).apply {
                    setName("Stem$index"); transform().setPosition(Vector3(m.x, bottom + 0.012f + m.stem / 2, m.z))
                })
                // A flattened sphere as the cap.
                root.addChild(ModelEntity(MeshResource.createSphere(m.cap), paint(m.colour)).apply {
                    setName("Cap$index")
                    transform().setPosition(Vector3(m.x, bottom + 0.012f + m.stem, m.z)).setScaleVector(Vector3(1f, 0.55f, 1f))
                })
            }
            }
            root.components.set(InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(root)
            // The placeholder's box is kept as it is. The supplied model is taller: a second box covers the part above it.
            val boxes = mutableListOf(ShapeResource.createBox(Vector3(WIDTH, HEIGHT, WIDTH)))
            if (model != null && fit.max.y > HEIGHT / 2) boxes += ShapeResource.createBox(Vector3(WIDTH, fit.max.y - HEIGHT / 2, WIDTH))
                .offsetByTranslation(Vector3(0f, (fit.max.y + HEIGHT / 2) / 2, 0f))
            root.components.set(CollisionComponent(collisionShape = boxes, physicsMaterial = PhysicsMaterialResource()))
            root.applyTransform(transform)
            return DecorInstance(id, root, SpatialObjectType.MUSHROOM_CLUSTER)
        } catch (e: Exception) { model?.let { runCatching { it.destroy() } }; root.destroy(); throw e }
    }
}
