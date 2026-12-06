package com.ivory.magicgardenspatial.domain.surface

import kotlin.math.abs
import kotlin.math.sqrt

/** The player at Full Space entry, in Stage-local metres. Only the horizontal part of [forward] is used. */
data class PlayerFrame(val head:SurfacePoint,val forward:SurfacePoint=SurfacePoint(0f,0f,-1f)) {
    val ahead:SurfacePoint=SurfacePoint(forward.x,0f,forward.z).let {
        val length=it.length()
        if(head.finite() && it.finite() && length>0.2f) it*(1f/length) else SurfacePoint(0f,0f,-1f)
    }
    val right:SurfacePoint get()=SurfacePoint(-ahead.z,0f,ahead.x)
    fun point(forwardMeters:Float,lateralMeters:Float,y:Float)=SurfacePoint(
        head.x+ahead.x*forwardMeters+right.x*lateralMeters,y,head.z+ahead.z*forwardMeters+right.z*lateralMeters)
}

/** [footprint] is relative to the plant root (min.y is the base offset). [lateral] is the wanted offset to the right. */
data class PlantRequest(val key:String,val footprint:PlantFootprint,val lateral:Float,
    /** v1.1: only a floor is chosen, never a table (the Magic Door, the Meadow). */
    val floorOnly:Boolean=false)
/** [position] is the plant root position. [surfaceId] is null only for the open-floor-level last resort. */
data class PlantRest(val position:SurfacePoint,val surfaceId:String?,val table:Boolean)

/**
 * Default Full Space placement of the core plants (MVP B2). Pure: reads detected support planes, writes nothing.
 * A table (or a table-height plane) in front of the player wins when the plant stays below eye level on it;
 * otherwise the floor. Every result rests on a detected support plane, except the documented last resort.
 */
object FullPlantPlacement {
    const val TABLE_MIN_ABOVE_FLOOR=0.35f
    const val TABLE_MAX_ABOVE_FLOOR=1.20f
    const val TABLE_BELOW_EYE=0.05f
    /** A small plant may stand on a table whose top is at least this far below the eyes (seated at a desk: QA 2026-11-21). */
    const val TABLE_TOP_BELOW_EYE=0.20f
    /** Plants taller than this (the Magic Tree) prefer the floor; a table is only their fallback. */
    const val TALL_PLANT=0.60f
    const val MIN_FORWARD=0.45f
    const val MAX_FORWARD=2.0f
    const val MAX_LATERAL=1.2f
    const val STEP=0.05f
    const val TABLE_FORWARD=0.80f
    const val FLOOR_FORWARD=1.40f
    const val GAP=0.05f
    /** Without spatial data (B1): small plants about desk height, a tall plant with its top just below the eyes. */
    const val COMFORT_FORWARD=1.10f
    const val COMFORT_BELOW_EYE=0.55f
    const val COMFORT_TOP_BELOW_EYE=0.10f

    /** About 5 degrees. The headset reported a real desk (label TABLE) 2.8 degrees off level (QA 2026-11-21). */
    const val MAX_REST_TILT_COS=0.9962f

    private fun height(surface:DetectedSurface)=surface.vertices.sumOf { it.y.toDouble() }.toFloat()/surface.vertices.size

    /**
     * A plane a potted plant may stand on: any flat, upward-facing plane up to about 5 degrees off level,
     * whatever the system calls it (QA round 2, P1-C: shelves, sideboards and seats count, not only planes
     * labelled TABLE). The strict support policy ([DetectedSurface.kind], 2.1 degrees, three labels) had
     * rejected the real desk. The plant root stays upright. Used for plant placement only; no other plane
     * rule changes. Which of these planes the *first* placement uses is decided by height in [choose].
     */
    fun rests(surface:DetectedSurface):Boolean {
        if(surface.kind()==SurfaceKind.Support) return true
        // Never a support, even if a device reported one of these as upward-facing.
        if(surface.orientation!=SurfaceOrientation.Up || surface.label.uppercase() in setOf("CEILING","WALL","DOOR","WINDOW")) return false
        val first=surface.triangles().firstOrNull { (it[1]-it[0]).cross(it[2]-it[0]).length()>1e-6f } ?: return false
        val n=(first[1]-first[0]).cross(first[2]-first[0]).let { it*(1f/it.length()) }
        return surface.vertices.none { abs((it-first[0]).dot(n))>0.015f } && abs(n.y)>MAX_REST_TILT_COS
    }

    /** Root position floating in front of the player. Used only while no support plane is available. */
    fun comfort(frame:PlayerFrame,request:PlantRequest):SurfacePoint {
        val size=request.footprint.size.y
        val bottom=minOf(frame.head.y-COMFORT_BELOW_EYE,frame.head.y-COMFORT_TOP_BELOW_EYE-size)
        return frame.point(COMFORT_FORWARD,request.lateral,bottom-request.footprint.min.y)
    }

    /** [occupied] (v1.1): root positions and footprints of objects already standing in the garden; a new spot keeps clear of them. */
    fun choose(surfaces:Collection<DetectedSurface>,frame:PlayerFrame,requests:List<PlantRequest>,
        occupied:List<Pair<SurfacePoint,PlantFootprint>> = emptyList()):Map<String,PlantRest> {
        val supports=surfaces.filter { it.vertices.isNotEmpty() && rests(it) }
        if(supports.isEmpty() || !frame.head.finite()) return emptyMap()
        val heights=supports.associateWith(::height)
        val floorY=supports.filter { it.label.uppercase()=="FLOOR" }.minOfOrNull { heights.getValue(it) }
        val reference=floorY ?: heights.values.min()
        fun table(surface:DetectedSurface):Boolean {
            val y=heights.getValue(surface)
            return surface.label.uppercase()=="TABLE" || (surface.label.uppercase()!="FLOOR" &&
                y-reference in TABLE_MIN_ABOVE_FLOOR..TABLE_MAX_ABOVE_FLOOR)
        }
        // Planes above table height (a high shelf, a cabinet top) are valid for a player's own drop, but the
        // first placement never chooses them: a floor is a FLOOR plane or a plane near floor level.
        val tables=supports.filter(::table)
        val floors=supports.filter { it !in tables && (it.label.uppercase()=="FLOOR" || heights.getValue(it)-reference<TABLE_MIN_ABOVE_FLOOR) }
        val placed=occupied.toMutableList()
        fun free(point:SurfacePoint,footprint:PlantFootprint)=placed.none { (other,shape) ->
            point.x+footprint.min.x<other.x+shape.max.x+GAP && other.x+shape.min.x<point.x+footprint.max.x+GAP &&
                point.z+footprint.min.z<other.z+shape.max.z+GAP && other.z+shape.min.z<point.z+footprint.max.z+GAP }
        fun search(request:PlantRequest,candidates:List<DetectedSurface>,idealForward:Float):PlantRest? {
            data class Spot(val surface:DetectedSurface,val forward:Float,val lateral:Float,val cost:Float)
            val spots=mutableListOf<Spot>()
            for(surface in candidates) {
                val minX=surface.vertices.minOf { it.x }; val maxX=surface.vertices.maxOf { it.x }
                val minZ=surface.vertices.minOf { it.z }; val maxZ=surface.vertices.maxOf { it.z }
                var forward=MIN_FORWARD
                while(forward<=MAX_FORWARD+1e-4f) {
                    var lateral=-MAX_LATERAL
                    while(lateral<=MAX_LATERAL+1e-4f) {
                        val p=frame.point(forward,lateral,0f)
                        if(p.x in minX..maxX && p.z in minZ..maxZ) {
                            val df=forward-idealForward; val dl=lateral-request.lateral
                            spots.add(Spot(surface,forward,lateral,sqrt(df*df+dl*dl)))
                        }
                        lateral+=STEP
                    }
                    forward+=STEP
                }
            }
            for(spot in spots.sortedBy { it.cost }) {
                val y=heights.getValue(spot.surface)
                val hit=SurfaceGeometry.intersect(SurfaceRay(frame.point(spot.forward,spot.lateral,y+0.5f),SurfacePoint(0f,-1f,0f)),spot.surface,1f) ?: continue
                val pose=SurfaceGeometry.aligned(hit,request.footprint,com.ivory.magicgardenspatial.domain.model.PotVector(1f,1f,1f),plantRest=true) ?: continue
                val root=SurfacePoint(pose.position.x,pose.position.y,pose.position.z)
                if(!free(root,request.footprint)) continue
                return PlantRest(root,spot.surface.id,spot.surface in tables)
            }
            return null
        }
        val result=linkedMapOf<String,PlantRest>()
        // Tall plants first: they have the fewest options (floor only in most rooms).
        for(request in requests.sortedByDescending { it.footprint.size.y }) {
            if(!request.footprint.valid()) continue
            val tall=request.footprint.size.y>TALL_PLANT
            // Headset: seated eyes at 1.23 m, desk at 0.87 m. A small pot plant belongs on that desk even when its
            // leaves reach eye level; a tall plant must still stay below the eyes.
            val reachable=tables.filter { if(tall) heights.getValue(it)+request.footprint.size.y<=frame.head.y-TABLE_BELOW_EYE
                else heights.getValue(it)<=frame.head.y-TABLE_TOP_BELOW_EYE }
            val rest=(if(request.floorOnly) search(request,floors,FLOOR_FORWARD)
                else if(tall) search(request,floors,FLOOR_FORWARD) ?: search(request,reachable,TABLE_FORWARD)
                else search(request,reachable,TABLE_FORWARD) ?: search(request,floors,FLOOR_FORWARD)) ?: floorY?.let { y ->
                // Last resort: a floor is detected but its mesh has no free spot in front (furniture holes).
                // Stand at floor level in front of the player instead of floating.
                generateSequence(FLOOR_FORWARD) { it+0.3f }.take(4).map { frame.point(it,request.lateral,y-request.footprint.min.y) }
                    .firstOrNull { free(it,request.footprint) }?.let { PlantRest(it,null,false) }
            } ?: continue
            placed.add(rest.position to request.footprint); result[request.key]=rest
        }
        return result
    }

    /**
     * v1.1: the surfaces a floor-only item may rest on, by the same rule as [choose]: a FLOOR plane, or a plane
     * near floor level that is not a TABLE. Tables and higher planes are left out.
     */
    fun floors(surfaces:Collection<DetectedSurface>):List<DetectedSurface> {
        val supports=surfaces.filter { it.vertices.isNotEmpty() && rests(it) }
        if(supports.isEmpty()) return emptyList()
        val heights=supports.associateWith(::height)
        val reference=supports.filter { it.label.uppercase()=="FLOOR" }.minOfOrNull { heights.getValue(it) } ?: heights.values.min()
        return supports.filter { it.label.uppercase()=="FLOOR" || (it.label.uppercase()!="TABLE" && heights.getValue(it)-reference<TABLE_MIN_ABOVE_FLOOR) }
    }

    /**
     * Drag release (B2): the support plane under the plant, however far below. The pot may overhang an edge;
     * a plant released slightly inside a surface is lifted onto it. Null when no support plane is below.
     */
    fun below(surfaces:Collection<DetectedSurface>,root:SurfacePoint,footprint:PlantFootprint):Pair<SurfaceHit,Float>? {
        if(!root.finite() || !footprint.valid()) return null
        val supports=surfaces.filter { it.vertices.isNotEmpty() && rests(it) }
        val down=SurfacePoint(0f,-1f,0f)
        fun cast(x:Float,z:Float,originY:Float)=supports.mapNotNull { SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(x,originY,z),down),it,12f) }
            .minByOrNull { it.distance }
        val base=root.y+footprint.min.y
        fun under(x:Float,z:Float)=cast(x,z,base+0.08f) ?: cast(x,z,root.y+footprint.max.y)?.takeIf { abs(it.distance)<=footprint.size.y }
        // 1. The plane under the pot's centre: a desk when the pot is over it, otherwise the floor.
        // 2. The centre is over no plane (just past a desk edge, or a hole in the floor mesh): the highest
        //    plane under any part of the pot. 3. Still nothing: the level of the detected floor.
        val hit=under(root.x,root.z)
            ?: listOf(footprint.min.x,0f,footprint.max.x).flatMap { x -> listOf(footprint.min.z,0f,footprint.max.z).map { z -> x to z } }
                .mapNotNull { (x,z) -> under(root.x+x,root.z+z) }.maxByOrNull { it.point.y }
            ?: supports.filter { it.label.uppercase()=="FLOOR" }.minByOrNull(::height)?.let { floor ->
                val y=height(floor)
                SurfaceHit(floor,SurfacePoint(root.x,y,root.z),base-y).takeIf { base>=y-footprint.size.y }
            } ?: return null
        val rest=SurfaceHit(hit.surface,SurfacePoint(root.x,hit.point.y,root.z),hit.distance) // x/z stay the player's
        return rest to rest.point.y-footprint.min.y
    }
}
