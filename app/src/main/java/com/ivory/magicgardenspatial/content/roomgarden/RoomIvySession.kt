package com.ivory.magicgardenspatial.content.roomgarden

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.simulation.CollisionCastHitMode
import com.pico.spatial.core.ecs.simulation.CollisionGroup
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.controller.ControllerTrackingData
import com.pico.spatial.tracking.controller.ControllerPose
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject

data class IvyPlantingUiState(val planting:Boolean=false,val paths:Int=0,val status:String="Temporary wall paths",val erasing:Boolean=false,
    /** Player-facing reason why Plant/Erase cannot work right now; null when nothing blocks it. */
    val hint:String?=null,
    /** MVP B4: the one routine line a player sees in the toolbar; [status] is the raw line for DEV. */
    val guidance:String?=null) {
    val editing get()=planting || erasing
}

/** Stage-session owner. Native callbacks only cache snapshots; all ECS/drawing work stays on main. */
internal class RoomIvySession(private val planes:IvySurfaceSource, private val context:android.content.Context):RoomGardenFeature {
    /** v1.1 Immersive Garden: fixed panels, its own stroke file, no anchors. False = the real-room garden, unchanged. */
    private val virtual=planes.virtual
    private fun com.ivory.magicgardenspatial.platform.GardenDataServices.strokes()=strokes(virtual)
    private val application=context.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication
    private val progression get()=application.productivityRewards
    private var capacityEpoch:String?=null
    private val resetRetention=com.ivory.magicgardenspatial.domain.developer.DeveloperIvyRetention()
    private val debuggable=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
    private var lastCapacity:IvyCapacitySelection?=null
    private fun effectiveCapacity():Int {
        val snapshot=progression.state.value
        val selected=IvyCapacityPolicy.resolve(snapshot,debuggable,
            com.ivory.magicgardenspatial.platform.DeveloperFeatures.ivyCapacityOverride)
        if(selected!=lastCapacity) {
            Log.i(TAG,"IVY_CAPACITY source=${selected.source} effective=${selected.limit} progression=${snapshot.ivyCapacity} debug=$debuggable override=${com.ivory.magicgardenspatial.platform.DeveloperFeatures.ivyCapacityOverride}")
            lastCapacity=selected
        }
        val epoch=application.developerProfiles.services.value.epoch
        if(epoch==capacityEpoch && !resetRetention.retainingExcess) return selected.limit
        capacityEpoch=epoch
        return resetRetention.limit(epoch,selected.limit,renderer?.retainedIds()?.size ?: 0)
    }
    val drawing=IvyDrawing(::strokeEnded)
    private val diagnostics=IvyInputDiagnostics { Log.i(TAG,it) }
    private val mutable=MutableStateFlow(IvyPlantingUiState())
    val state=mutable.asStateFlow()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val stageSession=java.util.UUID.randomUUID().toString()
    private val anchors=IvySpatialAnchors(scope)
    private var persistenceOwner:com.ivory.magicgardenspatial.platform.GardenDataServices?=null
    private var persistenceStarted=false
    private var storeGeneration=-1L
    private var restoreWindow=IvyRestoreWindow()
    private var switchingProfile=false
    private val removedSaved=mutableSetOf<Long>()
    private var restoredWalls=emptyMap<String,IvyWall>()
    private var bindings=emptyList<IvySpatialBinding.Bound>()
    private var bindingKey:Any?=null
    private var unresolved=0
    private var unresolvedIds=emptySet<Long>()
    /** QA P0-3: commit-time frames of this session's strokes; held while strict binding is unresolved. */
    private val sessionFrames=IvySessionFrames()
    private var heldIds=emptySet<Long>()
    private val refusedRebinds=mutableSetOf<Long>()
    /** QA2 P0-A: (stroke, wall, deadline) of an ended stroke whose wall stays frozen until the renderer commits it. */
    private var commitHold:Triple<Long,String,Long>?=null
    private fun holdStrokeWall(now:Long) {
        commitHold?.let { (id,_,deadline) -> if(now>deadline || drawing.paths.none { it.id==id }) commitHold=null }
        planes.holdWall(drawing.active?.planeId ?: commitHold?.second)
    }
    private var parked=0
    // Explicit development fallback only for the measured PICO x86 emulator, never real hardware.
    private val emulatorFallback=debuggable && android.os.Build.HARDWARE=="ranchu" && android.os.Build.MODEL=="swan_oversea_x86_64"
    private fun createRenderer(owner:com.ivory.magicgardenspatial.platform.GardenDataServices):IvyPathRenderer {
        val store=owner.strokes()
        val lease=store.generation
        return IvyPathRenderer(checkNotNull(root),context,::effectiveCapacity,accepted={path,wall ->
            if(commitHold?.first==path.id) commitHold=null // QA2 P0-A: committed on the wall it was drawn on.
            if(store.state.value.snapshot.strokes.none {it.path.id==path.id}) {
                sessionFrames.commit(path,wall)
                val saved=IvySavedStroke(path,path.id,wall,stageSession,
                    if(emulatorFallback && !virtual) IvySpatialBinding.scene(planes.wallGeometry().values) else null)
                val durable=store.accept(saved,lease)
                scope.launch {
                    try {
                        durable.await()
                        if(lease!=store.generation || !store.allowsRestoration(path.id)) return@launch
                        Log.i(TAG,"IVY_PERSISTED profile=${owner.id} accepted=${path.id} ids=${store.state.value.snapshot.strokes.map {it.path.id}} count=${store.state.value.snapshot.strokes.size} nextId=${store.state.value.snapshot.nextId}")
                        // Source is already durable if localization/anchor creation is unavailable.
                        if(persistenceOwner!==owner || application.developerProfiles.services.value!==owner) return@launch
                        if(virtual) return@launch // A panel stroke is restored by its fixed panel ID; no world anchor.
                        val reference=anchors.create(saved)
                        if(reference!=null && lease==store.generation && store.allowsRestoration(path.id) && persistenceOwner===owner && application.developerProfiles.services.value===owner)
                            store.anchor(path.id,reference.first,reference.second).await()
                    } catch(e:CancellationException) {throw e}
                    catch(e:Exception) {Log.e(TAG,"IVY_PERSISTENCE_WRITE_FAILED",e)}
                }
            }
        },retracted=retirement@{id ->
            if(lease!=store.generation) return@retirement
            removedSaved.add(id)
            val durable=store.remove(id,lease) // Explicit reverse-growth retirement is deletion, even if binding is unresolved.
            scope.launch {
                try {durable.await();Log.i(TAG,"IVY_DELETE_DURABLE profile=${owner.id} id=$id remaining=${store.state.value.snapshot.strokes.map {it.path.id}}")}
                catch(e:CancellationException) {throw e}
                catch(e:Exception) {Log.e(TAG,"IVY_DELETE_FAILED profile=${owner.id} id=$id persisted=false",e)}
            }
        },restored={id->store.allowsRestoration(id)},
            admissible={path->!application.developerProfiles.busy && store.allowsAdmission(path.id,lease)},
            leafGate={leafGate()}).also {it.debugGuides=guideOverlay}
    }
    private fun syncSaved(walls:Map<String,IvyWall>) {
        val owner=application.developerProfiles.services.value
        if(owner!==persistenceOwner || storeGeneration!=owner.strokes().generation) {
            switchingProfile=true
            try {exit()} finally {switchingProfile=false}
            renderer?.close();drawing.clearCompleted();anchors.close()
            restoredWalls=emptyMap();bindings=emptyList();bindingKey=null;removedSaved.clear();unresolvedIds=emptySet()
            sessionFrames.clear();heldIds=emptySet();refusedRebinds.clear()
            persistenceOwner=owner;persistenceStarted=false
            storeGeneration=owner.strokes().generation;restoreWindow=IvyRestoreWindow()
            renderer=createRenderer(owner)
        }
        val state=owner.strokes().state.value
        if(!state.ready) return
        if(!persistenceStarted) {
            IvyRestoreTrace.mark("STORE_OBSERVED","count=${state.snapshot.strokes.size} readMs=${state.readNanos/1e6} validationMs=${state.validationNanos/1e6}")
            drawing.reserveIds(state.snapshot.nextId)
            // Plant loading can attach this feature before environmental tracking is ready.
            if(walls.isNotEmpty() && planes.trackingRunning()) {if(!virtual) anchors.start(state.snapshot.strokes);persistenceStarted=true}
        }
        val capacity=effectiveCapacity()
        val retainedIds=renderer?.retainedIds().orEmpty().toSet()
        // A newer unresolved record cannot hide a still-active owner when another stroke saves.
        // Rendering ownership ends through retraction, not through the persistence selection window.
        val selected=restoreWindow.select(state.snapshot,capacity,retainedIds)
            .filter {it.path.id !in removedSaved && owner.strokes().allowsBinding(it.path.id)}
        // A late-resolving restore candidate can fall out of the capacity window while a new
        // drawing is being prepared. Cancel only that unadmitted candidate, never a native owner.
        val owned=renderer?.retainedIds().orEmpty()+renderer?.retractingIds().orEmpty()
        val selectedIds=selected.map {it.path.id}.toSet()
        drawing.retireCompleted(state.snapshot.strokes.map {it.path.id}.filter {it !in selectedIds && it !in owned}.toSet())
        val key=listOf(state.snapshot,selected,walls,anchors.revision,capacity,sessionFrames.revision,owned.toSet())
        if(key!=bindingKey) {
            val bindingBegin=System.nanoTime()
            bindingKey=key
            val scene=if(emulatorFallback && !virtual) IvySpatialBinding.scene(walls.values) else null
            bindings=selected.mapNotNull {if(virtual) ImmersiveGardenLayout.bind(it,walls) else IvySpatialBinding.bind(it,walls,stageSession,scene,anchors.pose(it.anchorId))}
            val retiring=renderer?.retractingIds().orEmpty().toSet()
            val frames=renderer?.wallIds().orEmpty() // MVP B5: a stroke of this session may be on a frozen frame too.
            val reverseFrames=renderer?.stemSources().orEmpty().filter {it.path.id in retiring}.mapNotNull {source ->
                restoredWalls[frames[source.path.id] ?: source.path.planeId]?.takeIf {IvySpatialBinding.supported(source.path,it,walls)}
            }.associateBy {it.id}
            // Durable retirement is immediate, native ownership ends after reverse cleanup.
            // QA P0-3: a stroke drawn in this session keeps its last good frame while its strict binding is
            // unresolved (live plane refinement, anchor relocation); the binding is retried on every change.
            sessionFrames.retain(owned.toSet());sessionFrames.bound(bindings)
            val held=sessionFrames.held(bindings.map {it.path.id}.toSet())
            if(held.keys!=heldIds) {
                Log.w(TAG,"IVY_BIND_HELD held=${held.keys} released=${heldIds-held.keys} bound=${bindings.map {it.path.id}} reason=strict_binding_unresolved keptFrame=last_good retry=on_next_wall_or_anchor_update")
                heldIds=held.keys.toSet()
            }
            restoredWalls=reverseFrames+held.values.associateBy {it.id}+bindings.associate {it.wall.id to it.wall}
            unresolvedIds=selected.map {it.path.id}.toSet()-bindings.map {it.path.id}.toSet()
            unresolved=selected.size-bindings.size;parked=state.snapshot.strokes.size-selected.size
            IvyRestoreTrace.mark("BINDING","resolved=${bindings.size} selected=${selected.size} walls=${walls.size} durationMs=${(System.nanoTime()-bindingBegin)/1e6}")
            Log.i(TAG,"IVY_RESTORE_STATUS profile=${owner.id} saved=${state.snapshot.strokes.size} savedIds=${state.snapshot.strokes.map {it.path.id}} selected=${selected.map {it.path.id}} bound=${bindings.map {it.path.id}} unresolved=$unresolved unresolvedIds=$unresolvedIds parked=$parked capacity=$capacity fifo=${renderer?.retainedIds()} emulatorFallback=$emulatorFallback references=${bindings.groupingBy {it.reference}.eachCount()} error=${state.error}")
            selected.filter {it.path.id in unresolvedIds}.forEach {saved ->
                Log.i(TAG,"IVY_RESTORE_UNRESOLVED id=${saved.path.id} order=${saved.order} anchor=${saved.anchorId} anchorLoaded=${anchors.pose(saved.anchorId)!=null} sceneMatch=${scene!=null && scene==saved.emulatorScene} reason=localization_or_unique_finite_support_unavailable sourcePreserved=true fits=${if(virtual) "" else IvySpatialBinding.explain(saved,walls,anchors.pose(saved.anchorId)).take(2).joinToString(";") {f ->"${f.wall.take(8)}:tilt=${"%.1f".format(f.tiltDeg)},off=${"%.3f".format(f.offPlaneM)},over=${f.pointsOver}/${f.points},covered=${f.covered}"}}")
            }
        }
        // MVP B5: once its source is saved and strictly bound, a stroke drawn in this session is shown on the
        // same frozen commit-time frame (later the world anchor) as a restored stroke, not on the live plane.
        // QA P0-3: the frame is the commit snapshot from the first tick, then the newest strict result.
        sessionFrames.all().forEach {(id,frame) ->
            if(renderer?.rebind(id,frame)==false && renderer?.retainedIds()?.contains(id)==true && refusedRebinds.add(id))
                Log.w(TAG,"IVY_REBIND_REFUSED path=$id frame=${frame.id} kept=live_binding")
        }
        // Performance B2: tracking now starts with the Full session; restored strokes are still admitted
        // only after Full plant loading has settled, preserving the previous plants-first order.
        if(state.error==null && admitRestore()) bindings.forEach {bound ->
            if(owner.strokes().allowsRestoration(bound.path.id) && bound.path.id !in removedSaved && renderer?.retractingIds()?.contains(bound.path.id)!=true) drawing.restoreCompleted(bound.path)
        }
    }
    /** Performance B2: Full sets this; restore admission waits for plant loading. Binding is unaffected. */
    internal var admitRestore:()->Boolean={true}
    /** Performance B2: Full sets this; leaf clone/native initialization waits for it. Default: immediate. */
    internal var leafGate:()->Boolean={true}
    /** Read-only: at least one saved stroke currently passes strict binding. */
    internal fun restoreBound()=bindings.isNotEmpty()
    /**
     * Read-only (Performance B2): saved Ivy may still need Main-thread native slots — the store is
     * loading, walls/anchors are not yet available, or a bound restored stroke is not fully submitted.
     * Unresolved strokes never count. Only gates optional plane meshes; never binding or admission.
     */
    internal fun restorePending():Boolean {
        val owner=persistenceOwner ?: return true
        val state=owner.strokes().state.value
        if(state.error!=null) return false
        if(!state.ready) return true
        if(state.snapshot.strokes.isEmpty()) return false
        if(!persistenceStarted || anchors.loading || !admitRestore()) return true
        val r=renderer ?: return false
        return bindings.any {it.path.id !in removedSaved && owner.strokes().allowsRestoration(it.path.id) && !r.restoreSettled(it.path.id)}
    }
    internal fun savedStatus()=persistenceOwner?.strokes()?.state?.value
    /** Called on Main after durable clear/profile publication, before developer success is reported. */
    internal fun developerDataChanged() {
        syncSaved(planes.wallGeometry())
        publish("Ivy state synchronized")
        Log.i(TAG,"IVY_DEVELOPER_SYNC profile=${persistenceOwner?.id} saved=${savedStatus()?.snapshot?.strokes?.map {it.path.id}} active=${retainedStrokeIds()}")
    }
    internal fun restoredCount()=bindings.size
    internal fun retainedStrokeIds()=renderer?.retainedIds().orEmpty()
    internal fun strokePhases()=renderer?.phases().orEmpty()
    internal fun strokeRings()=renderer?.ringCounts().orEmpty()
    internal fun strokeScales(id:Long)=renderer?.instanceScales(id).orEmpty()
    internal fun visibleStrokeIds()=renderer?.visibleIds().orEmpty()
    private var root:Entity?=null
    private var renderer:IvyPathRenderer?=null
    private var guideOverlay=false
    private var provider:ControllerTrackingProvider?=null
    @Volatile private var token=0
    private data class PoseSnapshot(val data:ControllerTrackingData,val time:Long,val generation:Int)
    @Volatile private var poseFrame:PoseSnapshot?=null
    private var poseListener:DataProvider.DataListener<ControllerTrackingData>?=null
    private var actionListener:ControllerTrackingProvider.ControllerActionListener?=null
    private data class ActionSnapshot(val left:Boolean,val right:Boolean,val leftValue:Float,val rightValue:Float,val time:Long,val generation:Int)
    @Volatile private var actionFrame:ActionSnapshot?=null
    private val actionEdgeLock=Any()
    private val actionEdges=ArrayDeque<ActionSnapshot>()
    private var droppedActionEdges=0
    private var lastActionLog=0L
    private val inputTrace=ArrayDeque<String>()
    private var lastMissKind:String?=null
    private var lastGeometryProbe=0L
    private var acceptedTime=0L
    internal var lockedWallEnabled=true // Adopted after identical real-SDK trace replay.
    internal var captureLockedTrace=false
    private var wallLock:IvyLockedWall?=null
    private var lockedSide:String?=null
    private var lockStatus:String?=null
    private var viewer:HMDTrackingProvider?=null
    private var viewerListener:DataProvider.DataListener<HMDTrackingData>?=null
    private data class ViewerSnapshot(val point:SurfacePoint,val time:Long,val generation:Int)
    @Volatile private var viewerFrame:ViewerSnapshot?=null
    private val pointer=IvyPointerGate()
    private var nativeRay:SurfaceRay?=null
    private var nativeTime=0L
    private var lastLog=0L
    var erasing=false; private set
    // Polish: read-only inputs for the player hint. They never feed drawing, binding or storage.
    private var hintSince=0L
    private var controllerSupported:Boolean?=null
    val editing get()=drawing.planting || erasing
    private val erasePress=IvyErasePress()
    private var eraseRay:SurfaceRay?=null
    private var eraseTime=0L
    override fun attach(root:Entity) {
        IvyRestoreTrace.mark("STAGE_ATTACH"); hintPreview=null
        this.root=root; current=this
        scope.launch {
            while(isActive) {
                try { tick() } catch(e:Exception) {
                    Log.e(TAG,"IVY_INPUT_FAILED",e); drawing.interrupt("input_error",SystemClock.uptimeMillis()); publish("Controller input unavailable")
                }
                delay(IvyStabilization.RENDER_TICK_MS)
            }
        }
    }
    fun enter(eraseOnly:Boolean=false) {
        if(application.developerProfiles.busy || application.developerPanel.state.value.busy) return
        if(!eraseOnly && !IvyCapacityPolicy.canPlant(progression.state.value)) {
            publish("Ivy locked: claim its seed before planting");return
        }
        val storage=persistenceOwner?.strokes()?.state?.value
        if(storage?.ready!=true || storage.error!=null) {publish(storage?.error ?: "Loading saved Ivy");return}
        effectiveCapacity()
        if(resetRetention.retainingExcess) {publish("Existing Ivy preserved after reset: erase excess strokes before planting at the new capacity.");return}

        if(drawing.planting) return
        if(erasing) exit()
        drawing.enter(); pointer.enter(SystemClock.uptimeMillis()); planes.drawingMode(true)
        hintSince=SystemClock.uptimeMillis(); controllerSupported=null
        renderer?.prepareCursor() // Performance B2: lazily created cursor, before any input is sampled.
        inputTrace.clear(); lastMissKind=null; acceptedTime=0L
        val generation=++token
        try {
            val hmd=HMDTrackingProvider(); viewer=hmd
            viewerListener=DataProvider.DataListener { data ->
                val p=data.hmdPose.position
                if(token==generation) viewerFrame=ViewerSnapshot(SurfacePoint(p.x,p.y,p.z),SystemClock.uptimeMillis(),generation)
            }
            hmd.addListener(checkNotNull(viewerListener)); hmd.start()
            Log.i(TAG,"IVY_VIEWER_START support=${hmd.supportState} readOnly=true")
        } catch(e:Exception) { Log.w(TAG,"IVY_VIEWER_UNAVAILABLE usingRawWallNormal=true",e) }
        try {
            val input=ControllerTrackingProvider(); provider=input
            poseListener=DataProvider.DataListener { data ->
                if(token==generation) poseFrame=PoseSnapshot(data,SystemClock.uptimeMillis(),generation)
            }
            input.addListener(checkNotNull(poseListener))
            actionListener=ControllerTrackingProvider.ControllerActionListener { data ->
                // Headset QA P0-2: A (right) or X (left) leaves Plant/Erase mode without pointing at the toolbar.
                // Y/B are mapped to system Back in a Stage. Read-only observer; the stroke input is untouched.
                val shortcut=data.right.aButtonPressed || data.left.xButtonPressed
                if(token==generation && shortcut && !shortcutDown) exitShortcut=true
                shortcutDown=shortcut
                val now=SystemClock.uptimeMillis(); val old=actionFrame
                if(token==generation && (old==null || now-old.time>=IvyStabilization.ACTION_DIAGNOSTIC_INTERVAL_MS ||
                        old.left!=data.left.triggerPressed || old.right!=data.right.triggerPressed)) {
                    actionFrame=ActionSnapshot(data.left.triggerPressed,data.right.triggerPressed,data.left.triggerValue,data.right.triggerValue,now,generation)
                    val fresh=checkNotNull(actionFrame)
                    if(old==null || old.left!=fresh.left || old.right!=fresh.right ||
                        kotlin.math.abs(old.leftValue-fresh.leftValue)>=0.25f || kotlin.math.abs(old.rightValue-fresh.rightValue)>=0.25f) {
                        synchronized(actionEdgeLock) {
                            if(actionEdges.size>=IvyInputDiagnostics.ACTION_EDGE_CAPACITY) { actionEdges.removeFirst(); droppedActionEdges++ }
                            actionEdges.addLast(fresh)
                        }
                    }
                }
            }
            input.addControllerActionListener(checkNotNull(actionListener))
            input.start()
            Log.i(TAG,"IVY_ENTER support=${input.supportState} strokeSource=RayBasedPinch actionObserver=diagnosticOnly consumeNativeEvents=false")
            controllerSupported=input.supportState.toString()=="SUPPORTED"
        } catch(e:Exception) { controllerSupported=false; Log.e(TAG,"IVY_CONTROLLER_START_FAILED nativeRayEventsRemainAvailable=true",e) }
        publish("Aim at a wall; hold trigger to draw")
    }
    @Volatile private var exitShortcut=false
    @Volatile private var shortcutDown=false
    fun exit() {
        val wasPlanting=drawing.planting
        drainActionEdges()
        drawing.exit(SystemClock.uptimeMillis()); token++; pointer.exit(); nativeRay=null; nativeTime=0L
        erasing=false;erasePress.exit();eraseRay=null;eraseTime=0L;renderer?.eraseHit=null
        val input=provider; provider=null
        input?.let {
            actionListener?.let { listener -> runCatching { it.removeControllerActionListener(listener) } }
            poseListener?.let { listener -> runCatching { it.removeListener(listener) } }
            runCatching { it.stop() }.onFailure { Log.w(TAG,"IVY_CONTROLLER_STOP_FAILED",it) }
        }
        poseListener=null; poseFrame=null; actionListener=null; actionFrame=null
        synchronized(actionEdgeLock) { actionEdges.clear(); droppedActionEdges=0 }
        viewer?.let { hmd ->
            viewerListener?.let { listener -> runCatching { hmd.removeListener(listener) } }
            runCatching { hmd.stop() }
        }
        viewer=null; viewerListener=null; viewerFrame=null
        commitHold=null
        planes.drawingMode(false)
        if(!switchingProfile) renderer?.render(drawing,planes.wallGeometry()+restoredWalls,planes.trackingRunning())
        publish("Completed Ivy is saved")
        if(wasPlanting) Log.i(TAG,"IVY_EXIT paths=${drawing.paths.size} pointerOwnerReleased=true")
    }
    private fun ray(pose:ControllerPose)=SurfaceRay(
        SurfacePoint(pose.position.x,pose.position.y,pose.position.z),
        pose.rotation.rotateVector(Vector3.BACK).let { SurfacePoint(it.x,it.y,it.z) })
    fun enterErase() {
        if(application.developerProfiles.busy || application.developerPanel.state.value.busy) return
        if(persistenceOwner?.strokes()?.state?.value?.let {it.ready && it.error==null}!=true) {publish("Saved Ivy requires recovery");return}
        if(erasing) return
        // Reuse the same scoped pose observers/wall hit targets, then disarm the drawing writer.
        if(drawing.planting) exit()
        enter(eraseOnly=true);drawing.exit(SystemClock.uptimeMillis());pointer.exit()
        erasing=true;erasePress.enter(SystemClock.uptimeMillis());renderer?.eraseHit=null
        publish("Aim at an ivy stem; press trigger to erase")
    }
    fun eraseEvent(id:Long,wallId:String?,point:SurfacePoint?,pressed:Boolean,down:Boolean,time:Long,up:Boolean=!pressed):Boolean {
        if(application.developerProfiles.busy) return false
        if(!erasing) return false
        val now=SystemClock.uptimeMillis()
        val fire=erasePress.press(id,pressed,down,up,time,now)
        if(time>now || now-time !in 0..IvyStabilization.MAX_NATIVE_EVENT_AGE_MS) return false
        val wall=planes.wallGeometry()[wallId]
        eraseRay=if(wall?.valid==true && point?.finite()==true) {
            val p=wall.pose.toLocal(point)
            SurfaceRay(wall.pose.toStage(p+wall.normal*0.03f),wall.pose.directionToStage(wall.normal*(-1f)))
        } else null
        eraseTime=now
        val hit=if(planes.trackingRunning()) eraseRay?.let { renderer?.pickErase(it,planes.wallGeometry()+restoredWalls) } else null
        renderer?.eraseHit=hit
        if(fire && hit!=null) {
            val accepted=renderer?.retract(hit.id,now)==true
            renderer?.eraseHit=null
            publish(if(accepted) "Retracting ivy" else "Finishing removals; release and try again")
            return accepted
        }
        return false
    }
    /** Sole stroke writer, using the proven native RayBasedPinch stream. Never changes device transforms.
     * Return value means handled by this state machine; the Compose observer still returns false.
     */
    fun nativeEvent(id:Long,wallId:String?,point:SurfacePoint?,pressed:Boolean,down:Boolean,time:Long,up:Boolean=!pressed,
                    targetMissing:Boolean=wallId==null,recordedControllerRays:Map<String,SurfaceRay>?=null):Boolean {
        if(application.developerProfiles.busy) return false
        if(!drawing.planting) return false
        val now=SystemClock.uptimeMillis()
        drainActionEdges()
        val ownerBefore=pointer.owner
        val strokeBefore=drawing.active?.id
        var observedHit:Boolean?=null
        var geometryDetail=""
        fun record(outcome:String,resolved:String?=wallId) {
            val line="pointer=$id owner=${pointer.owner} pressed=$pressed down=$down up=$up eventMs=$time receiveMs=$now ageMs=${now-time} dtMs=${if(acceptedTime==0L) 0 else time-acceptedTime} target=$wallId targetMissing=$targetMissing resolved=$resolved point=$point outcome=$outcome"
            inputTrace.addLast(line)
            if(inputTrace.size>IvyStabilization.INPUT_TRACE_CAPACITY) inputTrace.removeFirst()
            diagnostics.native(id,pressed,down,up,time,now,ownerBefore,pointer.owner,observedHit,
                if(outcome in setOf("stalePacket","unpressedSnapshot")) false else observedHit,
                planes.trackingRunning(),outcome,geometryDetail)
            if(outcome in setOf("stalePacket","missingPosition","missingTarget","triangleMiss","unpressedSnapshot") && lastMissKind!=outcome) {
                Log.i(TAG,"IVY_HIT_MISS $line"); lastMissKind=outcome
            }
        }
        if(!pointer.isFresh(id,time,allowSameTimeRelease=up)) { record("ignoredForeignOrStale"); return false }
        if(pressed && !up && now-time>IvyStabilization.MAX_NATIVE_EVENT_AGE_MS) {
            record("stalePacket")
            drawing.frame(planes.wallGeometry(),null,true,now,planes.trackingRunning())
            return false
        }
        val walls=planes.wallGeometry()
        val controllerRays=recordedControllerRays ?: freshControllerRays(now)
        if(point!=null && !point.finite() && !up) { record("coordinateInvalid"); drawing.interrupt("coordinate_invalid",time); return false }
        // A native target can temporarily disappear while its exact hit position remains valid.
        // Recover only that point on the owned wall; never project to an infinite plane or another UUID.
        val canUseLock=pressed && !down && !up && pointer.owner==id && wallLock?.id==drawing.active?.planeId && lockedSide!=null &&
            (wallId==wallLock?.id || (wallId==null && targetMissing))
        val resolvedId=if(lockedWallEnabled && canUseLock) wallLock?.id else wallId ?: drawing.active?.planeId?.takeIf { currentId ->
            targetMissing && pointer.owner==id && point!=null && walls[currentId]?.let { it.valid && it.contains(it.pose.toLocal(point)) }==true
        }
        val wall=walls[resolvedId]
        var inputRay=if(wall!=null && point!=null) {
            val local=wall.pose.toLocal(point)
            SurfaceRay(wall.pose.toStage(local+wall.normal*0.03f),wall.pose.directionToStage(wall.normal*(-1f)))
        } else null
        val legacyHit=wall!=null && inputRay!=null && wall.hit(inputRay)!=null
        val controllerRay=lockedSide?.let(controllerRays::get)
        val lockedHit=if(canUseLock && wall!=null && controllerRay!=null) wallLock?.sample(wall,controllerRay) else null
        if(captureLockedTrace && wall!=null && canUseLock) {
            fun vector(p:SurfacePoint)=listOf(p.x,p.y,p.z)
            val pose=wall.pose
            Log.i(TAG,"IVY_LOCK_REPLAY "+JSONObject(mapOf("time" to time,"stroke" to drawing.active?.id,"wall" to wall.id,
                "tracking" to planes.trackingRunning(),"pressed" to pressed,"down" to down,"up" to up,
                "nativePoint" to point?.let(::vector),"rayOrigin" to controllerRay?.origin?.let(::vector),
                "rayDirection" to controllerRay?.direction?.let(::vector),"side" to lockedSide,"testRays" to (recordedControllerRays!=null),
                "vertices" to wall.local.vertices.map(::vector),"indices" to wall.local.indices,"position" to vector(pose.position),
                "rotation" to listOf(pose.rotation.x,pose.rotation.y,pose.rotation.z,pose.rotation.w),
                "legacyHit" to legacyHit,"lockedHit" to (lockedHit?.point!=null),"lockedReason" to (lockedHit?.reason ?: "controller_stale"),
                "lockedPoint" to lockedHit?.point?.let(::vector))).toString())
        }
        if(lockedWallEnabled && canUseLock) {
            val status="$lockedSide:${lockedHit?.reason ?: "controller_stale"}:legacy=$legacyHit"
            if(status!=lockStatus) {
                Log.i(TAG,"IVY_LOCK_STATE stroke=${drawing.active?.id} wall=${wallLock?.id} status=$status")
                lockStatus=status
            }
            if(lockedHit?.reason=="pose_jump") { record("lockedPoseJump"); drawing.interrupt("plane_pose_jump",time); return true }
            inputRay=lockedHit?.point?.let { p ->
                checkNotNull(wall).let { SurfaceRay(it.pose.toStage(p+it.normal*0.03f),it.pose.directionToStage(it.normal*(-1f))) }
            }
        }
        observedHit=wall!=null && inputRay!=null && wall.hit(inputRay)!=null
        val validStart=observedHit==true && planes.trackingRunning()
        if(!validStart && wall?.valid==true && point?.finite()==true &&
            (lastMissKind==null || now-lastGeometryProbe>=500L)) {
            lastGeometryProbe=now
            val local=wall.pose.toLocal(point)
            val signedDistance=(local-wall.local.vertices.first()).dot(wall.normal)
            val poses=poseFrame?.takeIf { it.generation==token && now-it.time<IvyStabilization.HOVER_FRESH_MS }?.data
            val rightHit=poses?.right?.let { wall.hit(ray(it))!=null }
            val leftHit=poses?.left?.let { wall.hit(ray(it))!=null }
            geometryDetail="wall=$resolvedId valid=${wall.valid} nativeLocal=$local signedPlaneDistance=$signedDistance rightPoseHit=$rightHit leftPoseHit=$leftHit nativeRayOrigin=$inputRay"
        }
        val decision=pointer.accept(id,pressed,down,time,validStart,up)
        val outcome=when {
            decision==IvyPointerDecision.Release -> "Release"
            decision==IvyPointerDecision.Miss -> "unpressedSnapshot"
            !planes.trackingRunning() -> "trackingUnavailable"
            point==null -> "missingPosition"
            wall==null -> "missingTarget"
            !validStart -> "triangleMiss"
            resolvedId!=wallId -> "finiteOwnedTargetRecovery"
            else -> decision.toString()
        }
        record(outcome,resolvedId)
        if(decision==IvyPointerDecision.Ignore) return false
        acceptedTime=time
        if(validStart && decision!=IvyPointerDecision.Miss) lastMissKind=null
        nativeTime=time; nativeRay=inputRay
        if(decision==IvyPointerDecision.Restart) drawing.interrupt("fresh_down_after_missing_up",time)
        if(decision==IvyPointerDecision.Begin || decision==IvyPointerDecision.Restart) {
            drawing.freshPress()
            val roundTrip=point?.let { p -> wall?.let { (it.pose.toStage(it.pose.toLocal(p))-p).length() } }
            Log.i(TAG,"IVY_NATIVE_BEGIN pointer=$id plane=$wallId time=$time coordinateRoundTripError=$roundTrip")
        }
        val held=decision!=IvyPointerDecision.Hover && decision!=IvyPointerDecision.Release
        val viewerPoint=viewerFrame?.takeIf { it.generation==token && SystemClock.uptimeMillis()-it.time<IvyStabilization.HOVER_FRESH_MS }?.point
        drawing.frame(walls,if(decision==IvyPointerDecision.Miss) null else inputRay,held,time,planes.trackingRunning(),resolvedId,viewerPoint)
        holdStrokeWall(now) // QA2 P0-A: the wall of a stroke in progress keeps its estimate and its collider.
        drawing.active?.takeIf { it.id!=strokeBefore }?.let { path ->
            val acquired=walls[path.planeId]
            val nativeHit=acquired?.let { w -> inputRay?.let(w::hit)?.point }
            val matches=if(acquired!=null && nativeHit!=null) controllerRays.mapNotNull { (side,r) ->
                acquired.hit(r)?.let { side to (it.point-nativeHit).length() }
            }.sortedBy { it.second } else emptyList()
            val best=matches.firstOrNull()?.takeIf { it.second<=IvyWallLockTuning.ACQUISITION_MATCH_METERS &&
                (matches.size==1 || matches[1].second-it.second>IvyWallLockTuning.HAND_AMBIGUITY_METERS) }
            wallLock=acquired?.let { IvyLockedWall(it.id,it.pose) }
            lockedSide=best?.first?.takeIf { side -> acquired!=null && controllerRays[side]?.let { wallLock?.sample(acquired,it)?.point!=null }==true }
            Log.i(TAG,"IVY_LOCK_BIND stroke=${path.id} wall=${path.planeId} side=$lockedSide match=${best?.second} enabled=$lockedWallEnabled")
            diagnostics.begin(path.id,path.rawSamples.first().timeMs,now,id)
            diagnostics.availability(validStart,planes.trackingRunning(),now,geometryDetail)
        }
        return decision!=IvyPointerDecision.Hover
    }
    private fun tick() {
        if(application.developerProfiles.busy) return
        holdStrokeWall(SystemClock.uptimeMillis())
        val walls=planes.wallGeometry()
        syncSaved(walls)
        if(persistenceOwner?.strokes()?.state?.value?.error!=null && editing) exit()
        if(exitShortcut) {
            exitShortcut=false
            if(editing) { Log.i(TAG,"IVY_EXIT_SHORTCUT button=A_or_X planting=${drawing.planting} erasing=$erasing");exit() }
        }
        if(!editing && drawing.paths.isEmpty() && renderer?.retractingIds().isNullOrEmpty()) {publish("Saved Ivy");return}
        val now=SystemClock.uptimeMillis()
        if(drawing.planting) {
            drainActionEdges()
            diagnostics.availability(null,planes.trackingRunning(),now)
            val poses=poseFrame?.takeIf { it.generation==token && now-it.time<IvyStabilization.HOVER_FRESH_MS }?.data
            var inputRay:SurfaceRay?=null
            if(pointer.owner!=null) {
                // Held native positions are sampled exactly once. Polling/poses cannot move a stroke.
                drawing.advance(walls,now,planes.trackingRunning())
                if(now-nativeTime>IvyStabilization.HOVER_FRESH_MS) drawing.hideCursor()
            } else {
                val nativeFresh=now-nativeTime<IvyStabilization.HOVER_FRESH_MS
                val pose=poses?.right ?: poses?.left
                inputRay=if(nativeFresh) nativeRay else pose?.let(::ray)
                if(!nativeFresh && inputRay!=null && nativeWallHit(inputRay)==null) inputRay=null
                drawing.frame(walls,inputRay,false,now,planes.trackingRunning())
            }
            val actions=actionFrame?.takeIf { it.generation==token && now-it.time<IvyStabilization.HOVER_FRESH_MS }
            if(now-lastActionLog>1000) {
                Log.i(TAG,"IVY_TRIGGER_DIAGNOSTIC nativeOwner=${pointer.owner} left=${actions?.left} right=${actions?.right} leftValue=${actions?.leftValue} rightValue=${actions?.rightValue} available=${actions!=null} authoritative=false")
                lastActionLog=now
            }
            publish(when {
                !planes.trackingRunning() -> "Waiting for wall tracking"
                drawing.cursor==null && pointer.owner==null -> "Aim at a wall with a controller"
                else -> "Hold trigger to draw"
            })
            if(now-lastLog>5000) {
                Log.i(TAG,"IVY_INPUT posesFresh=${poses!=null} pointerOwner=${pointer.owner} walls=${walls.size} cursor=${drawing.cursor!=null} paths=${drawing.paths.size} consumeNativeEvents=false")
                lastLog=now
            }
        }
        if(erasing) {
            val nativeFresh=now-eraseTime in 0..IvyStabilization.HOVER_FRESH_MS
            val ray=if(nativeFresh) eraseRay else freshControllerRays(now)["right"] ?: freshControllerRays(now)["left"]
            // Controller hover is read-only; only a native DOWN can remove a stroke.
            val usable=ray?.takeIf { nativeFresh || nativeWallHit(it)!=null }
            renderer?.eraseHit=if(planes.trackingRunning()) usable?.let { renderer?.pickErase(it,walls+restoredWalls) } else null
            publish(if(!planes.trackingRunning()) "Waiting for wall tracking" else if(renderer?.eraseHit!=null)
                "Press trigger to erase this stroke" else "Aim at an ivy stem")
        }
        renderer?.render(drawing,walls+restoredWalls,planes.trackingRunning(),now,
            viewerFrame?.takeIf { now-it.time in 0..IvyFoliageQuality.RECHECK_MS }?.point)
        if(!editing) publish("Saved Ivy")
    }
    private var lastHint:com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint?=null
    private fun publish(status:String) {
        // A pending validation/drawing preview is not an accepted gameplay object.
        val storage=persistenceOwner?.strokes()?.state?.value
        val message=storage?.error ?: if(unresolved>0 || parked>0) "$unresolved unresolved, $parked parked; $status" else status
        val hint=hintPreview ?: if(storage?.error!=null) null else com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint.resolve(
            com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint.Input(drawing.planting,erasing,planes.trackingRunning(),planes.trackingStatus(),
                planes.wallCount(),controllerSupported,SystemClock.uptimeMillis()-hintSince))
        if(hint!=lastHint) { lastHint=hint; Log.i(TAG,"IVY_PLAYER_HINT hint=${hint?.name} tracking=${planes.trackingRunning()} status=${planes.trackingStatus()} walls=${planes.wallCount()} controller=$controllerSupported") }
        mutable.value=IvyPlantingUiState(drawing.planting,renderer?.retainedIds()?.size ?: 0,message,erasing,hint?.text,
            if(storage?.error!=null) com.ivory.magicgardenspatial.domain.text.Str.IVY_UNAVAILABLE.text() else status.takeIf { drawing.planting || erasing }?.let(com.ivory.magicgardenspatial.domain.ivy.IvyGuidance::line))
    }
    private fun strokeEnded(end:IvyStrokeEnd) {
        // QA2 P0-A: keep the wall frozen until the finished stroke is committed (bounded), so it is saved on
        // the estimate it was drawn on. A stroke that was not kept releases the wall on the next tick.
        commitHold=Triple(end.id,end.planeId,SystemClock.uptimeMillis()+COMMIT_HOLD_MS)
        renderer?.strokeEnded(end) // Completion policy only; native sampling and termination remain unchanged.
        if(end.category in setOf(IvyEndCategory.InputError,IvyEndCategory.ModeExit,IvyEndCategory.InputLifecycle,IvyEndCategory.GeometryInvalid))
            persistenceOwner?.takeIf {application.developerProfiles.services.value===it}?.strokes()?.remove(end.id)
        drainActionEdges()
        val now=SystemClock.uptimeMillis()
        val action=actionFrame?.takeIf { it.generation==token && now-it.time<IvyStabilization.HOVER_FRESH_MS }
        diagnostics.end(end.id,end.timeMs,now,end.reason,pointer.owner,
            "tracking=${planes.trackingRunning()} freshLeft=${action?.left} freshRight=${action?.right} hardwareAgeMs=${actionFrame?.let { now-it.time }} target=${end.targetPlaneId} missKind=$lastMissKind")
        Log.i(TAG,"IVY_STROKE_END reason=${end.reason} category=${end.category} id=${end.id} plane=${end.planeId} target=${end.targetPlaneId} timeMs=${end.timeMs} dtMs=${end.sampleIntervalMs} distance=${end.distance} allowed=${end.allowedDistance} missMs=${end.missDurationMs} maxDtMs=${end.maxSampleIntervalMs} maxDistance=${end.maxSampleDistance} maxSpeed=${end.maxSampleSpeed} nativeOwner=${pointer.owner} lastMiss=$lastMissKind hardwareLeft=${action?.left} hardwareRight=${action?.right} raw=${end.rawCount} rendered=${end.pointCount} recoveries=${drawing.interpolationRecoveries}")
        inputTrace.toList().takeLast(8).forEach { Log.i(TAG,"IVY_END_INPUT $it") }
        wallLock=null; lockedSide=null; lockStatus=null
    }
    private fun freshControllerRays(now:Long):Map<String,SurfaceRay> {
        val data=poseFrame?.takeIf { it.generation==token && now-it.time in 0..IvyWallLockTuning.POSE_FRESH_MS }?.data ?: return emptyMap()
        return listOfNotNull(data.left?.let { "left" to ray(it) },data.right?.let { "right" to ray(it) }).toMap()
    }
    private fun drainActionEdges() {
        val dropped=synchronized(actionEdgeLock) { droppedActionEdges.also { droppedActionEdges=0 } }
        if(dropped>0) diagnostics.lifecycle(SystemClock.uptimeMillis(),"hardwareEdgeOverflow=$dropped")
        val pending=synchronized(actionEdgeLock) {
            if(actionEdges.isEmpty()) null else actionEdges.toList().also { actionEdges.clear() }
        }
        pending?.filter { it.generation==token }?.forEach {
            diagnostics.hardware(it.time,it.left,it.right,it.leftValue,it.rightValue)
        }
    }
    fun diagnosticLifecycle(event:String) { diagnostics.lifecycle(SystemClock.uptimeMillis(),event) }
    fun diagnosticCompose(type:String,edges:String) { diagnostics.compose(SystemClock.uptimeMillis(),type,edges) }
    fun diagnosticAndroid(action:String,eventMs:Long,receiveMs:Long,source:Int,buttons:Int,device:Int,flags:Int) {
        diagnostics.platform(action,eventMs,receiveMs,source,buttons,device,flags)
    }
    fun scenePointToStage(point:SurfacePoint):SurfacePoint? = root?.convertPositionTo(Vector3(point.x,point.y,point.z),null)
        ?.let { SurfacePoint(it.x,it.y,it.z) }
    internal fun nativeWallHit(ray:SurfaceRay):String? {
        val r=root ?: return null
        val o=ray.origin; val d=ray.direction
        val origin=r.convertPositionFrom(Vector3(o.x,o.y,o.z),null)
        val end=r.convertPositionFrom(Vector3(o.x+d.x,o.y+d.y,o.z+d.z),null)
        val nearest=r.scene?.rayCast(origin,end-origin,8f,CollisionCastHitMode.NEAREST,CollisionGroup(),r)?.results?.firstOrNull()
        return planes.wallId(nearest?.entity)
    }
    /** Tests only: [nativeWallHit] for a ray given in the garden's own (Stage) coordinates, as the planes are. */
    internal fun stageWallHit(ray:SurfaceRay):String? {
        val r=root ?: return null
        val o=ray.origin; val d=ray.direction
        val nearest=r.scene?.rayCast(Vector3(o.x,o.y,o.z),Vector3(d.x,d.y,d.z),8f,CollisionCastHitMode.NEAREST,CollisionGroup(),r)?.results?.firstOrNull()
        return planes.wallId(nearest?.entity)
    }
    internal fun renderedLines()=renderer?.lineCount() ?: 0
    internal fun leafStats()=renderer?.leafStats() ?: Triple(false,0,0)
    internal fun completeStems()=renderer?.stemCompleteCount() ?: 0
    internal fun stemSources()=renderer?.stemSources().orEmpty()
    internal fun stemMeshStats()=renderer?.meshStats() ?: (0 to 0)
    fun setGuideOverlay(enabled:Boolean) { guideOverlay=enabled; renderer?.debugGuides=enabled }
    internal fun trackedWalls()=planes.wallGeometry()
    /** Test/diagnostic only. */
    /** Tests only: the real-room plane session (the Immersive Garden has none). */
    internal fun planeSession()=planes as RoomPlaneSession
    internal fun wallInventory()=planes.drawingInventory()
    internal fun nativeWallHits(ray:SurfaceRay,distance:Float=0.08f):List<String> {
        val r=root ?: return emptyList()
        val o=ray.origin; val d=ray.direction
        val origin=r.convertPositionFrom(Vector3(o.x,o.y,o.z),null)
        val end=r.convertPositionFrom(Vector3(o.x+d.x,o.y+d.y,o.z+d.z),null)
        return r.scene?.rayCast(origin,end-origin,distance,CollisionCastHitMode.ALL,CollisionGroup(),r)?.results.orEmpty()
            .mapNotNull { planes.wallId(it.entity) }
    }
    override fun close() { diagnosticLifecycle("sessionClose"); exit(); anchors.close(); scope.cancel(); renderer?.close(); renderer=null; root=null; if(current===this) current=null }
    companion object {
        const val TAG="MagicGardenIvy"
        internal const val COMMIT_HOLD_MS=3_000L
        internal var current:RoomIvySession?=null; private set
        /** DEV / test only: shows a hint text in the toolbar. Display only; no Ivy state is read or changed. */
        @Volatile internal var hintPreview:com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint?=null
        internal fun cycleHintPreview() { val all=com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint.values(); hintPreview=when(val now=hintPreview) { null -> all.first(); all.last() -> null; else -> all[now.ordinal+1] } }
    }
}
