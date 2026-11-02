package com.ivory.magicgardenspatial.content.roomgarden

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.ivy.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.MeshInstancesResource
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Transform
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

/** Four Stage-owned instanced batches. Leaf state and authored source identity remain independent. */
internal class IvyLeafRenderer(context:Context,private val root:Entity) {
    private class Leaf(val placement:IvyLeafPlacement,val key:String) {
        val growth=IvyLeafGrowth()
        var scale=-1f
        var created=false
        var submitted=false
        var failed=false
        var mature=false
    }
    private class Plan(val leaves:List<Leaf>) {
        var allowed=leaves.size
        var settled=false
        var requested=false
        var retired=false
        var pose:IvyWallPose?=null
        var visible=false
        var skip:String?=null
    }
    private class Batch(val owner:Entity,val instances:MeshInstancesResource)
    data class Metrics(val planned:Int,val requested:Int,val created:Int,val active:Int,val visible:Int,
                       val failed:Int,val retired:Int,val updates:Int,val batches:Int,val loadMs:Long,
                       val addMicros:Long,val maxAddMicros:Long,val updateMicros:Long,val maxUpdateMicros:Long)
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val templates=mutableListOf<Entity>()
    private val batches=mutableListOf<Batch>()
    private val paths=linkedMapOf<Long,Plan>()
    private val budget=IvyLeafBudget()
    private var adds=0
    private var closed=false
    private var planned=0;private var requested=0;private var created=0;private var failed=0;private var retired=0
    private var updates=0;private var loadMs=0L
    private var addNanos=0L;private var maxAddNanos=0L;private var updateNanos=0L;private var maxUpdateNanos=0L
    internal var ready=false; private set
    init {
        scope.launch {
            val loader=AssetModelLoader(context.applicationContext)
            val start=SystemClock.uptimeMillis()
            try {
                IvyLeafAssets.all.forEach { asset ->
                    val began=SystemClock.uptimeMillis()
                    val template=loader.load(asset);templates.add(template);root.addChild(template)
                    val models=mutableListOf<ModelComponent>()
                    fun inspect(entity:Entity) {
                        entity.components[ModelComponent::class.java]?.let(models::add)
                        entity.getChildren().forEach(::inspect)
                    }
                    inspect(template)
                    check(models.size==1 && models.single().materials.size==1) { "Leaf requires one mesh/material: ${asset.id}" }
                    // Offline validator also requires identity glTF nodes: no lost mesh-local transforms.
                    val bounds=template.getVisualBounds(root,true,true)
                    check(kotlin.math.abs(bounds.size.y-asset.sourceHeightMeters)<0.001f) { "Leaf scale mismatch: ${asset.id} $bounds" }
                    template.enabled=false;template.setName("IvyLeafTemplate_${asset.id}")
                    val model=models.single()
                    val resource=MeshInstancesResource.create("IvyHeartleaf_${asset.id}").also { it.toGlobal() }
                    // Reuse the imported hierarchy itself: no hidden duplicate ModelEntity or clone.
                    batches.add(Batch(template,resource))
                    template.setName("IvyLeafBatch_${asset.id}")
                    model.meshInstances=resource
                    Log.i(RoomIvySession.TAG,"IVY_LEAF_ASSET id=${asset.id} lod=${IvyLeafAssets.RUNTIME_LOD} loadMs=${SystemClock.uptimeMillis()-began} bytes=${asset.byteSize} instancing=true bounds=$bounds")
                }
                ready=true;loadMs=SystemClock.uptimeMillis()-start
                Log.i(RoomIvySession.TAG,"IVY_LEAF_READY templates=${templates.size} batches=${batches.size} totalMs=$loadMs maxScene=${IvyLeafTuning.MAX_PER_SCENE} policy=recent_revealed_strokes")
            } catch(cancel:CancellationException) { throw cancel }
            catch(error:Exception) { Log.e(RoomIvySession.TAG,"IVY_LEAF_FAILED reason=asset_or_batch_load stemsAvailable=true",error) }
        }
    }
    fun beginFrame() { adds=IvyLeafTuning.MAX_INSTANCE_ADDS_PER_TICK }
    private fun skip(id:Long,plan:Plan,reason:String) {
        if(plan.skip==reason) return
        plan.skip=reason
        Log.i(RoomIvySession.TAG,"IVY_LEAF_SKIPPED path=$id reason=$reason active=${count()} visible=${visibleCount()} reserved=${budget.reserved}")
    }
    fun register(source:IvyStemSource) {
        if(closed || paths.containsKey(source.path.id)) return
        val candidates=IvyLeafPlan.create(source)
        paths[source.path.id]=Plan(candidates.mapIndexed { i,p -> Leaf(p,"${source.path.id}_$i") });planned+=candidates.size
        Log.i(RoomIvySession.TAG,"IVY_LEAF_PLANNED path=${source.path.id} plane=${source.path.planeId} source=${source.origin} count=${candidates.size} reason=${if(candidates.isEmpty()) "short_or_invalid_path" else "awaiting_reveal"}")
    }
    private fun remove(leaf:Leaf) {
        if(leaf.submitted) { batches[leaf.placement.assetIndex].instances.remove(leaf.key);leaf.submitted=false }
        if(leaf.created) { leaf.created=false;liveOwners.decrementAndGet() }
        leaf.growth.close()
    }
    private fun retire(id:Long) {
        val plan=paths[id] ?: return
        plan.retired=true
        plan.leaves.forEach { remove(it);retired++ }
        Log.i(RoomIvySession.TAG,"IVY_LEAF_CLEANED path=$id reason=recent_stroke_budget planned=${plan.leaves.size} active=${count()} authoredPathAndStemRetained=true")
    }
    private fun visibleCount()=batches.sumOf { it.instances.count }
    private fun refreshBatches() { batches.forEach { if(it.owner.enabled!=!it.instances.isEmpty) it.owner.enabled=!it.instances.isEmpty } }
    fun render(id:Long,parent:Entity,visible:Boolean,revealedDistance:Float,now:Long,pose:IvyWallPose?=null) {
        if(closed) return
        val plan=paths[id] ?: return
        if(plan.retired || plan.leaves.isEmpty()) return
        if(!ready) { skip(id,plan,"assets_loading_or_failed");return }
        if(!plan.requested) {
            if(!visible) { skip(id,plan,"tracking_or_support_hidden");return }
            if(revealedDistance<plan.leaves.first().placement.distance) { skip(id,plan,"attachment_not_revealed");return }
            val grant=budget.admit(id,plan.leaves.size)
            grant.retired.forEach(::retire)
            if(grant.count==0) { skip(id,plan,"budget_retired");return }
            plan.requested=true;plan.allowed=grant.count;requested+=grant.count
            Log.i(RoomIvySession.TAG,"IVY_LEAF_REQUESTED path=$id count=${grant.count} reserved=${budget.reserved} max=${IvyLeafTuning.MAX_PER_SCENE} reclaimed=${grant.retired} policy=recent_revealed_strokes")
        }
        val poseChanged=pose==null || pose!=plan.pose
        val visibilityChanged=visible!=plan.visible
        plan.pose=pose;plan.visible=visible
        if(plan.settled && !poseChanged && !visibilityChanged) return
        for(index in 0 until plan.allowed) {
            val leaf=plan.leaves[index]
            if(leaf.failed) continue
            if(!visible) {
                if(leaf.submitted) { batches[leaf.placement.assetIndex].instances.remove(leaf.key);leaf.submitted=false }
                if(leaf.created && !leaf.mature) leaf.growth.advance(now,false,true)
                continue
            }
            if(leaf.placement.distance>revealedDistance && !leaf.created) continue
            if(leaf.mature && leaf.submitted && !poseChanged && !visibilityChanged) continue
            if(!leaf.submitted && adds<=0) { skip(id,plan,"frame_instance_budget");continue }
            val ratio=if(leaf.mature) 1f else leaf.growth.advance(now,true,true)
            val scale=leaf.placement.scale*ratio
            if(leaf.submitted && !poseChanged && !visibilityChanged && scale==leaf.scale) continue
            val p=leaf.placement.point;val q=leaf.placement.rotation
            val batch=batches[leaf.placement.assetIndex]
            val began=System.nanoTime()
            val operation=runCatching {
                val transform=Transform(parent.convertPositionTo(Vector3(p.x,p.y,p.z),root),
                    parent.convertRotationTo(Quat(q.x,q.y,q.z,q.w),root),Vector3(scale,scale,scale))
                if(leaf.submitted) batch.instances.update(leaf.key,transform) else {
                    adds--;batch.instances.add(MeshInstancesResource.Instance(leaf.key,transform))
                }
            }
            val ok=operation.getOrDefault(false)
            if(!ok) {
                // Permanent bounded failure, not a silent per-frame retry loop or a held reservation.
                leaf.failed=true;failed++;budget.releaseFailed(id)
                if(leaf.submitted) runCatching { batch.instances.remove(leaf.key) }
                leaf.submitted=false
                if(leaf.created) { leaf.created=false;liveOwners.decrementAndGet() }
                leaf.growth.close()
                Log.e(RoomIvySession.TAG,"IVY_LEAF_FAILED path=$id instance=${leaf.key} reason=sdk_instance_add_or_update failure=${operation.exceptionOrNull()?.javaClass?.simpleName ?: "returned_false"} reserved=${budget.reserved}")
                continue
            }
            val duration=System.nanoTime()-began
            if(leaf.submitted) { updateNanos+=duration;maxUpdateNanos=maxOf(maxUpdateNanos,duration) }
            else { addNanos+=duration;maxAddNanos=maxOf(maxAddNanos,duration) }
            if(!leaf.created) {
                leaf.created=true;created++;liveOwners.incrementAndGet()
                Log.i(RoomIvySession.TAG,"IVY_LEAF_CREATED path=$id instance=${leaf.key} asset=${leaf.placement.assetIndex} revealed=$revealedDistance distance=${leaf.placement.distance} createMs=${(System.nanoTime()-began)/1_000_000f} active=${count()}")
            }
            leaf.submitted=true;leaf.scale=scale;leaf.mature=ratio>=1f;updates++
        }
        plan.settled=plan.leaves.take(plan.allowed).all { it.failed || (it.mature && it.submitted==visible) }
        if(visibilityChanged) Log.i(RoomIvySession.TAG,"IVY_LEAF_VISIBILITY path=$id supported=$visible visible=${visibleCount()} active=${count()}")
        refreshBatches()
    }
    internal fun count()=paths.values.sumOf { p -> p.leaves.count { it.created } }
    internal fun matureCount()=paths.values.sumOf { p -> p.leaves.count { it.created && it.mature } }
    internal fun metrics()=Metrics(planned,requested,created,count(),visibleCount(),failed,retired,updates,batches.size,loadMs,addNanos/1000,maxAddNanos/1000,updateNanos/1000,maxUpdateNanos/1000)
    fun close() {
        if(closed) return
        val began=System.nanoTime()
        closed=true;scope.cancel()
        paths.values.forEach { p -> p.leaves.forEach(::remove) };paths.clear();budget.clear()
        templates.forEach { it.destroy() };templates.clear()
        batches.forEach { it.instances.close() };batches.clear();ready=false
        Log.i(RoomIvySession.TAG,"IVY_LEAF_CLEANUP reason=stage_close planned=$planned requested=$requested created=$created failed=$failed retired=$retired updates=$updates cleanupMs=${(System.nanoTime()-began)/1_000_000f} liveOwners=${liveOwners.get()}")
    }
    // Compatibility with existing lifecycle probes: counts logical resident leaves, not per-leaf Entities.
    companion object { internal val liveOwners=AtomicInteger(0) }
}
