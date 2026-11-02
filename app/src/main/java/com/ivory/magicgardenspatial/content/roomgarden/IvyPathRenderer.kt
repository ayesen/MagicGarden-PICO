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
internal class IvyPathRenderer(private val root:Entity, context:android.content.Context) {
    private val stems=IvyStemRenderer(root,context)
    var debugGuides=false
    private var closed=false
    private data class Line(val owner:Entity,val mesh:MeshResource,var points:Int,var pose:IvyWallPose?=null)
    private val lines=mutableMapOf<Long,Line>()
    private val material=UnlitMaterial.create().apply {
        setBaseColor(Color4(1f,0.25f,0.65f,1f)); setCullingMode(MaterialCullingMode.NONE)
    }
    private val cursorOwner=Entity().also { root.addChild(it); it.setName("IvyCursorOwner") }
    private val cursor=ModelEntity(MeshResource.createSphere(0.004f),material).also {
        cursorOwner.addChild(it); it.setName("IvyPlantingCursor"); it.enabled=false
    }
    private var cursorPose:IvyWallPose?=null
    private var cursorPoint:com.ivory.magicgardenspatial.domain.surface.SurfacePoint?=null
    private fun pose(entity:Entity,wall:IvyWall) {
        val p=wall.pose.position; val q=wall.pose.rotation
        entity.transform().setPosition(root.convertPositionFrom(Vector3(p.x,p.y,p.z),null))
            .setQuaternion(root.convertRotationFrom(Quat(q.x,q.y,q.z,q.w),null))
    }
    fun render(drawing:IvyDrawing,walls:Map<String,IvyWall>,tracking:Boolean,now:Long=android.os.SystemClock.uptimeMillis()) {
        if(closed) return
        stems.render(drawing.paths,walls,tracking,now)
        val hit=drawing.cursor
        val showCursor=drawing.planting && tracking && hit!=null && walls[hit.planeId]?.valid==true
        if(cursor.enabled!=showCursor) cursor.enabled=showCursor
        if(cursor.enabled && hit!=null) {
            val wall=checkNotNull(walls[hit.planeId])
            if(cursorPose!=wall.pose) { pose(cursorOwner,wall); cursorPose=wall.pose }
            val p=hit.point+(drawing.active?.outwardNormal ?: wall.normal)*0.004f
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
                    val owner=ModelEntity(mesh,material).also { root.addChild(it); it.setName("IvyPath_${path.id}") }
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
    fun close() { if(closed) return; closed=true; stems.close(); lines.values.forEach { it.owner.destroy() }; lines.clear(); cursorOwner.destroy() }
}
