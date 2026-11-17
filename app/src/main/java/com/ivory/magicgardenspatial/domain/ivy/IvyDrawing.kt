package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*

/** Rigid anchor-local meters <-> Stage meters. PlaneAnchor scale is unit in SDK 6.1.9. */
data class IvyWallPose(val position:SurfacePoint,val rotation:PotRotation=PotRotation()) {
    private fun rotate(v:SurfacePoint,q:PotRotation):SurfacePoint {
        val u=SurfacePoint(q.x,q.y,q.z)
        return v+u.cross(v)*(2f*q.w)+u.cross(u.cross(v))*2f
    }
    fun toStage(v:SurfacePoint)=position+directionToStage(v)
    fun directionToStage(v:SurfacePoint)=rotate(v,rotation)
    fun toLocal(v:SurfacePoint)=rotate(v-position,rotation.copy(x=-rotation.x,y=-rotation.y,z=-rotation.z))
    fun rayToLocal(ray:SurfaceRay)=SurfaceRay(toLocal(ray.origin),
        rotate(ray.direction,rotation.copy(x=-rotation.x,y=-rotation.y,z=-rotation.z)))
}

data class IvyWall(val id:String,val local:DetectedSurface,val pose:IvyWallPose) {
    val reverseTriangleIndices:List<Int> get()=local.indices.chunked(3).flatMap { listOf(it[0],it[2],it[1]) }
    val valid:Boolean=local.copy(vertices=local.vertices.map(pose::toStage)).kind()==SurfaceKind.Wall
    fun hit(ray:SurfaceRay):SurfaceHit?=if(valid) SurfaceGeometry.intersect(pose.rayToLocal(ray),local) else null
    val normal:SurfacePoint get()=local.triangles().first { (it[1]-it[0]).cross(it[2]-it[0]).length()>1e-6f }
        .let { (a,b,c) -> (b-a).cross(c-a) }.let { it*(1f/it.length()) }
    fun contains(p:SurfacePoint):Boolean=SurfaceGeometry.intersect(SurfaceRay(p+normal*0.02f,normal*(-1f)),local,0.04f)
        ?.let { (it.point-p).length()<0.001f }==true
    fun covers(a:SurfacePoint,b:SurfacePoint):Boolean {
        // Union of exact segment/triangle intervals: even small holes cannot be bridged.
        val intervals=local.triangles().mapNotNull { triangle ->
            val a0=triangle[0]; val b0=triangle[1]; val c0=triangle[2]
            val ux=b0.x.toDouble()-a0.x; val uy=b0.y.toDouble()-a0.y; val uz=b0.z.toDouble()-a0.z
            val vx=c0.x.toDouble()-a0.x; val vy=c0.y.toDouble()-a0.y; val vz=c0.z.toDouble()-a0.z
            val nx=uy*vz-uz*vy; val ny=uz*vx-ux*vz; val nz=ux*vy-uy*vx
            if(nx*nx+ny*ny+nz*nz<1e-12) return@mapNotNull null
            // Double precision prevents tiny valid segments crossing a triangle seam from
            // becoming a false hole through cancellation of large float edge products.
            fun side(p:SurfacePoint,v:SurfacePoint,w:SurfacePoint):Double {
                val ex=w.x.toDouble()-v.x; val ey=w.y.toDouble()-v.y; val ez=w.z.toDouble()-v.z
                val px=p.x.toDouble()-v.x; val py=p.y.toDouble()-v.y; val pz=p.z.toDouble()-v.z
                return (ey*pz-ez*py)*nx+(ez*px-ex*pz)*ny+(ex*py-ey*px)*nz
            }
            var lo=0.0; var hi=1.0
            for(i in 0..2) {
                val v=triangle[i]; val w=triangle[(i+1)%3]
                val start=side(a,v,w); val end=side(b,v,w)
                if(start<0.0 && end<0.0) return@mapNotNull null
                if(start<0.0) lo=maxOf(lo,-start/(end-start))
                if(end<0.0) hi=minOf(hi,-start/(end-start))
            }
            if(lo<=hi) lo to hi else null
        }.sortedBy { it.first }
        var through=0.0
        for((lo,hi) in intervals) { if(lo>through+1e-9) return false; through=maxOf(through,hi) }
        return through>=1.0-1e-9
    }
}

/** Future vine generator input: exact transient plane UUID and immutable anchor-local path. No render types or IO. */
data class IvyRawSample(val timeMs:Long,val point:SurfacePoint)
data class IvyPath(val id:Long,val planeId:String,val points:List<SurfacePoint>,val rawSamples:List<IvyRawSample> = emptyList(),
                   val outwardNormal:SurfacePoint? = null,val variationKey:String=planeId)
data class IvyCursor(val planeId:String,val point:SurfacePoint)

/** Meter/second tuning. No extrapolation: every rendered segment must be covered by current triangles. */
object IvyStabilization {
    const val MIN_CUTOFF_HZ=2.4f
    const val SPEED_CUTOFF_GAIN=12f
    const val DERIVATIVE_CUTOFF_HZ=1f
    const val JITTER_RADIUS_METERS=0.0015f
    const val RESAMPLE_SPACING_METERS=0.006f
    const val SHARP_TURN_COSINE=0.5f
    const val MIN_TURN_SEGMENT_METERS=0.006f
    const val MISS_GRACE_MS=350L
    const val MAX_INPUT_GAP_MS=300L
    const val MAX_SPARSE_RECOVERY_MS=600L
    const val STATIONARY_RESUME_METERS=0.012f
    const val MAX_GAP_BRIDGE_METERS=0.25f
    const val MAX_RAW_STEP_METERS=0.5f
    const val MAX_SAMPLE_SPEED_METERS_PER_SECOND=5f
    const val MAX_INTERPOLATION_SPEED_METERS_PER_SECOND=8f
    const val STEP_SLACK_METERS=0.03f
    const val MAX_POSE_TRANSLATION_METERS=0.015f
    const val MIN_POSE_QUATERNION_DOT=0.99985f // about two degrees
    const val MAX_STROKES=64
    const val MAX_POINTS_PER_STROKE=2048
    // Storage envelope for ten retained strokes plus one uncommitted draft. Per-stroke sampling is unchanged.
    const val MAX_SESSION_POINTS=MAX_POINTS_PER_STROKE*(IvyStrokeTuning.MAX_IVY_STROKES+1)
    const val MAX_RAW_PER_STROKE=2048
    const val MAX_SESSION_RAW=MAX_RAW_PER_STROKE*(IvyStrokeTuning.MAX_IVY_STROKES+1)
    const val HOVER_FRESH_MS=250L
    const val MAX_NATIVE_EVENT_AGE_MS=250L
    const val RENDER_TICK_MS=33L
    const val INPUT_TRACE_CAPACITY=32
    const val ACTION_DIAGNOSTIC_INTERVAL_MS=100L
}

/** One Euro position filter: stronger damping at rest, lower latency with measured motion. */
internal class IvyAdaptiveFilter {
    private var value:SurfacePoint?=null
    private var previous:SurfacePoint?=null
    private var velocity=SurfacePoint(0f,0f,0f)
    fun reset(p:SurfacePoint) { value=p; previous=p; velocity=SurfacePoint(0f,0f,0f) }
    fun sample(p:SurfacePoint,dt:Float):SurfacePoint {
        val old=value ?: return p.also(::reset)
        fun alpha(hz:Float)=1f/(1f+1f/(2f*kotlin.math.PI.toFloat()*hz*dt.coerceAtLeast(0.001f)))
        val speed=(p-checkNotNull(previous))*(1f/dt.coerceAtLeast(0.001f))
        val derivativeAlpha=alpha(IvyStabilization.DERIVATIVE_CUTOFF_HZ)
        velocity=velocity*(1f-derivativeAlpha)+speed*derivativeAlpha
        val a=alpha(IvyStabilization.MIN_CUTOFF_HZ+IvyStabilization.SPEED_CUTOFF_GAIN*velocity.length())
        val result=old+(p-old)*a
        previous=p
        value=if((result-old).length()<IvyStabilization.JITTER_RADIUS_METERS) old else result
        return checkNotNull(value)
    }
}

class IvyDrawing(private val onEnd:(IvyStrokeEnd)->Unit = {}) {
    var planting=false; private set
    var cursor:IvyCursor?=null; private set
    var active:IvyPath?=null; private set
    var paths:List<IvyPath> = emptyList(); private set
    var revision=0L; private set
    var lastEnd:String?=null; private set
    var endCount=0L; private set
    var lastEndedRawCount=0; private set
    var lastEndedPointCount=0; private set
    var lastTermination:IvyStrokeEnd?=null; private set
    var interpolationRecoveries=0; private set
    private var eventTime=0L
    private var targetId:String?=null
    private var interval=0L
    private var sampleDistance=0f
    private var allowedDistance=0f
    private var appendFailure="surface_gap"
    private var maxInterval=0L
    private var maxDistance=0f
    private var maxSpeed=0f
    private var serial=0L
    private var wasPressed=true // Require release after the toolbar's enabling press.
    private val filter=IvyAdaptiveFilter()
    private var previousRaw:SurfacePoint?=null
    private var previousDirection:SurfacePoint?=null
    private var lastValidTime=0L
    private var missedAt:Long?=null
    private var missReason:String?=null
    private var lastWall:IvyWall?=null
    private var total=0
    private var rawTotal=0
    /** Restoration only; sampler/filter/trigger bodies are unchanged. Identity never restarts at one. */
    fun reserveIds(nextId:Long) {require(nextId in 1 until Long.MAX_VALUE);serial=maxOf(serial,nextId-1)}
    fun restoreCompleted(path:IvyPath):Boolean {
        if(path.id==active?.id || paths.any {it.id==path.id}) return false
        if(paths.size>=10 || total+path.points.size>IvyStabilization.MAX_SESSION_POINTS ||
            rawTotal+path.rawSamples.size>IvyStabilization.MAX_SESSION_RAW) return false
        paths=(paths+path).sortedBy {it.id};total+=path.points.size;rawTotal+=path.rawSamples.size;serial=maxOf(serial,path.id);revision++
        return true
    }
    fun clearCompleted() {retireCompleted(paths.map {it.id}.toSet())}
    /** Post-completion ownership cleanup only. Never changes the active sampler/filter/trigger latch. */
    fun retireCompleted(ids: Set<Long>) {
        if(ids.isEmpty()) return
        val removed=paths.filter { it.id in ids }
        if(removed.isEmpty()) return
        paths=paths.filterNot { it.id in ids }
        total-=removed.sumOf { it.points.size }
        rawTotal-=removed.sumOf { it.rawSamples.size }
        revision++
    }
    fun enter() { if(!planting) { planting=true; wasPressed=true; cursor=null; revision++ } }
    /** A native DOWN is an explicit fresh press, unlike a held polling snapshot. */
    fun freshPress() { if(planting && active==null) wasPressed=false }
    fun exit(timeMs:Long=eventTime) { eventTime=timeMs; flushEndpoint(); finish("exit"); planting=false; cursor=null; wasPressed=true; revision++ }
    fun interrupt(reason:String,timeMs:Long=eventTime) { eventTime=timeMs; finish(reason); cursor=null; wasPressed=true }
    fun hideCursor() { cursor=null }
    /** Heartbeats only expire a known miss. They never replay a stale position as a new sample. */
    fun advance(walls:Map<String,IvyWall>,timeMs:Long,tracking:Boolean=true) {
        if(!planting) return
        eventTime=timeMs
        if(!tracking) { miss(timeMs,"tracking_gap_timeout"); return }
        val path=active ?: return
        if(walls[path.planeId]?.valid!=true) return interrupt("wall_removed_or_invalid")
        if(missedAt!=null) miss(timeMs,"ray_gap_timeout")
    }
    private fun miss(time:Long,reason:String) {
        cursor=null
        if(active==null) return
        // A motion-driven stream may have been quiet for seconds. Start at the first miss,
        // never at an arbitrarily old last successful position.
        if(missedAt==null) { missedAt=time; missReason=reason }
        if(reason=="tracking_gap_timeout") missReason=reason
        if(time-checkNotNull(missedAt)>IvyStabilization.MISS_GRACE_MS) interrupt(missReason ?: reason)
    }
    fun frame(walls:Map<String,IvyWall>,ray:SurfaceRay?,pressed:Boolean,timeMs:Long,tracking:Boolean=true,targetPlaneId:String?=null,
              viewerPoint:SurfacePoint?=null) {
        if(!planting) return
        eventTime=timeMs; targetId=targetPlaneId; interval=(timeMs-lastValidTime).coerceAtLeast(0)
        sampleDistance=0f; allowedDistance=0f
        // UP is authoritative even when the final ray/target/tracking packet is absent.
        if(!pressed) { if(tracking) flushEndpoint(); finish("release"); wasPressed=false }
        if(!tracking) { miss(timeMs,"tracking_gap_timeout"); return }
        val current=active
        if(current!=null && walls[current.planeId]?.valid!=true) return interrupt("wall_removed_or_invalid")
        if(ray==null) { if(pressed) miss(timeMs,"ray_gap_timeout") else cursor=null; return }
        if(!ray.origin.finite() || !ray.direction.finite() || ray.direction.length()<1e-6f) return interrupt("coordinate_invalid")
        val candidates=if(targetPlaneId!=null) listOfNotNull(walls[targetPlaneId]) else walls.values
        val hit=candidates.mapNotNull { wall -> wall.hit(ray)?.let { wall to it } }.minByOrNull { it.second.distance }
        val next=hit?.let { IvyCursor(it.first.id,it.second.point) }
        if(next!=null) targetId=next.planeId
        cursor=next
        if(!pressed) return
        if(next==null) { miss(timeMs,"ray_gap_timeout"); return }
        if(current!=null && current.planeId!=next.planeId) { finish("changed_wall"); wasPressed=true; return }
        if(current==null) {
            if(wasPressed || paths.size>=IvyStabilization.MAX_STROKES || total>=IvyStabilization.MAX_SESSION_POINTS || rawTotal>=IvyStabilization.MAX_SESSION_RAW) { wasPressed=true; return }
            val surface=checkNotNull(hit).first
            val facing=viewerPoint?.let { surface.pose.toLocal(it)-next.point }
            val outward=surface.normal*(if(facing!=null && surface.normal.dot(facing)<0f) -1f else 1f)
            active=IvyPath(++serial,next.planeId,listOf(next.point),listOf(IvyRawSample(timeMs,next.point)),outward)
            maxInterval=0L; maxDistance=0f; maxSpeed=0f
            filter.reset(next.point); previousRaw=next.point; previousDirection=null
            lastWall=checkNotNull(hit).first; lastValidTime=timeMs; missedAt=null; missReason=null
            total++; rawTotal++; revision++; wasPressed=true
            return
        }
        wasPressed=true
        if(timeMs<=lastValidTime) return // Duplicate/out-of-order input is not motion.
        val wall=checkNotNull(walls[next.planeId]); val oldWall=checkNotNull(lastWall)
        val q=wall.pose.rotation; val oldQ=oldWall.pose.rotation
        val poseDot=kotlin.math.abs(q.x*oldQ.x+q.y*oldQ.y+q.z*oldQ.z+q.w*oldQ.w)
        if((wall.pose.position-oldWall.pose.position).length()>IvyStabilization.MAX_POSE_TRANSLATION_METERS || poseDot<IvyStabilization.MIN_POSE_QUATERNION_DOT)
            return interrupt("plane_pose_jump")
        val raw=checkNotNull(previousRaw); val delta=next.point-raw; val distance=delta.length()
        val elapsed=timeMs-lastValidTime
        sampleDistance=distance
        maxInterval=maxOf(maxInterval,elapsed); maxDistance=maxOf(maxDistance,distance)
        maxSpeed=maxOf(maxSpeed,distance*1000f/elapsed)
        if(missedAt!=null && timeMs-checkNotNull(missedAt)>IvyStabilization.MISS_GRACE_MS)
            return interrupt(missReason ?: "ray_gap_timeout")
        if(missedAt!=null && distance>IvyStabilization.MAX_GAP_BRIDGE_METERS) return interrupt("gap_too_large")
        if(missedAt==null && elapsed>IvyStabilization.MAX_INPUT_GAP_MS && distance>IvyStabilization.STATIONARY_RESUME_METERS &&
            (elapsed>IvyStabilization.MAX_SPARSE_RECOVERY_MS || distance>IvyStabilization.MAX_GAP_BRIDGE_METERS)) return interrupt("input_gap")
        val allowed=minOf(IvyStabilization.MAX_RAW_STEP_METERS,
            IvyStabilization.STEP_SLACK_METERS+IvyStabilization.MAX_SAMPLE_SPEED_METERS_PER_SECOND*elapsed/1000f)
        allowedDistance=allowed
        val recoveryLimit=minOf(IvyStabilization.MAX_GAP_BRIDGE_METERS,
            IvyStabilization.STEP_SLACK_METERS+IvyStabilization.MAX_INTERPOLATION_SPEED_METERS_PER_SECOND*elapsed/1000f)
        if(distance>allowed && (elapsed>IvyStabilization.MAX_SPARSE_RECOVERY_MS || distance>recoveryLimit)) return interrupt("input_jump")
        if(!wall.contains(raw) || !wall.covers(raw,next.point)) return interrupt("surface_gap")
        if(distance>allowed || elapsed>IvyStabilization.MAX_INPUT_GAP_MS) interpolationRecoveries++
        if(current.rawSamples.size>=IvyStabilization.MAX_RAW_PER_STROKE || rawTotal>=IvyStabilization.MAX_SESSION_RAW) return interrupt("raw_limit")
        active=current.copy(rawSamples=current.rawSamples+IvyRawSample(timeMs,next.point)); rawTotal++
        val oldDirection=previousDirection
        val sharp=oldDirection!=null && oldDirection.length()>=IvyStabilization.MIN_TURN_SEGMENT_METERS &&
            distance>=IvyStabilization.MIN_TURN_SEGMENT_METERS && oldDirection.dot(delta)/(oldDirection.length()*distance)<IvyStabilization.SHARP_TURN_COSINE
        val recoveredSpacing=distance>allowed || elapsed>IvyStabilization.MAX_INPUT_GAP_MS
        if(sharp || recoveredSpacing) {
            if(!append(wall,raw,true)) return interrupt(appendFailure)
            filter.reset(next.point)
        }
        var smooth=if(sharp || recoveredSpacing) next.point else filter.sample(next.point,(elapsed/1000f).coerceAtMost(0.1f))
        if(!wall.contains(smooth) || !wall.covers(checkNotNull(active).points.last(),smooth)) {
            if(!append(wall,raw,true)) return interrupt(appendFailure)
            smooth=next.point; filter.reset(smooth)
        }
        if(!append(wall,smooth,false)) return interrupt(appendFailure)
        previousDirection=delta; previousRaw=next.point; lastWall=wall; lastValidTime=timeMs; missedAt=null; missReason=null
    }
    private fun append(wall:IvyWall,target:SurfacePoint,force:Boolean):Boolean {
        appendFailure="surface_gap"
        val path=active ?: return false
        val start=path.points.last(); val delta=target-start; val distance=delta.length()
        if(distance<0.00001f) return true
        if(!wall.contains(target) || !wall.covers(start,target)) return false
        val steps=kotlin.math.floor(distance/IvyStabilization.RESAMPLE_SPACING_METERS).toInt()
        val points=(1..steps).map { start+delta*(it*IvyStabilization.RESAMPLE_SPACING_METERS/distance) }.toMutableList()
        if(force && (points.lastOrNull() ?: start).let { (it-target).length()>0.00001f }) points.add(target)
        if(path.points.size+points.size>IvyStabilization.MAX_POINTS_PER_STROKE) { appendFailure="point_limit"; return false }
        if(total+points.size>IvyStabilization.MAX_SESSION_POINTS) { appendFailure="session_point_limit"; return false }
        if(points.isNotEmpty()) { active=path.copy(points=path.points+points); total+=points.size; revision++ }
        return true
    }
    private fun flushEndpoint() {
        if(missedAt==null) {
            val wall=lastWall; val raw=previousRaw
            val path=active
            if(wall!=null && raw!=null && path!=null && (path.points.size>1 || (raw-path.points.first()).length()>=IvyStabilization.RESAMPLE_SPACING_METERS))
                append(wall,raw,true)
        }
    }
    private fun finish(reason:String) {
        val path=active ?: return
        val missedAtForEnd=missedAt?.let { (eventTime-it).coerceAtLeast(0) } ?: 0L
        lastEndedRawCount=path.rawSamples.size; lastEndedPointCount=path.points.size
        if(path.points.size>=2) paths=paths+path else { total-=path.points.size; rawTotal-=path.rawSamples.size }
        active=null; previousRaw=null; previousDirection=null; missedAt=null; missReason=null; lastWall=null
        lastEnd=reason; endCount++; revision++
        val end=IvyStrokeEnd(path.id,path.planeId,targetId,reason,eventTime,interval,sampleDistance,allowedDistance,
            missedAtForEnd,lastEndedRawCount,lastEndedPointCount,maxInterval,maxDistance,maxSpeed)
        lastTermination=end; onEnd(end)
    }
}
