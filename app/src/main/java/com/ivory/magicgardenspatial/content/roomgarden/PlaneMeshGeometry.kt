package com.ivory.magicgardenspatial.content.roomgarden

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.math.Vector3

/** SDK 6.1.9 PlaneAnchor vertices are anchor-local meters, not an XY rectangle.
 * Keep every axis and the actual triangulation (including holes/concave edges).
 * The owner supplies the anchor's Stage pose once, for both rendering and collision.
 */
internal object PlaneMeshGeometry {
    fun create(vertices:List<Vector3>,indices:List<Int>,name:String):MeshResource {
        val model=MeshModel(positions=vertices,triangleIndices=indices)
        MeshModel.validateOrThrow(model)
        return MeshResource.createWithMeshModel(model=model,
            bounds=bounds(vertices),name=name)
    }
    fun bounds(vertices:List<Vector3>):BoundingBox {
        val min=Vector3(vertices.minOf { it.x },vertices.minOf { it.y },vertices.minOf { it.z })
        val max=Vector3(vertices.maxOf { it.x },vertices.maxOf { it.y },vertices.maxOf { it.z })
        return BoundingBox(center=(min+max)*0.5f,halfExtent=(max-min)*0.5f)
    }
}
