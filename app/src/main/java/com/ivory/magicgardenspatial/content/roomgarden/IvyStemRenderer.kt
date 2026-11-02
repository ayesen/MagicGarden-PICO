package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import java.util.concurrent.atomic.AtomicInteger

/** Completed authored strokes only. Mesh generation never runs in the controller sampling callback. */
internal class IvyStemRenderer(private val root: Entity, context: android.content.Context) {
    private class Stem(val geometry: IvyStemGeometry, wallMesh: DetectedSurface) {
        val growth = IvyStemGrowth(geometry.durationMs)
        val positions = geometry.positions.map { Vector3(it.x,it.y,it.z) }
        val normals = geometry.normals.map { Vector3(it.x,it.y,it.z) }
        val bounds = PlaneMeshGeometry.bounds(positions)
        var mesh: MeshResource? = null
        var owner: ModelEntity? = null
        var rings = 0
        var pose: IvyWallPose? = null
        var checkedMesh = wallMesh
        var valid = true
    }
    private val leaves = IvyLeafRenderer(context,root)
    private val stems = linkedMapOf<Long,Stem>()
    private val rejected = mutableMapOf<Long,DetectedSurface>()
    private val material = PhysicallyBasedMaterial.create().apply {
        setBaseColor(Color4(IvyStemTuning.BASE_RED,IvyStemTuning.BASE_GREEN,IvyStemTuning.BASE_BLUE,1f))
        setMetallic(0f); setRoughness(IvyStemTuning.HIGHLIGHT_ROUGHNESS)
        setCullingMode(MaterialCullingMode.NONE)
    }
    private var closed = false
    private var turn = 0
    internal var generated = 0; private set
    internal var uploads = 0; private set

    fun render(paths: List<IvyPath>, walls: Map<String,IvyWall>, tracking: Boolean, now: Long) {
        if(closed) return
        leaves.beginFrame()
        var budget = IvyStemTuning.MAX_UPLOADS_PER_TICK
        val start=if(paths.isEmpty()) 0 else turn++ % paths.size
        for(index in paths.indices) {
            val path=paths[(start+index)%paths.size]
            val wall = walls[path.planeId]
            if(!stems.containsKey(path.id) && tracking && wall?.valid==true && budget>0 && rejected[path.id]!=wall.local) {
                val began=System.nanoTime()
                val geometry = IvyStemGeometry.create(path,wall)
                if(geometry==null) { rejected[path.id]=wall.local; continue }
                stems[path.id]=Stem(geometry,wall.local); leaves.register(geometry.source); generated++; budget--
                Log.i(RoomIvySession.TAG,"IVY_STEM_GENERATED path=${path.id} plane=${path.planeId} source=PlayerAuthored rings=${geometry.rings} triangles=${geometry.indices(geometry.rings).size/3} durationMs=${geometry.durationMs} prepareMs=${(System.nanoTime()-began)/1_000_000f}")
            }
            val stem = stems[path.id] ?: continue
            if(wall!=null && stem.checkedMesh!=wall.local) {
                // Updated finite geometry may remove support. Hide; never repair or reconnect the path.
                stem.valid=stem.geometry.supportedBy(wall)
                stem.checkedMesh=wall.local
            }
            val visible = tracking && wall?.valid==true && stem.valid
            val progress = stem.growth.advance(now,visible)
            val rings = stem.geometry.visibleRings(progress)
            if(visible && rings>=2 && rings!=stem.rings && budget>0) {
                val model = MeshModel(stem.positions.subList(0,rings*stem.geometry.stride),stem.geometry.indices(rings),
                    normals=stem.normals.subList(0,rings*stem.geometry.stride))
                if(stem.mesh==null) {
                    MeshModel.validateOrThrow(model)
                    val mesh=MeshResource.createWithMeshModel(model,stem.bounds,"IvyStemMesh_${path.id}")
                    stem.mesh=mesh
                    stem.owner=ModelEntity(mesh,material).also { root.addChild(it); it.setName("IvyAuthoredStem_${path.id}"); liveOwners.incrementAndGet() }
                } else check(stem.mesh!!.replaceWithMeshModel(model,stem.bounds))
                stem.rings=rings; uploads++; budget--
            }
            stem.owner?.let { owner ->
                if(wall!=null && stem.pose!=wall.pose) {
                    val p=wall.pose.position; val q=wall.pose.rotation
                    owner.transform().setPosition(root.convertPositionFrom(Vector3(p.x,p.y,p.z),null))
                        .setQuaternion(root.convertRotationFrom(Quat(q.x,q.y,q.z,q.w),null))
                    stem.pose=wall.pose
                }
                if(owner.enabled!=visible) owner.enabled=visible
                leaves.render(path.id,owner,visible,if(stem.rings>0) stem.geometry.distances[stem.rings-1] else 0f,now,wall?.pose)
            }
        }
    }
    internal fun leafStats() = Triple(leaves.ready,leaves.count(),leaves.matureCount())
    internal fun count() = stems.values.count { it.owner!=null }
    internal fun completeCount() = stems.values.count { it.rings==it.geometry.rings }
    internal fun sources() = stems.values.map { it.geometry.source }
    fun close() {
        if(closed) return
        closed=true
        leaves.close()
        val materialWasAttached=stems.values.any { it.owner!=null }
        stems.values.forEach { it.growth.close(); it.owner?.let { owner -> owner.destroy(); liveOwners.decrementAndGet() } }
        if(!materialWasAttached) material.close() // No Entity ever owned this resource.
        // SDK-owned resources release with their last Entity; dropping these references completes ownership.
        stems.clear(); rejected.clear()
        Log.i(RoomIvySession.TAG,"IVY_STEM_CLEANUP generated=$generated uploads=$uploads liveOwners=${liveOwners.get()}")
    }
    companion object { internal val liveOwners=AtomicInteger(0) }
}
