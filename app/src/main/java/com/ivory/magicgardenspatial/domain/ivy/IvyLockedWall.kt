package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay
import kotlin.math.abs

object IvyWallLockTuning {
    const val EDGE_TOLERANCE_METERS=0.00005f // 50 micrometers; snap onto supported triangles, never expand them.
    const val MAX_PLANAR_DEVIATION_METERS=0.0005f
    const val MAX_RAY_DISTANCE_METERS=8f
    const val MIN_RAY_NORMAL_DOT=0.00001f
    const val POSE_FRESH_MS=100L
    const val ACQUISITION_MATCH_METERS=0.05f
    const val HAND_AMBIGUITY_METERS=0.01f
}

data class IvyLockedHit(val point:SurfacePoint?,val reason:String,val snapDistance:Float=0f)

/** Controller ray -> locked anchor-local plane -> union of actual triangles. No AABB/infinite-wall acceptance. */
class IvyLockedWall(val id:String,private val initialPose:IvyWallPose) {
    fun sample(wall:IvyWall,ray:SurfaceRay):IvyLockedHit {
        if(wall.id!=id) return IvyLockedHit(null,"different_wall")
        if(!wall.valid) return IvyLockedHit(null,"invalid_wall")
        val q=wall.pose.rotation; val old=initialPose.rotation
        val dot=abs(q.x*old.x+q.y*old.y+q.z*old.z+q.w*old.w)
        if((wall.pose.position-initialPose.position).length()>IvyStabilization.MAX_POSE_TRANSLATION_METERS ||
            dot<IvyStabilization.MIN_POSE_QUATERNION_DOT) return IvyLockedHit(null,"pose_jump")
        val n=wall.normal; val a=wall.local.triangles().first()[0]
        if(wall.local.vertices.any { abs((it-a).dot(n))>IvyWallLockTuning.MAX_PLANAR_DEVIATION_METERS })
            return IvyLockedHit(null,"nonplanar_wall")
        val local=wall.pose.rayToLocal(ray)
        if(!local.origin.finite() || !local.direction.finite() || local.direction.length()<1e-6f)
            return IvyLockedHit(null,"invalid_ray")
        val d=local.direction*(1f/local.direction.length())
        fun dotD(x:SurfacePoint,y:SurfacePoint)=x.x.toDouble()*y.x+x.y.toDouble()*y.y+x.z.toDouble()*y.z
        val denominator=dotD(d,n)
        if(abs(denominator)<IvyWallLockTuning.MIN_RAY_NORMAL_DOT) return IvyLockedHit(null,"parallel_ray")
        val distance=dotD(a-local.origin,n)/denominator
        if(distance<0 || distance>IvyWallLockTuning.MAX_RAY_DISTANCE_METERS) return IvyLockedHit(null,"ray_range")
        val point=local.origin+d*distance.toFloat()
        var nearest:SurfacePoint?=null; var error=Float.POSITIVE_INFINITY
        for((v0,v1,v2) in wall.local.triangles()) {
            val u=v1-v0; val v=v2-v0; val w=point-v0
            val uu=dotD(u,u); val uv=dotD(u,v); val vv=dotD(v,v); val wu=dotD(w,u); val wv=dotD(w,v)
            val determinant=uu*vv-uv*uv
            if(determinant<=1e-18) continue
            val s=(vv*wu-uv*wv)/determinant; val t=(uu*wv-uv*wu)/determinant
            if(s>=0 && t>=0 && s+t<=1) {
                val candidate=v0+u*s.toFloat()+v*t.toFloat()
                val e=(candidate-point).length()
                if(e<error) { error=e; nearest=candidate }
            } else for((start,end) in listOf(v0 to v1,v1 to v2,v2 to v0)) {
                val edge=end-start; val length=dotD(edge,edge)
                if(length<=1e-18) continue
                val fraction=(dotD(point-start,edge)/length).coerceIn(0.0,1.0)
                val candidate=start+edge*fraction.toFloat(); val e=(candidate-point).length()
                if(e<error) { error=e; nearest=candidate }
            }
        }
        if(nearest==null || error>IvyWallLockTuning.EDGE_TOLERANCE_METERS) return IvyLockedHit(null,"outside_triangles",error)
        // The drawing pipeline still independently checks point/segment support and travel bounds.
        if(!wall.contains(nearest)) return IvyLockedHit(null,"unsupported_snap",error)
        return IvyLockedHit(nearest,"supported",error)
    }
}
