package com.ivory.magicgardenspatial.content

import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

internal const val GARDEN_TAG = "MagicGardenInput"

/** Replace visual children with GLB later; retain root, data and interaction ownership. */
internal interface FlowerpotVisualFactory {
    fun create(data: FlowerpotData): PotInstance
    fun close()
}
internal class PotInstance(override val id: String, override val root: Entity, private val clay: UnlitMaterial) : SpatialObjectInstance {
    override val type = SpatialObjectType.FLOWERPOT
    override fun dragging(active: Boolean) {
        clay.setBaseColor(if (active) Color4(1f,0.78f,0.08f,1f) else Color4(0.66f,0.25f,0.12f,1f))
    }
    fun snapshot() = FlowerpotData(id, root.transform().let { t ->
        val p=t.position; val q=t.quaternion; val s=t.scaleVector
        PotTransform(PotVector(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w),PotVector(s.x,s.y,s.z))
    })
    fun apply(data: FlowerpotData) {
        val (p,q,s)=data.transform
        root.transform().setPosition(Vector3(p.x,p.y,p.z))
            .setQuaternion(Quat(q.x,q.y,q.z,q.w)).setScaleVector(Vector3(s.x,s.y,s.z))
    }
    override fun destroy() { root.destroy() }
}
internal class FlowerpotFactory : FlowerpotVisualFactory {
    // Persist shared geometry across deletion of individual instances.
    private val body=MeshResource.createCylinder(0.20f,0.09f).also { it.toGlobal() }
    private val rim=MeshResource.createCylinder(0.035f,0.11f).also { it.toGlobal() }
    private val soil=MeshResource.createCylinder(0.006f,0.095f).also { it.toGlobal() }
    private val soilMaterial=UnlitMaterial.create().apply {
        setBaseColor(Color4(0.14f,0.075f,0.035f,1f)); toGlobal()
    }
    override fun create(data: FlowerpotData): PotInstance {
        val root=Entity().apply { setName("Flowerpot_${data.id.replace('-','_')}") }
        try {
            val clay=UnlitMaterial.create().apply { setBaseColor(Color4(0.66f,0.25f,0.12f,1f)) }
            root.addChild(ModelEntity(body,clay).apply { setName("PotBody") })
            root.addChild(ModelEntity(rim,clay).apply {
                setName("PotRim"); transform().setPosition(Vector3(0f,0.0825f,0f))
            })
            root.addChild(ModelEntity(soil,soilMaterial).apply {
                setName("Soil"); transform().setPosition(Vector3(0f,0.103f,0f))
            })
            root.components.set(InteractableComponent())
            root.components.set(CollisionComponent(
                collisionShape=listOf(ShapeResource.createBox(Vector3(0.22f,0.22f,0.22f))),
                physicsMaterial=PhysicsMaterialResource(),
            ))
            return PotInstance(data.id,root,clay).also { it.apply(data) }
        } catch (e: Exception) { root.destroy(); throw e }
    }
    override fun close() { body.close(); rim.close(); soil.close(); soilMaterial.close() }
}
internal fun Entity.transform(): TransformComponent =
    checkNotNull(components[TransformComponent::class.java]) { "Missing transform on entity $id" }
