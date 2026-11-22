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
import kotlinx.coroutines.*

/** Completed authored strokes only. Mesh generation never runs in the controller sampling callback. */
internal class IvyStemRenderer(private val root: Entity, context: android.content.Context,
    private val accepted:(IvyPath,IvyWall)->Unit = {_,_->},private val retracted:(Long)->Unit = {},
    private val restored:(Long)->Boolean = {false},
    private val admissible:(IvyPath)->Boolean={true},
    leafGate: () -> Boolean = { true }, // Performance B2; kept before capacity so trailing-lambda callers are unchanged.
    private val capacity: () -> Int = { IvyStrokeTuning.MAX_IVY_STROKES }) {
    private class Stem(val geometry: IvyStemGeometry, wallMesh: DetectedSurface,val restored:Boolean) {
        var firstSubmitted=false
        var fullSubmitted=false
        val growth = IvyStrokeAnimation(geometry.durationMs).also {if(restored) it.restoreMature()}
        val positions = geometry.positions.map { Vector3(it.x,it.y,it.z) }
        val normals = geometry.normals.map { Vector3(it.x,it.y,it.z) }
        val bounds = PlaneMeshGeometry.bounds(positions)
        var mesh: MeshResource? = null
        var owner: ModelEntity? = null
        var rings = 0
        var pose: IvyWallPose? = null
        /** MVP B5: live wall until the session rebinds the saved stroke to its frozen commit-time frame. */
        val support = IvyStemSupport(geometry.source.path.planeId,wallMesh)
        val boundPath get() = geometry.source.path.let { if(it.planeId==support.wallId) it else it.copy(planeId=support.wallId) }
        var reverseStartRings = 0
        var reverseObserved=false
    }
    private val leaves = IvyLeafRenderer(context,root,leafGate)
    private val stems = linkedMapOf<Long,Stem>()
    private val lifecycle = IvyStrokeLifecycle()
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private data class Prepared(val geometry:IvyStemGeometry,val placements:List<IvyLeafPlacement>,val micros:Long)
    private class Pending(val path:IvyPath,val wall:IvyWall) {
        var result:Prepared?=null
        var done=false
        var job:Job?=null
    }
    private var pending:Pending?=null
    private val supportJobs=mutableMapOf<Long,Job>()
    private val rejected = mutableMapOf<Long,DetectedSurface>()
    private val material = PhysicallyBasedMaterial.create().apply {
        toGlobal() // A whole-stroke eviction may temporarily remove the last ModelComponent user.
        setBaseColor(Color4(IvyStemTuning.BASE_RED,IvyStemTuning.BASE_GREEN,IvyStemTuning.BASE_BLUE,1f))
        setMetallic(0f); setRoughness(IvyStemTuning.HIGHLIGHT_ROUGHNESS)
        setCullingMode(MaterialCullingMode.NONE)
    }
    init { IvyRestoreTrace.mark("IVY_INIT_STEM_MATERIAL_DONE") } // Performance B2: log-only init breakdown.
    private var closed = false
    private var turn = 0
    internal var generated = 0; private set
    internal var uploads = 0; private set
    private var uploadNanos=0L
    private var maxUploadNanos=0L
    private val releasedPaths=linkedSetOf<Long>()
    private val deletedPaths=mutableSetOf<Long>()
    private var lastTime=0L
    private var lastTracking=false

    fun retract(id: Long, now: Long=lastTime): Boolean {
        val stem=stems[id] ?: return false
        if(id !in lifecycle.ids || retractingIds().size>=IvyRetractionTuning.MAX_RETRACTING) return false
        val distance=if(stem.rings>=2) stem.geometry.sourceDistances[stem.rings-1] else 0f
        val progress=distance/stem.geometry.sourceDistances.last()
        if(!stem.growth.retract(progress,now,lastTracking && stem.owner?.enabled==true)) return false
        stem.reverseStartRings=stem.rings
        lifecycle.release(id);releasedPaths.add(id);deletedPaths.add(id);leaves.retract(id,distance)
        retracted(id) // Only after the existing whole-stroke transition succeeds.
        Log.i(RoomIvySession.TAG,"IVY_RETRACT_BEGIN path=$id displayedDistance=$distance active=${lifecycle.ids} retracting=${retractingIds()}")
        return true
    }
    internal fun retractingIds()=stems.filterValues { it.growth.phase==IvyStrokePhase.RETRACTING }.keys.toList()
    internal fun phases()=stems.mapValues { it.value.growth.phase }
    internal fun visibleIds()=stems.filterValues {it.owner?.enabled==true}.keys.toList()
    internal fun instanceScales(id:Long)=leaves.instanceScales(id)
    internal fun ringCounts()=stems.mapValues { it.value.rings }
    internal fun submittedTriangles()=stems.values.sumOf { if(it.owner?.enabled==true && it.rings>=2) it.geometry.indices(it.rings).size/3 else 0 }
    internal fun eraseCandidates()=stems.filter { (id,s) -> id in lifecycle.ids && s.owner?.enabled==true && s.rings>=2 }
        .map { (id,s) -> IvyEraseCandidate(s.boundPath,s.geometry.sourceDistances[s.rings-1]) }
    /**
     * MVP B5: a stroke committed in this session moves to the frozen wall frame its saved record is bound to,
     * the same frame a restored stroke uses. No effect on restored stems or on an already bound stem.
     */
    fun rebind(id:Long,frame:IvyWall):Boolean {
        val stem=stems[id] ?: return false
        if(stem.support.wallId==frame.id) return true
        if(stem.restored || !stem.support.rebind(frame)) return false
        supportJobs.remove(id)?.cancel()
        Log.i(RoomIvySession.TAG,"IVY_STEM_REBOUND path=$id frame=${frame.id} visible=${stem.owner?.enabled}")
        return true
    }
    /** Wall-map key of every stem: the live plane ID or the frozen frame ID. */
    internal fun wallIds()=stems.mapValues { it.value.support.wallId }

    fun render(paths: List<IvyPath>, walls: Map<String,IvyWall>, tracking: Boolean, now: Long,
               viewer: com.ivory.magicgardenspatial.domain.surface.SurfacePoint?=null): Set<Long> {
        if(closed) return emptySet()
        lastTime=now;lastTracking=tracking
        val limit=capacity()
        if(limit!=lifecycle.capacity) {
            lifecycle.updateCapacity(limit)
            Log.i(RoomIvySession.TAG,"IVY_CAPACITY_APPLIED limit=$limit retained=${lifecycle.ids} retracting=${retractingIds()}")
        }
        val removed=linkedSetOf<Long>()
        for(id in retractingIds()) {
            val stem=checkNotNull(stems[id])
            if(stem.growth.finished && leaves.retractionComplete(id)) retire(id)
        }
        // A live decrease retires oldest-first, honoring the existing two-object reverse-growth budget.
        while(tracking) {
            val excess=lifecycle.excessCandidate ?: break
            if(!retract(excess,now)) break
        }
        if(pending?.path?.id?.let { id -> paths.none { it.id==id } }==true) {
            pending?.job?.cancel();pending=null
        }
        leaves.beginFrame()
        var budget = IvyStemTuning.MAX_UPLOADS_PER_TICK
        // Completion order, not animation/reveal order. Invalid candidates never evict a retained object.
        for(path in paths) {
            if(lifecycle.excessCandidate!=null) break
            if(stems.containsKey(path.id)) continue
            if(path.id in deletedPaths || !admissible(path)) {removed.add(path.id);continue}
            if(restored(path.id) && !lifecycle.canRestore(path.id)) continue
            if(budget<=0) break
            val wall=walls[path.planeId]
            if(!tracking) continue
            if(wall?.valid!=true) { removed.add(path.id);continue }
            val began=System.nanoTime()
            val candidate=pending
            if(candidate==null || candidate.path.id!=path.id || candidate.wall.local!=wall.local) {
                candidate?.job?.cancel()
                prepare(path,wall)
                break
            }
            if(!candidate.done) break
            val prepared=candidate.result
            if(prepared==null) { pending=null;removed.add(path.id);continue }
            val geometry=prepared.geometry
            // Prepare immutable foliage before changing ownership. No native allocation at admission.
            val placements=prepared.placements
            val victim=lifecycle.evictionCandidate
            if(victim!=null && !retract(victim,now)) break
            check(lifecycle.accept(path.id,restored(path.id)).accepted)
            val stem=Stem(geometry,wall.local,restored(path.id))
            pending=null
            stems[path.id]=stem;leaves.register(geometry.source,placements,stem.restored);generated++;budget--
            accepted(path,wall) // Completed, finite-wall validated and prepared; never a guide/draft.
            Log.i(RoomIvySession.TAG,"IVY_STROKE_ACCEPTED path=${path.id} capacity=${lifecycle.capacity} retractingVictim=$victim retained=${lifecycle.ids} rings=${geometry.rings} sides=${geometry.radialSides} triangles=${geometry.indices(geometry.rings).size/3} leaves=${placements.size} mainCommitMs=${(System.nanoTime()-began)/1_000_000f} workerPrepareMs=${prepared.micros/1000f}")
        }
        val entries=stems.values.toList()
        val start=if(entries.isEmpty()) 0 else turn++ % entries.size
        // Retractions have priority within the existing upload/update budgets; all active strokes rotate fairly.
        val ordered=entries.indices.map { entries[(start+it)%entries.size] }.sortedBy { if(it.growth.phase==IvyStrokePhase.RETRACTING) 0 else 1 }
        for(stem in ordered) {
            val path=stem.geometry.source.path
            val wall = walls[stem.support.wallId]
            stem.support.changed(wall)?.let { mesh ->
                // Updated finite geometry may remove support: recheck it; never repair or reconnect the path.
                // MVP B5: the last validated visibility is kept while the worker rechecks, so a live plane
                // refinement (about 2.5 per second on a headset) cannot blink the stroke. Unsupported still hides.
                val checkedWall=checkNotNull(wall)
                supportJobs.remove(path.id)?.cancel()
                supportJobs[path.id]=scope.launch {
                    val supported=withContext(Dispatchers.Default) { stem.geometry.supportedBy(checkedWall) }
                    if(!closed && stems[path.id]===stem) stem.support.resolved(mesh,supported)
                }
            }
            val visible = stem.support.visible(tracking,wall)
            // Unsupported wall geometry stays hidden. Its retraction can finish while other tracked walls work.
            val reverse=stem.growth.phase==IvyStrokePhase.RETRACTING
            val progress = stem.growth.advance(now,visible || (reverse && tracking),leaves.isMature(path.id))
            val rings = if(reverse && stem.growth.reverseProgress<=IvyRetractionTuning.LEAF_SHRINK_PHASE)
                stem.reverseStartRings else if(reverse) IvyStrokeAnimation.visibleRetractionRings(stem.geometry.sourceDistances,progress)
                else stem.geometry.visibleRings(progress)
            if(visible && rings>=2 && rings!=stem.rings && budget>0) {
                val uploadStart=System.nanoTime()
                val firstUpload=stem.mesh==null
                val model = MeshModel(stem.positions.subList(0,rings*stem.geometry.stride),stem.geometry.indices(rings),
                    normals=stem.normals.subList(0,rings*stem.geometry.stride))
                val uploaded=runCatching {
                    if(stem.mesh==null) {
                        MeshModel.validateOrThrow(model)
                        val mesh=MeshResource.createWithMeshModel(model,stem.bounds,"IvyStemMesh_${path.id}")
                        try {
                            val owner=ModelEntity(mesh,material)
                            try { root.addChild(owner);owner.setName("IvyAuthoredStem_${path.id}") }
                            catch(error:Exception) { owner.destroy();throw error }
                            stem.owner=owner;stem.mesh=mesh;liveOwners.incrementAndGet()
                        } catch(error:Exception) { if(mesh.valid) mesh.close();throw error }
                    } else check(stem.mesh!!.replaceWithMeshModel(model,stem.bounds))
                }
                val elapsed=System.nanoTime()-uploadStart
                uploadNanos+=elapsed;maxUploadNanos=maxOf(maxUploadNanos,elapsed)
                if(elapsed>20_000_000) Log.w(RoomIvySession.TAG,"IVY_STEM_UPLOAD_SLOW path=${path.id} first=$firstUpload rings=$rings durationMs=${elapsed/1_000_000f}")
                budget--
                if(uploaded.isSuccess) {
                    stem.rings=rings;uploads++
                    if(stem.restored && firstUpload) IvyRestoreTrace.mark("STEM_MESH","id=${path.id} durationMs=${elapsed/1e6} rings=$rings total=${stem.geometry.rings}")
                }
                else Log.e(RoomIvySession.TAG,"IVY_STEM_UPLOAD_RETRY path=${path.id}",uploaded.exceptionOrNull())
            }
            stem.owner?.let { owner ->
                if(wall!=null && stem.pose!=wall.pose) {
                    val p=wall.pose.position; val q=wall.pose.rotation
                    owner.transform().setPosition(root.convertPositionFrom(Vector3(p.x,p.y,p.z),null))
                        .setQuaternion(root.convertRotationFrom(Quat(q.x,q.y,q.z,q.w),null))
                    stem.pose=wall.pose
                }
                val shown=visible && rings>=2
                if(owner.enabled!=shown) owner.enabled=shown
                leaves.render(path.id,owner,visible,if(stem.rings>0) stem.geometry.sourceDistances[stem.rings-1] else 0f,now,wall?.pose,viewer,
                    stem.growth.reverseProgress.takeIf { stem.growth.phase==IvyStrokePhase.RETRACTING })
                if(reverse && shown && stem.growth.reverseProgress>0f && stem.growth.reverseProgress<1f && !stem.reverseObserved) {
                    stem.reverseObserved=true
                    Log.i(RoomIvySession.TAG,"IVY_RETRACT_VISIBLE path=${path.id} restored=${stem.restored} progress=${stem.growth.reverseProgress} rings=${stem.rings} startRings=${stem.reverseStartRings}")
                }
                if(stem.restored && shown && !stem.firstSubmitted) {stem.firstSubmitted=true;IvyRestoreTrace.mark("FIRST_SUBMITTED","id=${path.id}")}
                if(stem.restored && shown && stem.rings==stem.geometry.rings && leaves.isMature(path.id) && !stem.fullSubmitted) {
                    stem.fullSubmitted=true;IvyRestoreTrace.mark("FULL_SUBMITTED","id=${path.id}")
                }
            }
        }
        removed.addAll(releasedPaths);releasedPaths.clear()
        return removed
    }
    private fun prepare(path:IvyPath,wall:IvyWall) {
        if(restored(path.id)) IvyRestoreTrace.mark("PREPARE_BEGIN","id=${path.id}")
        val candidate=Pending(path,wall);pending=candidate
        candidate.job=scope.launch {
            try {
                val result=withContext(Dispatchers.Default) {
                    val start=System.nanoTime()
                    IvyStemGeometry.create(path,wall)?.let { geometry ->
                        val generated=System.nanoTime()
                        val placements=IvyLeafPlan.create(geometry.source)
                        if(restored(path.id)) IvyRestoreTrace.mark("PREPARE_END","id=${path.id} geometryMs=${(generated-start)/1e6} leafPlanMs=${(System.nanoTime()-generated)/1e6}")
                        Prepared(geometry,placements,(System.nanoTime()-start)/1000)
                    }
                }
                if(!closed && pending===candidate) { candidate.result=result;candidate.done=true }
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) {
                if(!closed && pending===candidate) { candidate.done=true;candidate.result=null }
                Log.e(RoomIvySession.TAG,"IVY_STROKE_PREPARE_FAILED path=${path.id}",error)
            }
        }
    }
    private fun retire(id:Long): Boolean {
        val began=System.nanoTime()
        if(!leaves.removeStroke(id)) return false
        supportJobs.remove(id)?.cancel()
        stems.remove(id)?.let { stem ->
            stem.growth.close()
            stem.owner?.let { it.destroy();liveOwners.decrementAndGet() }
            stem.owner=null;stem.mesh=null
        }
        rejected.remove(id)
        Log.i(RoomIvySession.TAG,"IVY_STROKE_EVICTED path=$id wholeStroke=true cleanupMs=${(System.nanoTime()-began)/1_000_000f}")
        return true
    }
    /** Read-only (Performance B2): a restored stroke is fully submitted (stem + mature foliage) or already leaving. */
    internal fun restoreSettled(id:Long):Boolean {
        if(id in deletedPaths) return true
        val stem=stems[id] ?: return false
        return stem.growth.phase==IvyStrokePhase.RETRACTING || stem.fullSubmitted
    }
    internal fun retainedIds()=lifecycle.ids
    internal fun activeCapacity()=lifecycle.capacity
    internal fun leafMetrics()=leaves.metrics()
    internal fun lodCounts()=leaves.lodCounts()
    internal fun uploadMicros()=uploadNanos/1000 to maxUploadNanos/1000
    internal fun leafStats() = Triple(leaves.ready,leaves.count(),leaves.matureCount())
    internal fun count() = stems.values.count { it.owner!=null }
    internal fun completeCount() = stems.values.count { it.growth.phase!=IvyStrokePhase.RETRACTING && it.rings==it.geometry.rings }
    internal fun sources() = stems.values.map { it.geometry.source }
    fun close() {
        if(closed) return
        closed=true
        scope.cancel();pending=null;supportJobs.clear()
        leaves.close()
        stems.values.forEach { it.growth.close(); it.owner?.let { owner -> owner.destroy(); liveOwners.decrementAndGet() } }
        material.close()
        // SDK-owned resources release with their last Entity; dropping these references completes ownership.
        stems.clear(); rejected.clear();lifecycle.clear();releasedPaths.clear();deletedPaths.clear()
        Log.i(RoomIvySession.TAG,"IVY_STEM_CLEANUP generated=$generated uploads=$uploads liveOwners=${liveOwners.get()}")
    }
    companion object { internal val liveOwners=AtomicInteger(0) }
}
