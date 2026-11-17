package com.ivory.magicgardenspatial.content.roomgarden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

/** Stage-owned geometry/material/LOD batches. Stroke ownership never depends on native handles. */
internal class IvyLeafRenderer(context: Context, private val root: Entity,
    /** Performance B2: Main-thread leaf clone/native init waits for this (Full: plant loading settled). */
    private val nativeGate: () -> Boolean = { true }) {
    private class Leaf(val placement: IvyLeafPlacement, val key: String) {
        var growth = IvyLeafGrowth()
        var scale = -1f
        var created = false
        var mature = false
        var lod = -1
        var desired = 0
        var retryAt = 0L
        var pose: IvyWallPose? = null
        var reverseScale = 0f
        var reverseDone = false
    }
    private class Plan(val source: IvyStemSource, val leaves: List<Leaf>) {
        var settled = false
        var requested = false
        var pose: IvyWallPose? = null
        var visible = false
        var qualityAt = Long.MIN_VALUE
        var qualityCount = -1
        var retiring = false
        var reverseStart: Float? = null
    }
    private class Batch(val owner: Entity, val model: ModelComponent, var instances: MeshInstancesResource,
                        val lod: Int, val asset: Int) {
        val entries = linkedMapOf<String, Transform>()
        var dirty = false
    }
    data class Metrics(val planned: Int, val requested: Int, val created: Int, val active: Int, val visible: Int,
                       val failed: Int, val retired: Int, val updates: Int, val batches: Int, val loadMs: Long,
                       val addMicros: Long, val maxAddMicros: Long, val updateMicros: Long, val maxUpdateMicros: Long,
                       val retainedPlans: Int, val retainedLeaves: Int, val triangles: Int, val migrations: Int,
                       val repairs: Int, val pending: Int)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val loader = AssetModelLoader(context.applicationContext)
    private val templates = mutableListOf<Entity>()
    private val batches = arrayOfNulls<Batch>(12)
    private val loading = mutableSetOf<Int>()
    private val loadFailed = mutableSetOf<Int>()
    private val paths = linkedMapOf<Long, Plan>()
    private var adds = 0
    private var writes = 0
    private var deadline = 0L
    private var closed = false
    private var planned = 0; private var requested = 0; private var created = 0
    private var failed = 0; private var retired = 0; private var resident = 0
    private var updates = 0; private var migrations = 0; private var repairs = 0; private var loadMs = 0L
    private var addNanos = 0L; private var maxAddNanos = 0L
    private var updateNanos = 0L; private var maxUpdateNanos = 0L
    internal var ready = false; private set

    init { ensureLod(0) }

    /** Lazy: the ordinary short-stroke case decodes only four models, never one per leaf. */
    private fun ensureLod(lod: Int) {
        if(closed || lod in loading || lod in loadFailed || (0..3).all { batches[lod*4+it] != null }) return
        if(lod>0 && !ready) return
        loading.add(lod)
        scope.launch {
            val start = SystemClock.uptimeMillis()
            IvyRestoreTrace.mark("LEAF_ASSETS_BEGIN","lod=$lod")
            try {
                // Performance B2: worker imports (template prefetch) start now; the Main-thread clone and
                // native batch initialization never run inside the caller (renderer construction) and wait
                // for the session gate so they do not take Main slots from Full plant admission.
                launch { IvyLeafAssets.lods[lod].forEach { loader.prefetchQuietly(it) } }
                yield()
                while(!closed && !runCatching { nativeGate() }.getOrDefault(true)) delay(33)
                if(closed) return@launch
                IvyLeafAssets.lods[lod].forEachIndexed { assetIndex, asset ->
                    // Performance B2: an independently owned clone of the process-level pristine import
                    // (own material instance, falls back to a fresh import). Everything below is unchanged
                    // and operates only on this session-owned copy.
                    val template = loader.instantiate(asset)
                    val initBegin=System.nanoTime()
                    if(closed) { template.destroy();return@launch }
                    templates.add(template);template.enabled=false;root.addChild(template)
                    val models = mutableListOf<ModelComponent>()
                    fun inspect(entity: Entity) {
                        entity.components[ModelComponent::class.java]?.let(models::add)
                        entity.getChildren().forEach(::inspect)
                    }
                    inspect(template)
                    check(models.size==1 && models.single().materials.size==1) { "Leaf requires identity nodes and one mesh/material: "+asset.id }
                    // Inspect geometry even while an ancestor is hidden during a Stage transition.
                    val bounds=template.getVisualBounds(root,true,false)
                    check(kotlin.math.abs(bounds.size.y-asset.sourceHeightMeters)<0.001f) { "Leaf scale mismatch: "+asset.id+" bounds="+bounds }
                    template.enabled=false
                    val model=models.single()
                    // All three LODs share the original four imported PBR materials/textures.
                    if(lod>0) model.materials[0]=checkNotNull(batches[assetIndex]).model.materials[0]
                    val instances=MeshInstancesResource.create("IvyHeartleaf_"+asset.id).also { it.toGlobal() }
                    val batch=Batch(template,model,instances,lod,assetIndex)
                    batches[lod*4+assetIndex]=batch
                    model.meshInstances=instances;template.setName("IvyLeafBatch_"+asset.id)
                    IvyRestoreTrace.mark("LEAF_MATERIAL_INIT","asset=${asset.id} durationMs=${(System.nanoTime()-initBegin)/1e6}")
                    Log.i(RoomIvySession.TAG,"IVY_LEAF_ASSET id="+asset.id+" lod=$lod bytes="+asset.byteSize+" materialShared="+(lod>0))
                    // Performance B2: let queued frames/input run between ~1 s native batch inits.
                    yield()
                    if(closed) return@launch
                }
                if(lod==0) ready=true
                IvyRestoreTrace.mark("LEAF_ASSETS_END","lod=$lod durationMs=${SystemClock.uptimeMillis()-start}")
                loadMs+=SystemClock.uptimeMillis()-start
                paths.values.forEach { it.settled=false }
                Log.i(RoomIvySession.TAG,"IVY_LEAF_READY lod=$lod batches="+batches.count { it!=null }+" loadMs="+(SystemClock.uptimeMillis()-start)+" cap=whole_strokes_only")
            } catch(cancel: CancellationException) { throw cancel }
            catch(error: Exception) {
                loadFailed.add(lod)
                Log.e(RoomIvySession.TAG,"IVY_LEAF_FAILED reason=lod_load lod=$lod fallback=available_geometry",error)
            } finally { loading.remove(lod) }
        }
    }

    fun beginFrame() {
        deadline=System.nanoTime()+IvyLeafTuning.FRAME_CPU_BUDGET_NANOS
        adds=IvyLeafTuning.MAX_INSTANCE_ADDS_PER_TICK
        writes=IvyLeafTuning.MAX_INSTANCE_UPDATES_PER_TICK
        batches.filterNotNull().filter { it.dirty }.forEach(::repair)
    }
    fun register(source: IvyStemSource, placements: List<IvyLeafPlacement> = IvyLeafPlan.create(source),fullyGrown:Boolean=false) {
        if(closed || paths.containsKey(source.path.id)) return
        paths[source.path.id]=Plan(source,placements.mapIndexed { i,p -> Leaf(p,source.path.id.toString()+"_"+i).also {
            if(fullyGrown) {it.mature=true;it.growth.close()}
        } })
        planned+=placements.size
        Log.i(RoomIvySession.TAG,"IVY_LEAF_PLANNED path="+source.path.id+" count="+placements.size+" leafCap=none")
    }

    /** Rebinding from the retained ownership map repairs a failed native removal without stale IDs. */
    private fun repair(batch: Batch): Boolean {
        var replacement: MeshInstancesResource?=null
        return try {
            replacement=MeshInstancesResource.create("IvyRepaired_"+batch.lod+"_"+batch.asset,
                batch.entries.map { MeshInstancesResource.Instance(it.key,it.value) }).also { it.toGlobal() }
            val old=batch.instances
            batch.model.meshInstances=replacement;batch.instances=replacement;old.close()
            batch.dirty=false;repairs++
            true
        } catch(error: Exception) {
            replacement?.close();batch.dirty=true
            Log.e(RoomIvySession.TAG,"IVY_LEAF_BATCH_REPAIR_PENDING lod="+batch.lod+" asset="+batch.asset,error)
            false
        }
    }
    private fun removeNative(batch: Batch, key: String): Boolean {
        batch.entries.remove(key)
        val ok=runCatching { batch.instances.remove(key) || batch.instances.get(key)==null }.getOrDefault(false)
        if(ok) return true
        batch.dirty=true
        return repair(batch)
    }
    fun removeStroke(id: Long): Boolean {
        val plan=paths[id] ?: return true
        plan.retiring=true
        var removed=true
        plan.leaves.forEach { leaf ->
            if(leaf.lod>=0) {
                val batch=batches[leaf.lod*4+leaf.placement.assetIndex]
                if(batch==null || removeNative(batch,leaf.key)) leaf.lod=-1 else removed=false
            }
            leaf.growth.close()
        }
        if(!removed) return false // Admission waits; retry/rebuild retains the cleanup ownership map.
        finishRemoval(id,plan)
        refreshBatches()
        Log.i(RoomIvySession.TAG,"IVY_LEAF_CLEANED path=$id reason=whole_stroke_eviction plans="+paths.size+" resident=$resident")
        return true
    }
    private fun finishRemoval(id: Long,plan: Plan) {
        paths.remove(id)
        plan.leaves.forEach { leaf ->
            leaf.lod=-1;leaf.growth.close()
            if(leaf.created) { leaf.created=false;resident--;liveOwners.decrementAndGet();retired++ }
        }
    }
    private fun refreshBatches() = batches.filterNotNull().forEach {
        val visible=it.entries.isNotEmpty()
        if(it.owner.enabled!=visible) it.owner.enabled=visible
    }
    private fun visibleCount()=batches.filterNotNull().sumOf { it.instances.count }

    fun retract(id: Long, displayedDistance: Float) {
        val plan=paths[id] ?: return
        if(plan.reverseStart!=null) return
        plan.reverseStart=displayedDistance;plan.settled=false
        plan.leaves.forEach { it.reverseScale=it.scale.coerceAtLeast(0f);it.growth.close() }
    }
    fun retractionComplete(id: Long)=paths[id]?.let { p -> p.leaves.all { !it.created || it.reverseDone || it.lod<0 } } ?: true
    fun isMature(id: Long)=paths[id]?.let { p -> p.leaves.all { it.created && it.mature } } ?: false

    fun render(id: Long, parent: Entity, visible: Boolean, revealedDistance: Float, now: Long,
               pose: IvyWallPose?=null, viewer: SurfacePoint?=null, reverseProgress: Float?=null) {
        if(closed || !ready) return
        val plan=paths[id] ?: return
        if(plan.retiring) return
        if(plan.leaves.isEmpty()) return
        if(!plan.requested && visible && revealedDistance>=plan.leaves.first().placement.distance) {
            plan.requested=true;requested+=plan.leaves.size
        }
        val poseChanged=pose==null || pose!=plan.pose
        val visibilityChanged=visible!=plan.visible
        val total=paths.values.sumOf { it.leaves.size }
        val qualityChanged=poseChanged || total!=plan.qualityCount || now-plan.qualityAt>=IvyFoliageQuality.RECHECK_MS || plan.qualityAt==Long.MIN_VALUE
        var changed=false
        if(qualityChanged) {
            plan.qualityAt=now;plan.qualityCount=total
            plan.leaves.forEach { leaf ->
                val point=pose?.toStage(leaf.placement.point)
                val distance=if(viewer!=null && point!=null) (point-viewer).length() else null
                val desired=IvyFoliageQuality.lod(total,distance,leaf.desired)
                if(leaf.desired!=desired) { leaf.desired=desired;changed=true }
                if(reverseProgress==null && visible && revealedDistance>=leaf.placement.distance) ensureLod(desired)
            }
        }
        plan.pose=pose;plan.visible=visible
        if(plan.settled && !poseChanged && !visibilityChanged && !changed && reverseProgress==null) return
        var settled=true
        for(leaf in plan.leaves) {
            val old=if(leaf.lod>=0) batches[leaf.lod*4+leaf.placement.assetIndex] else null
            if(reverseProgress!=null && (!leaf.created || leaf.reverseDone)) continue
            if(!visible) {
                if(old!=null) { if(removeNative(old,leaf.key)) leaf.lod=-1 else settled=false }
                if(leaf.created && !leaf.mature) leaf.growth.advance(now,false,true)
                if(!leaf.mature) settled=false
                continue
            }
            if(leaf.placement.distance>revealedDistance && !leaf.created) { settled=false;continue }
            // Missing/failed lower LOD never suppresses a leaf; retain an already-loaded model.
            if(reverseProgress==null) ensureLod(leaf.desired)
            val target=if(reverseProgress!=null) old ?: checkNotNull(batches[leaf.placement.assetIndex]) else
                batches[leaf.desired*4+leaf.placement.assetIndex] ?: old ?: checkNotNull(batches[leaf.placement.assetIndex])
            val leafPoseChanged=pose==null || leaf.pose!=pose
            if(reverseProgress==null && leaf.mature && old===target && !leafPoseChanged && !visibilityChanged) continue
            val adding=old!==target
            if(now<leaf.retryAt || System.nanoTime()>=deadline || (adding && adds<=0) || (!adding && writes<=0) || target.dirty) { settled=false;continue }
            val ratio=if(leaf.mature) 1f else if(reverseProgress!=null) 0f else leaf.growth.advance(now,true,true)
            val scale=if(reverseProgress==null) leaf.placement.scale*ratio else leaf.reverseScale*
                IvyStrokeAnimation.leafFactor(leaf.placement.distance,checkNotNull(plan.reverseStart),reverseProgress)
            if(reverseProgress!=null && scale<=0f) {
                writes--
                if(old==null || removeNative(old,leaf.key)) { leaf.lod=-1;leaf.reverseDone=true }
                else settled=false
                continue
            }
            if(old===target && !leafPoseChanged && !visibilityChanged && scale==leaf.scale) { if(!leaf.mature) settled=false;continue }
            val began=System.nanoTime()
            val operation=runCatching {
                val p=leaf.placement.point;val q=leaf.placement.rotation
                val transform=Transform(parent.convertPositionTo(Vector3(p.x,p.y,p.z),root),
                    parent.convertRotationTo(Quat(q.x,q.y,q.z,q.w),root),Vector3(scale,scale,scale))
                if(adding) { adds--;check(target.instances.add(MeshInstancesResource.Instance(leaf.key,transform))) }
                else { writes--;check(target.instances.update(leaf.key,transform)) }
                target.entries[leaf.key]=transform
                if(adding && old!=null) {
                    check(removeNative(old,leaf.key))
                    migrations++
                }
            }
            if(operation.isFailure) {
                failed++;leaf.retryAt=now+500;settled=false
                if(adding) removeNative(target,leaf.key)
                if(!leaf.created) { leaf.growth.close();leaf.growth=IvyLeafGrowth() }
                Log.e(RoomIvySession.TAG,"IVY_LEAF_RETRY path=$id instance="+leaf.key+" retained=true",operation.exceptionOrNull())
                continue
            }
            val duration=System.nanoTime()-began
            if(adding) { addNanos+=duration;maxAddNanos=maxOf(maxAddNanos,duration) }
            else { updateNanos+=duration;maxUpdateNanos=maxOf(maxUpdateNanos,duration) }
            if(!leaf.created) { leaf.created=true;created++;resident++;liveOwners.incrementAndGet() }
            leaf.lod=target.lod;leaf.scale=scale;leaf.mature=ratio>=1f;leaf.pose=pose;updates++
            if(!leaf.mature) settled=false
        }
        plan.settled=settled
        refreshBatches()
    }
    internal fun count()=resident
    internal fun matureCount()=paths.values.sumOf { p -> p.leaves.count { it.created && it.mature } }
    internal fun metrics()=Metrics(planned,requested,created,count(),visibleCount(),failed,retired,updates,
        batches.count { it!=null },loadMs,addNanos/1000,maxAddNanos/1000,updateNanos/1000,maxUpdateNanos/1000,
        paths.size,paths.values.sumOf { it.leaves.size },batches.filterNotNull().sumOf {
            it.entries.size*IvyLeafAssets.triangles[it.lod][it.asset]
        },migrations,repairs,paths.values.sumOf { p -> p.leaves.count { !it.created } })
    internal fun strokeInstanceIds(id: Long)=paths[id]?.leaves?.filter { it.lod>=0 }?.map { it.key }.orEmpty()
    internal fun instanceScales(id: Long)=paths[id]?.leaves?.filter { it.lod>=0 }?.associate { it.key to it.scale }.orEmpty()
    internal fun lodCounts()=(0..2).map { lod -> batches.filterNotNull().filter { it.lod==lod }.sumOf { it.entries.size } }
    fun close() {
        if(closed) return
        val began=System.nanoTime()
        closed=true;scope.cancel()
        paths.keys.toList().forEach(::removeStroke)
        templates.forEach { it.destroy() };templates.clear()
        batches.filterNotNull().forEach { it.instances.close() };batches.fill(null);ready=false
        paths.toMap().forEach { (id,plan) -> finishRemoval(id,plan) }
        Log.i(RoomIvySession.TAG,"IVY_LEAF_CLEANUP planned=$planned created=$created retired=$retired failed=$failed updates=$updates cleanupMs="+(System.nanoTime()-began)/1_000_000f+" liveOwners="+liveOwners.get())
    }
    companion object { internal val liveOwners=AtomicInteger(0) }
}
