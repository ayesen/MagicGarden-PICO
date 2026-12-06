package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import java.security.MessageDigest
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.UUID
import kotlin.math.abs

/** Source data only. No native resources, active sampler, reveal clock or retirement animation. */
data class IvySavedStroke(val path:IvyPath,val order:Long,val wall:IvyWall,
    val session:String,val emulatorScene:String?=null,val anchorId:String?=null,
    val anchorPose:IvyWallPose?=null,val style:Int=1)
data class IvySnapshot(val nextId:Long=1,val strokes:List<IvySavedStroke> = emptyList()) {
    fun validate():IvySnapshot {
        require(nextId in 1 until Long.MAX_VALUE && strokes.size<=MAX_SAVED)
        require(strokes.map {it.path.id}.distinct().size==strokes.size)
        require(strokes.zipWithNext().all {(a,b)->a.order<b.order})
        strokes.forEach {s ->
            require(s.path.id in 1 until nextId && s.order==s.path.id && s.style==1)
            require(s.session.length in 1..128 && s.path.planeId.length in 1..256 && s.path.variationKey.length in 1..256)
            require(s.wall.id==s.path.planeId && s.wall.local.vertices.size in 3..4096 && s.wall.local.indices.size in 3..24576)
            require(s.wall.local.triangles().isNotEmpty() && s.wall.valid)
            require(validPose(s.wall.pose) && (s.anchorPose==null || validPose(s.anchorPose)))
            require((s.anchorId==null)==(s.anchorPose==null))
            s.anchorId?.let {require(UUID.fromString(it).toString()==it)}
            s.emulatorScene?.let {require(it.matches(Regex("[a-f0-9]{64}")))}
            require(s.path.rawSamples.size<=IvyStabilization.MAX_RAW_PER_STROKE)
            require(s.path.rawSamples.all {it.timeMs>=0 && bounded(it.point)})
            require(s.path.points.all(::bounded) && IvyStemGeometry.create(s.path,s.wall)!=null)
        }
        return this
    }
    companion object {
        const val MAX_SAVED=256 // Parked/unresolved records do not consume native resources.
        private fun bounded(p:SurfacePoint)=p.finite() && maxOf(abs(p.x),abs(p.y),abs(p.z))<=100f
        private fun validPose(p:IvyWallPose)=bounded(p.position) && p.rotation.let {
            listOf(it.x,it.y,it.z,it.w).all(Float::isFinite) && abs(it.x*it.x+it.y*it.y+it.z*it.z+it.w*it.w-1f)<0.001f }
    }
}

/** Exact simulated room signature, not a physical localization heuristic. Plane UUIDs are excluded. */
object IvySpatialBinding {
    fun scene(walls:Collection<IvyWall>):String? {
        if(walls.isEmpty()) return null
        val entries=walls.filter {it.valid}.map {wall ->
            val bytes=ByteArrayOutputStream()
            DataOutputStream(bytes).use {o ->
                val p=wall.pose.position;val q=wall.pose.rotation
                listOf(p.x,p.y,p.z,q.x,q.y,q.z,q.w).forEach(o::writeFloat)
                o.writeInt(wall.local.vertices.size);wall.local.vertices.forEach {v ->listOf(v.x,v.y,v.z).forEach(o::writeFloat)}
                o.writeInt(wall.local.indices.size);wall.local.indices.forEach(o::writeInt)
            };hash(bytes.toByteArray())
        }.sorted()
        return entries.takeIf {it.isNotEmpty()}?.let {hash(it.joinToString("\n").toByteArray())}
    }
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
    /** Anchor's actual returned pose is recorded, so requested pose corrections are not lost. */
    fun relocated(s:IvySavedStroke,anchor:IvyWallPose):IvyWallPose {
        val old=checkNotNull(s.anchorPose)
        val p=anchor.toStage(old.toLocal(s.wall.pose.position))
        val q=s.wall.pose.rotation;val a=old.rotation;val b=anchor.rotation
        fun mul(x:PotRotation,y:PotRotation)=PotRotation(x.w*y.x+x.x*y.w+x.y*y.z-x.z*y.y,
            x.w*y.y-x.x*y.z+x.y*y.w+x.z*y.x,x.w*y.z+x.x*y.y-x.y*y.x+x.z*y.w,
            x.w*y.w-x.x*y.x-x.y*y.y-x.z*y.z)
        return IvyWallPose(p,mul(mul(b,a.copy(x=-a.x,y=-a.y,z=-a.z)),q))
    }
    data class Bound(val path:IvyPath,val wall:IvyWall,val reference:String)
    /** Revalidate a retained reverse-animation frame against current finite detected support. */
    fun supported(path:IvyPath,frame:IvyWall,walls:Map<String,IvyWall>):Boolean {
        val stage=path.points.map(frame.pose::toStage)
        return walls.values.count {w -> w.valid &&
            abs(w.pose.directionToStage(w.normal).dot(frame.pose.directionToStage(frame.normal)))>0.9998f &&
            stage.map(w.pose::toLocal).let {p ->p.all(w::contains) && p.zipWithNext().all {(a,b)->w.covers(a,b)}} }==1
    }
    fun bind(s:IvySavedStroke,walls:Map<String,IvyWall>,session:String,emulatorScene:String?,anchor:IvyWallPose?):Bound? {
        val simulated=emulatorScene!=null && s.emulatorScene==emulatorScene && scene(walls.values)==emulatorScene
        val anchored=anchor!=null && s.anchorId!=null
        val pose=when {
            anchored -> relocated(s,checkNotNull(anchor))
            s.session==session -> s.wall.pose // Only within this still-attached Stage, never another Stage session.
            simulated -> s.wall.pose
            else -> return null
        }
        val stage=s.path.points.map(pose::toStage)
        val normal=pose.directionToStage(s.wall.normal)
        // Round 8 (2026-12-05): a stroke found again through its world anchor is compared with the wall as the
        // headset detects it NOW. Real tracking puts the anchor and the plane a few centimetres and degrees apart
        // (the exact test below asked for 1 mm and 1.15 degrees and failed on the headset, also seconds after the
        // stroke was drawn). The stroke must still lie on exactly one detected wall, every point and every
        // segment over its surface; only the distance to that surface and the tilt have physical tolerances.
        // Exact for the Stage of this session and for the emulator's scene, as before.
        val matches=walls.values.filter {w -> w.valid && (anchored || simulated || w.id==s.path.planeId) &&
            if(anchored) onWall(w,stage,normal)
            else abs(w.pose.directionToStage(w.normal).dot(normal))>0.9998f &&
                stage.map(w.pose::toLocal).let {p ->p.all(w::contains) && p.zipWithNext().all {(a,b)->w.covers(a,b)}} }
        if(matches.size!=1) return null // Includes missing wall, geometry hole and ambiguous localization.
        val id="ivy-restored-${s.path.id}"
        val path=s.path.copy(planeId=id)
        val wall=s.wall.copy(id=id,local=s.wall.local.copy(id=id),pose=pose)
        return Bound(path,wall,when {anchored->"world-anchor";s.session==session->"current-stage";else->"emulator-scene"})
    }
    /** Anchored restore: how far a relocated stroke may be from the detected wall's surface, and how tilted. */
    const val ANCHOR_PLANE_M=0.05f
    const val ANCHOR_COS=0.9962f // 5 degrees
    /** How a relocated stroke lies on a detected wall: tilt, greatest distance from its surface, points over it. */
    data class Fit(val wall:String,val tiltDeg:Float,val offPlaneM:Float,val pointsOver:Int,val points:Int,val covered:Boolean) {
        val ok:Boolean get()=tiltDeg<=ANCHOR_TILT_DEG && offPlaneM<=ANCHOR_PLANE_M && pointsOver==points && covered
    }
    val ANCHOR_TILT_DEG:Float=Math.toDegrees(kotlin.math.acos(ANCHOR_COS.toDouble())).toFloat()
    fun fit(w:IvyWall,stage:List<SurfacePoint>,normal:SurfacePoint):Fit {
        val n=w.normal
        val cos=abs(w.pose.directionToStage(n).dot(normal)).coerceIn(0f,1f)
        val origin=w.local.triangles().first()[0]
        val local=stage.map(w.pose::toLocal)
        val off=local.map {(it-origin).dot(n)}
        val flat=local.zip(off) {p,d ->p-n*d}
        val over=flat.count(w::contains)
        return Fit(w.id,Math.toDegrees(kotlin.math.acos(cos.toDouble())).toFloat(),off.maxOfOrNull {abs(it)} ?: 0f,over,flat.size,
            over==flat.size && flat.zipWithNext().all {(a,b)->w.covers(a,b)})
    }
    private fun onWall(w:IvyWall,stage:List<SurfacePoint>,normal:SurfacePoint)=
        abs(w.pose.directionToStage(w.normal).dot(normal))>=ANCHOR_COS && fit(w,stage,normal).ok
    /** Diagnostics: for a stroke whose anchor is loaded, the best-fitting detected walls (nearest surface first). */
    fun explain(s:IvySavedStroke,walls:Map<String,IvyWall>,anchor:IvyWallPose?):List<Fit> {
        if(anchor==null || s.anchorId==null) return emptyList()
        val pose=relocated(s,anchor);val stage=s.path.points.map(pose::toStage);val normal=pose.directionToStage(s.wall.normal)
        return walls.values.filter {it.valid}.map {fit(it,stage,normal)}.sortedWith(compareBy({it.tiltDeg>ANCHOR_TILT_DEG},{it.offPlaneM}))
    }
    fun eligible(snapshot:IvySnapshot,capacity:Int)=snapshot.strokes.takeLast(capacity.coerceIn(0,10))
}

/** Adapter for multiple persisted wall frames on the same physical plane; picker/input rules stay intact. */
object IvyPersistenceErase {
    fun pick(ray:SurfaceRay,walls:Map<String,IvyWall>,candidates:List<IvyEraseCandidate>):IvyEraseHit? {
        if(candidates.none {it.path.planeId.startsWith("ivy-restored-")}) return IvyErasePicker.pick(ray,walls,candidates)
        val nearest=walls.values.mapNotNull {it.hit(ray)?.distance}.minOrNull() ?: return null
        val hits=candidates.groupBy {it.path.planeId}.mapNotNull {(id,group) ->
            val wall=walls[id] ?: return@mapNotNull null
            val distance=wall.hit(ray)?.distance ?: return@mapNotNull null
            if(abs(distance-nearest)>0.001f) return@mapNotNull null
            IvyErasePicker.pick(ray,mapOf(id to wall),group)
        }
        val separation=hits.minOfOrNull {it.separation} ?: return null
        return hits.filter {it.separation<=separation+IvyRetractionTuning.PICK_TIE_METERS}.maxByOrNull {it.id}
    }
}
