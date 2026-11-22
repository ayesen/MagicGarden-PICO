package com.ivory.magicgardenspatial.domain.ivy

import kotlin.math.abs

/**
 * Headset QA round 2 (P0-A): the headset reported the same wall about every 400 ms, alternating between two
 * estimates roughly 1.4 degrees and up to 0.10 m apart. Every flip ended the stroke in progress
 * (`plane_pose_jump`) and rebuilt the wall collider. While Plant/Erase is active a refinement of an already
 * known wall is therefore applied only when it is not minor; the wall of a stroke in progress is never changed.
 * Outside painting every update is applied as before. Stroke rules, binding and persistence are unchanged.
 */
object IvyWallSteadiness {
    /** Largest movement of any vertex, in Stage meters, that still counts as the same wall estimate. */
    const val MAX_VERTEX_SHIFT_METERS=0.20f
    /** cos(4 degrees): largest change of the wall normal that still counts as the same wall estimate. */
    const val MIN_NORMAL_DOT=0.99756f

    /** True when [next] is the same triangles as [current], moved only slightly: keep [current] while painting. */
    fun minor(current:IvyWall,next:IvyWall):Boolean {
        if(!current.valid || !next.valid || current.id!=next.id) return false
        if(current.local.indices!=next.local.indices || current.local.vertices.size!=next.local.vertices.size) return false
        val a=current.local.vertices.map(current.pose::toStage); val b=next.local.vertices.map(next.pose::toStage)
        if(a.indices.any { !b[it].finite() || (a[it]-b[it]).length()>MAX_VERTEX_SHIFT_METERS }) return false
        val n=current.pose.directionToStage(current.normal); val m=next.pose.directionToStage(next.normal)
        return abs(n.dot(m))>=MIN_NORMAL_DOT
    }

    /**
     * What to do with an update for wall [id] while painting: true keeps the current wall and remembers the
     * update for later. [held] is the wall of the stroke in progress (or of a stroke waiting to be committed).
     */
    fun keep(painting:Boolean,held:String?,current:IvyWall?,next:IvyWall):Boolean {
        if(!painting || current==null) return false
        return current.id==held || minor(current,next)
    }
}
