package com.ivory.magicgardenspatial.domain.surface

import com.ivory.magicgardenspatial.domain.model.*
import kotlin.math.*

data class SurfacePoint(val x:Float,val y:Float,val z:Float) {
    operator fun plus(b:SurfacePoint)=SurfacePoint(x+b.x,y+b.y,z+b.z)
    operator fun minus(b:SurfacePoint)=SurfacePoint(x-b.x,y-b.y,z-b.z)
    operator fun times(t:Float)=SurfacePoint(x*t,y*t,z*t)
    fun dot(b:SurfacePoint)=x*b.x+y*b.y+z*b.z
    fun cross(b:SurfacePoint)=SurfacePoint(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
    fun length()=sqrt(dot(this))
    fun finite()=x.isFinite() && y.isFinite() && z.isFinite()
}
enum class SurfaceOrientation { Up,Down,Vertical,Other }
enum class SurfaceKind { Support,Wall,Other }
data class DetectedSurface(val id:String,val vertices:List<SurfacePoint>,val indices:List<Int>,
    val orientation:SurfaceOrientation,val label:String) {
    fun triangles():List<List<SurfacePoint>> = if(indices.size%3!=0 || indices.size<3 || vertices.any { !it.finite() } ||
        indices.any { it !in vertices.indices }) emptyList() else indices.chunked(3).map { t -> t.map { vertices[it] } }
    fun kind():SurfaceKind {
        val triangles=triangles()
        val first=triangles.firstOrNull { (it[1]-it[0]).cross(it[2]-it[0]).length()>1e-6f } ?: return SurfaceKind.Other
        val n=(first[1]-first[0]).cross(first[2]-first[0]).let { it*(1f/it.length()) }
        if(vertices.any { abs((it-first[0]).dot(n))>0.015f }) return SurfaceKind.Other
        val semantic=label.uppercase()
        return when {
            orientation==SurfaceOrientation.Up && abs(n.y)>0.9993f && semantic in setOf("FLOOR","TABLE","UNKNOWN") -> SurfaceKind.Support
            orientation==SurfaceOrientation.Vertical && abs(n.y)<0.174f && semantic in setOf("WALL","UNKNOWN") -> SurfaceKind.Wall
            else -> SurfaceKind.Other
        }
    }
}
data class PlantFootprint(val min:SurfacePoint,val max:SurfacePoint) {
    val size get()=max-min
    fun valid()=min.finite() && max.finite() && size.x>0f && size.y>0f && size.z>0f
}
data class SurfaceRay(val origin:SurfacePoint,val direction:SurfacePoint)
data class SurfaceHit(val surface:DetectedSurface,val point:SurfacePoint,val distance:Float)

object SurfaceGeometry {
    fun intersect(ray:SurfaceRay,surface:DetectedSurface,maxDistance:Float=8f):SurfaceHit? {
        if(!ray.origin.finite() || !ray.direction.finite() || ray.direction.length()<1e-6f) return null
        val d=ray.direction*(1f/ray.direction.length())
        val distance=surface.triangles().mapNotNull { (a,b,c) ->
            val e1=b-a; val e2=c-a; val p=d.cross(e2); val determinant=e1.dot(p)
            if(abs(determinant)<1e-7f) return@mapNotNull null
            val t=ray.origin-a; val u=t.dot(p)/determinant
            val q=t.cross(e1); val v=d.dot(q)/determinant; val distance=e2.dot(q)/determinant
            distance.takeIf { u>=-1e-6f && v>=-1e-6f && u+v<=1.000001f && it>=0f && it<=maxDistance }
        }.minOrNull() ?: return null
        return SurfaceHit(surface,ray.origin+d*distance,distance)
    }

    /** Sum clipped triangle coverage, not just corner inclusion or the plane AABB.
     * SDK plane meshes are non-overlapping triangulations; holes/concave boundaries stay unsupported.
     */
    fun fits(surface:DetectedSurface,point:SurfacePoint,footprint:PlantFootprint,plantRest:Boolean=false):Boolean {
        // plantRest (QA P1-5): core-plant placement also accepts a labelled table/floor a few degrees off level.
        val support=if(plantRest) FullPlantPlacement.rests(surface) else surface.kind()==SurfaceKind.Support
        if(!support || !point.finite() || !footprint.valid()) return false
        // A small margin keeps the visible pot away from uncertain detected edges.
        val x0=point.x+footprint.min.x-0.005f; val x1=point.x+footprint.max.x+0.005f
        val z0=point.z+footprint.min.z-0.005f; val z1=point.z+footprint.max.z+0.005f
        fun clip(input:List<SurfacePoint>,axis:(SurfacePoint)->Float,bound:Float,greater:Boolean):List<SurfacePoint> {
            if(input.isEmpty()) return input
            val out=mutableListOf<SurfacePoint>()
            var previous=input.last(); var before=if(greater) axis(previous)>=bound else axis(previous)<=bound
            for(current in input) {
                val inside=if(greater) axis(current)>=bound else axis(current)<=bound
                if(inside!=before) {
                    val t=(bound-axis(previous))/(axis(current)-axis(previous))
                    out.add(previous+(current-previous)*t)
                }
                if(inside) out.add(current)
                previous=current; before=inside
            }
            return out
        }
        var covered=0.0
        for(triangle in surface.triangles()) {
            var p=clip(triangle,{it.x},x0,true)
            p=clip(p,{it.x},x1,false); p=clip(p,{it.z},z0,true); p=clip(p,{it.z},z1,false)
            if(p.size>=3) covered+=abs(p.indices.sumOf { i ->
                val a=p[i]; val b=p[(i+1)%p.size]; a.x.toDouble()*b.z-b.x.toDouble()*a.z
            })/2.0
        }
        val area=(x1-x0).toDouble()*(z1-z0)
        return abs(covered-area)<=max(1e-7,area*0.0001)
    }
    fun aligned(hit:SurfaceHit,footprint:PlantFootprint,scale:PotVector,plantRest:Boolean=false):PotTransform? {
        if(!fits(hit.surface,hit.point,footprint,plantRest)) return null
        // Imported factories already own artwork orientation. Root stays gravity-upright.
        val triangle=hit.surface.triangles().first { (it[1]-it[0]).cross(it[2]-it[0]).length()>1e-6f }
        val normal=(triangle[1]-triangle[0]).cross(triangle[2]-triangle[0])
        val baseHeight=listOf(footprint.min.x,footprint.max.x).flatMap { x ->
            listOf(footprint.min.z,footprint.max.z).map { z ->
                hit.point.y-(normal.x*x+normal.z*z)/normal.y
            }
        }.maxOrNull()!!
        return PotTransform(PotVector(hit.point.x,baseHeight-footprint.min.y,hit.point.z),PotRotation(),scale)
    }
}
