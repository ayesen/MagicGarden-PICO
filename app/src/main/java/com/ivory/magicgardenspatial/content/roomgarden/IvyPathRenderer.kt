package com.ivory.magicgardenspatial.content.roomgarden

import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.ivy.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat

/** Temporary, bounded ribbon meshes. Canonical path points contain no render offset or render resource. */
internal class IvyPathRenderer(private val root:Entity, context:android.content.Context,
    capacity: () -> Int = { IvyStrokeTuning.MAX_IVY_STROKES },
    accepted:(IvyPath,IvyWall)->Unit = {_,_->},retracted:(Long)->Unit = {},restored:(Long)->Boolean = {false},
    admissible:(IvyPath)->Boolean={true},leafGate:()->Boolean={true}) {
    private val canceled=mutableSetOf<Long>()
    private val stems=IvyStemRenderer(root,context,accepted,retracted,restored,
        admissible={it.id !in canceled && admissible(it)},capacity=capacity,leafGate=leafGate)
    init { IvyRestoreTrace.mark("IVY_INIT_STEMS_DONE") } // Performance B2: log-only init breakdown.
    var debugGuides=false
    private var closed=false
    private data class Line(val owner:Entity,val mesh:MeshResource,var points:Int,var pose:IvyWallPose?=null)
    private val lines=mutableMapOf<Long,Line>()
    fun strokeEnded(end:IvyStrokeEnd) {
        if(end.category in setOf(IvyEndCategory.InputError,IvyEndCategory.ModeExit,
                IvyEndCategory.InputLifecycle,IvyEndCategory.GeometryInvalid)) canceled.add(end.id)
    }
    /**
     * B2 regression fix: SDK resources are released with their last referencing Entity. A renderer-level
     * guide material held only by this Kotlin object was closed when the first guide line was destroyed
     * (B1 kept it alive only incidentally through the cursor), so later guides threw in tick(). Each guide
     * line now owns its material (~1.6 ms on the emulator), created and released with that line. Same look.
     */
    private fun guideMaterial()=UnlitMaterial.create().apply {
        setBaseColor(Color4(1f,0.25f,0.65f,1f)); setCullingMode(MaterialCullingMode.NONE)
    }
    private val cursorOwner=Entity().also { root.addChild(it); it.setName("IvyCursorOwner") }
    /**
     * Performance B2: the 4 mm cursor sphere's native mesh creation blocked Main ~0.8 s on every Full
     * entry (measured), although restoration never shows a cursor. It is now created on first need
     * (Plant/Erase entry, next to the existing synchronous wall-target barrier) as an independent
     * clone of a process-level template; same size, color and culling.
     */
    private var cursor:Entity?=null
    private fun ensureCursor():Entity? {
        cursor?.let { return it }
        if(closed) return null
        val begin=System.nanoTime()
        return runCatching { IvyCursorTemplate.copy() }.onFailure {
            android.util.Log.e(RoomIvySession.TAG,"IVY_CURSOR_CREATE_FAILED",it)
        }.getOrNull()?.also {
            cursorOwner.addChild(it); it.setName("IvyPlantingCursor"); it.enabled=false; cursor=it
            IvyRestoreTrace.mark("IVY_CURSOR_READY","durationMs=${(System.nanoTime()-begin)/1e6}")
        }
    }
    /** Called on Plant/Erase entry so the first hover never pays native creation during input. */
    fun prepareCursor() { ensureCursor() }
    private var cursorPose:IvyWallPose?=null
    private var cursorPoint:com.ivory.magicgardenspatial.domain.surface.SurfacePoint?=null
    var eraseHit:IvyEraseHit?=null
    fun pickErase(ray:com.ivory.magicgardenspatial.domain.surface.SurfaceRay,walls:Map<String,IvyWall>)=
        IvyPersistenceErase.pick(ray,walls,stems.eraseCandidates())
    fun retract(id:Long,now:Long)=stems.retract(id,now)
    fun rebind(id:Long,frame:IvyWall)=stems.rebind(id,frame)
    internal fun wallIds()=stems.wallIds()
    private fun pose(entity:Entity,wall:IvyWall) {
        val p=wall.pose.position; val q=wall.pose.rotation
        entity.transform().setPosition(root.convertPositionFrom(Vector3(p.x,p.y,p.z),null))
            .setQuaternion(root.convertRotationFrom(Quat(q.x,q.y,q.z,q.w),null))
    }
    fun render(drawing:IvyDrawing,walls:Map<String,IvyWall>,tracking:Boolean,now:Long=android.os.SystemClock.uptimeMillis(),
               viewer:com.ivory.magicgardenspatial.domain.surface.SurfacePoint?=null) {
        if(closed) return
        drawing.retireCompleted(canceled)
        drawing.retireCompleted(stems.render(drawing.paths,walls,tracking,now,viewer))
        val present=(drawing.paths.map { it.id }+listOfNotNull(drawing.active?.id)).toSet()
        // Finished guides are normally invisible; release their duplicate ribbon meshes immediately.
        val guideIds=if(debugGuides) present else setOfNotNull(drawing.active?.id)
        lines.keys.filterNot(guideIds::contains).forEach { id -> lines.remove(id)?.owner?.destroy() }
        val erase=eraseHit
        val hit=erase?.let { IvyCursor(it.wallId,it.point) } ?: drawing.cursor
        val showCursor=(drawing.planting || erase!=null) && tracking && hit!=null && walls[hit.planeId]?.valid==true
        val cursor=if(showCursor) ensureCursor() else this.cursor
        if(cursor!=null && cursor.enabled!=showCursor) cursor.enabled=showCursor
        if(cursor!=null && cursor.enabled && hit!=null) {
            val wall=checkNotNull(walls[hit.planeId])
            if(cursorPose!=wall.pose) { pose(cursorOwner,wall); cursorPose=wall.pose }
            val p=hit.point+(erase?.outward ?: drawing.active?.outwardNormal ?: wall.normal)*(if(erase!=null) IvyStemTuning.WALL_OFFSET_METERS+IvyStemTuning.MAX_RADIUS_METERS+0.004f else 0.004f)
            if(cursorPoint!=p) { cursor.transform().setPosition(Vector3(p.x,p.y,p.z)); cursorPoint=p }
        }
        for(path in drawing.paths+listOfNotNull(drawing.active)) {
            val wall=walls[path.planeId]
            val showGuide=tracking && wall?.valid==true && (debugGuides || path.id==drawing.active?.id)
            lines[path.id]?.owner?.let { if(it.enabled!=showGuide) it.enabled=showGuide }
            if(!showGuide) continue
            if(wall?.valid!=true || path.points.size<2) continue
            val old=lines[path.id]
            if(old==null || old.points!=path.points.size) {
                val positions=mutableListOf<Vector3>(); val indices=mutableListOf<Int>()
                for((a,b) in path.points.zipWithNext()) {
                    val delta=b-a
                    if(delta.length()<1e-6f) continue
                    val side=wall.normal.cross(delta).let { it*(0.0015f/it.length()) }
                    val offset=(path.outwardNormal ?: wall.normal)*IvyStemTuning.GUIDE_OFFSET_METERS
                    val base=positions.size
                    for(p in listOf(a-side+offset,a+side+offset,b+side+offset,b-side+offset)) positions.add(Vector3(p.x,p.y,p.z))
                    indices.addAll(listOf(base,base+1,base+2,base,base+2,base+3))
                }
                if(indices.isEmpty()) continue
                if(old==null) {
                    val mesh=PlaneMeshGeometry.create(positions,indices,"IvyPathMesh_${path.id}")
                    val owner=ModelEntity(mesh,guideMaterial()).also { root.addChild(it); it.setName("IvyPath_${path.id}") }
                    lines[path.id]=Line(owner,mesh,path.points.size)
                } else {
                    val min=Vector3(positions.minOf { it.x },positions.minOf { it.y },positions.minOf { it.z })
                    val max=Vector3(positions.maxOf { it.x },positions.maxOf { it.y },positions.maxOf { it.z })
                    check(old.mesh.replaceWithMeshModel(MeshModel(positions,indices),BoundingBox((min+max)*0.5f,(max-min)*0.5f)))
                    old.points=path.points.size
                }
            }
            lines[path.id]?.let {
                if(it.pose!=wall.pose) { pose(it.owner,wall); it.pose=wall.pose }
                if(it.owner.enabled!=showGuide) it.owner.enabled=showGuide
            }
        }
    }
    internal fun lineCount()=stems.count()
    internal fun stemCompleteCount()=stems.completeCount()
    internal fun stemSources()=stems.sources()
    internal fun leafStats()=stems.leafStats()
    internal fun meshStats()=stems.generated to stems.uploads
    internal fun retainedIds()=stems.retainedIds()
    internal fun restoreSettled(id:Long)=id in canceled || stems.restoreSettled(id)
    internal fun retractingIds()=stems.retractingIds()
    internal fun phases()=stems.phases()
    internal fun ringCounts()=stems.ringCounts()
    internal fun instanceScales(id:Long)=stems.instanceScales(id)
    internal fun visibleIds()=stems.visibleIds()
    fun close() { if(closed) return; closed=true; stems.close(); lines.values.forEach { it.owner.destroy() }; lines.clear(); canceled.clear();cursorOwner.destroy();cursor=null }
}

/**
 * Performance B2: one unparented, never-admitted cursor template per process (same pattern as the
 * B1 grab marker). Each renderer receives an independent public clone with its own material instance;
 * an unusable clone falls back to a freshly created sphere. Main thread only.
 */
internal object IvyCursorTemplate {
    private var template:Entity?=null
    private fun create():Entity = ModelEntity(MeshResource.createSphere(0.004f),UnlitMaterial.create().apply {
        setBaseColor(Color4(1f,0.25f,0.65f,1f)); setCullingMode(MaterialCullingMode.NONE)
    })
    fun copy():Entity {
        val source=template ?: create().also { template=it }
        val clone=try { source.clone(Entity.CloneOptions(true,false)) } catch(e:Exception) {
            android.util.Log.w(RoomIvySession.TAG,"IVY_CURSOR_CLONE_FAILED",e);null
        }
        if(clone==null || clone.components[com.pico.spatial.core.ecs.ModelComponent::class.java]==null) {
            clone?.destroy();template=null;source.destroy()
            return create()
        }
        return clone
    }
}
