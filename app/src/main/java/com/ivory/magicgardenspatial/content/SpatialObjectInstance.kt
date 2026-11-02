package com.ivory.magicgardenspatial.content

import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

internal interface SpatialObjectInstance {
    val id: String
    val root: Entity
    val type: SpatialObjectType
    fun visualBounds(relativeTo: Entity?) = root.getVisualBounds(relativeTo, true, true)
    fun dragging(active: Boolean)
    fun destroy()
}

internal fun SpatialObjectInstance.snapshotObject(): SpatialObjectSnapshot {
    val t = root.transform(); val p = t.position; val q = t.quaternion; val s = t.scaleVector
    return SpatialObjectSnapshot(id, type, PotTransform(PotVector(p.x,p.y,p.z), PotRotation(q.x,q.y,q.z,q.w), PotVector(s.x,s.y,s.z)))
}

internal fun Entity.applyTransform(value: PotTransform) {
    val (p,q,s) = value
    transform().setPosition(Vector3(p.x,p.y,p.z)).setQuaternion(Quat(q.x,q.y,q.z,q.w)).setScaleVector(Vector3(s.x,s.y,s.z))
}
