package com.ivory.magicgardenspatial.content

import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

internal interface SpatialObjectInstance {
    val id: String
    val root: Entity
    val type: SpatialObjectType
    /** The rendered model under [root], for plants that have one. Read by display-only effects. */
    val visual: Entity? get() = null
    fun visualBounds(relativeTo: Entity?) = root.getVisualBounds(relativeTo, true, true)
    fun dragging(active: Boolean)
    fun destroy()
}

internal fun SpatialObjectInstance.snapshotObject(): SpatialObjectSnapshot {
    val t = root.transform(); val p = t.position; val q = t.quaternion; val s = t.scaleVector
    return SpatialObjectSnapshot(id, type, PotTransform(PotVector(p.x,p.y,p.z), PotRotation(q.x,q.y,q.z,q.w), PotVector(s.x,s.y,s.z)))
}

/**
 * v1.1 rotate bar: the rotation that undoes this object's turn about the vertical axis. A panel attached to
 * the object uses it (as its own rotation, and on its offset from the object), so it keeps facing where it did.
 * Exactly the identity for an object that was never turned.
 */
internal fun Entity.yawCounter(): PotRotation = transform().quaternion.let { PlantYaw.counter(PotRotation(it.x, it.y, it.z, it.w)) }
internal fun PotRotation.quat() = Quat(x, y, z, w)
internal fun PotRotation.turn(v: Vector3): Vector3 =
    if (x == 0f && y == 0f && z == 0f) v else PlantYaw.rotate(this, PotVector(v.x, v.y, v.z)).let { Vector3(it.x, it.y, it.z) }

/**
 * Where a rotate bar sits for an object, in the coordinates of the object's parent: at the front edge of its
 * footprint (its whole bounds, as it is turned) on the side that faces [toward], plus [margin], so the bar is
 * never inside the model ([RotateBarPlace]). [toward] null: the front (+z).
 */
internal fun SpatialObjectInstance.rotateBarPlace(toward: PotVector?, lift: Float, margin: Float): RotateBarPlace.Place? {
    val b = visualBounds(root)
    if (b.isEmpty()) return null
    val t = root.transform(); val p = t.position; val q = t.quaternion; val s = t.scaleVector
    return RotateBarPlace.at(PotVector(p.x, p.y, p.z), PotRotation(q.x, q.y, q.z, q.w), PotVector(b.min.x, b.min.y, b.min.z),
        PotVector(b.max.x, b.max.y, b.max.z), PotVector(s.x, s.y, s.z), toward, lift, margin)
}

internal fun Entity.applyTransform(value: PotTransform) {
    val (p,q,s) = value
    transform().setPosition(Vector3(p.x,p.y,p.z)).setQuaternion(Quat(q.x,q.y,q.z,q.w)).setScaleVector(Vector3(s.x,s.y,s.z))
}
