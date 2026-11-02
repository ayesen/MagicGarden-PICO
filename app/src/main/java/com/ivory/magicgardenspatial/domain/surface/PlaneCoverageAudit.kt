package com.ivory.magicgardenspatial.domain.surface

import kotlin.math.abs

/** Read-only explanations of the existing policy. Never used to accept a placement. */
data class PlaneAssessment(val kind:SurfaceKind,val normal:SurfacePoint?,val supportReasons:List<String>,val wallReasons:List<String>)

object PlaneCoverageRules {
    fun assess(surface:DetectedSurface):PlaneAssessment {
        val triangles=surface.triangles()
        val first=triangles.firstOrNull { (it[1]-it[0]).cross(it[2]-it[0]).length()>1e-6f }
        if(first==null) return PlaneAssessment(surface.kind(),null,listOf("invalid_or_degenerate_geometry"),listOf("invalid_or_degenerate_geometry"))
        val normal=(first[1]-first[0]).cross(first[2]-first[0]).let { it*(1f/it.length()) }
        val planar=surface.vertices.none { abs((it-first[0]).dot(normal))>0.015f }
        val semantic=surface.label.uppercase()
        val support=buildList {
            if(!planar) add("nonplanar_over_15mm")
            if(surface.orientation!=SurfaceOrientation.Up) add("orientation_not_upward")
            if(abs(normal.y)<=0.9993f) add("horizontal_tilt_over_policy")
            if(semantic !in setOf("FLOOR","TABLE","UNKNOWN")) add("support_semantic_not_whitelisted")
        }
        val wall=buildList {
            if(!planar) add("nonplanar_over_15mm")
            if(surface.orientation!=SurfaceOrientation.Vertical) add("orientation_not_vertical")
            if(abs(normal.y)>=0.174f) add("vertical_tilt_over_policy")
            if(semantic !in setOf("WALL","UNKNOWN")) add("wall_semantic_not_whitelisted")
        }
        return PlaneAssessment(surface.kind(),normal,support,wall)
    }
}

data class RawPlaneFact(val id:String,val label:String,val orientation:String,val width:Float,val height:Float,
    val vertices:Int,val indices:Int)

/** Per tracking attempt, including raw SDK observations even when the app later drops a plane. */
class PlaneCoverageAudit {
    private val facts=linkedMapOf<String,RawPlaneFact>()
    private val assessments=linkedMapOf<String,PlaneAssessment>()
    private val events=linkedMapOf<String,Int>()
    private val failures=linkedMapOf<String,Int>()
    private val seen=mutableSetOf<String>()
    fun raw(event:String,fact:RawPlaneFact):Boolean {
        events[event]=(events[event] ?: 0)+1
        seen.add(fact.id)
        if(event=="REMOVED") { facts.remove(fact.id); assessments.remove(fact.id); return true }
        val changed=facts[fact.id]!=fact
        facts[fact.id]=fact
        return changed
    }
    fun classified(surface:DetectedSurface):PlaneAssessment = PlaneCoverageRules.assess(surface).also { assessments[surface.id]=it }
    fun failure(reason:String) { failures[reason]=(failures[reason] ?: 0)+1 }
    fun reset() { facts.clear(); assessments.clear(); events.clear(); failures.clear(); seen.clear() }
    fun summary():String {
        val eligible=assessments.values.count { it.kind==SurfaceKind.Support }
        val walls=assessments.values.count { it.kind==SurfaceKind.Wall }
        val supportReasons=assessments.values.flatMap { it.supportReasons }.groupingBy { it }.eachCount().toSortedMap()
        return "rawObserved=${facts.size} uniqueSeen=${seen.size} classified=${assessments.size} supportEligible=$eligible wallEligible=$walls " +
            "supportRejected=${assessments.size-eligible} semantics=${facts.values.groupingBy { it.label }.eachCount().toSortedMap()} " +
            "orientations=${facts.values.groupingBy { it.orientation }.eachCount().toSortedMap()} " +
            "events=${events.toSortedMap()} supportRejections=$supportReasons processingFailures=${failures.toSortedMap()}"
    }
}
