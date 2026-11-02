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

data class IvyPlantingUiState(val planting:Boolean=false,val paths:Int=0,val status:String="Temporary wall paths")

/** Stage-session owner. Native callbacks only cache snapshots; all ECS/drawing work stays on main. */
internal class RoomIvySession(private val planes:RoomPlaneSession, private val context:android.content.Context):RoomGardenFeature {
    val drawing=IvyDrawing(::strokeEnded)
    private val diagnostics=IvyInputDiagnostics { Log.i(TAG,it) }
    private val mutable=MutableStateFlow(IvyPlantingUiState())
    val state=mutable.asStateFlow()
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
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
    override fun attach(root:Entity) {
        this.root=root; renderer=IvyPathRenderer(root,context).also { it.debugGuides=guideOverlay }; current=this
        scope.launch {
            while(isActive) {
                try { tick() } catch(e:Exception) {
                    Log.e(TAG,"IVY_INPUT_FAILED",e); drawing.interrupt("input_error",SystemClock.uptimeMillis()); publish("Controller input unavailable")
                }
                delay(IvyStabilization.RENDER_TICK_MS)
            }
        }
    }
    fun enter() {
        if(drawing.planting) return
        drawing.enter(); pointer.enter(SystemClock.uptimeMillis()); planes.drawingMode(true)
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
        } catch(e:Exception) { Log.e(TAG,"IVY_CONTROLLER_START_FAILED nativeRayEventsRemainAvailable=true",e) }
        publish("Aim at a wall; hold trigger to draw")
    }
    fun exit() {
        val wasPlanting=drawing.planting
        drainActionEdges()
        drawing.exit(SystemClock.uptimeMillis()); token++; pointer.exit(); nativeRay=null; nativeTime=0L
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
        planes.drawingMode(false)
        renderer?.render(drawing,planes.wallGeometry(),planes.trackingRunning())
        publish("Temporary paths remain until leaving Garden")
        if(wasPlanting) Log.i(TAG,"IVY_EXIT paths=${drawing.paths.size} pointerOwnerReleased=true")
    }
    private fun ray(pose:ControllerPose)=SurfaceRay(
        SurfacePoint(pose.position.x,pose.position.y,pose.position.z),
        pose.rotation.rotateVector(Vector3.BACK).let { SurfacePoint(it.x,it.y,it.z) })
    /** Sole stroke writer, using the proven native RayBasedPinch stream. Never changes device transforms.
     * Return value means handled by this state machine; the Compose observer still returns false.
     */
    fun nativeEvent(id:Long,wallId:String?,point:SurfacePoint?,pressed:Boolean,down:Boolean,time:Long,up:Boolean=!pressed,
                    targetMissing:Boolean=wallId==null,recordedControllerRays:Map<String,SurfaceRay>?=null):Boolean {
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
        if(!drawing.planting && drawing.paths.isEmpty()) return
        val now=SystemClock.uptimeMillis()
        val walls=planes.wallGeometry()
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
        renderer?.render(drawing,walls,planes.trackingRunning())
    }
    private fun publish(status:String) { mutable.value=IvyPlantingUiState(drawing.planting,drawing.paths.size,status) }
    private fun strokeEnded(end:IvyStrokeEnd) {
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
    internal fun renderedLines()=renderer?.lineCount() ?: 0
    internal fun leafStats()=renderer?.leafStats() ?: Triple(false,0,0)
    internal fun completeStems()=renderer?.stemCompleteCount() ?: 0
    internal fun stemSources()=renderer?.stemSources().orEmpty()
    internal fun stemMeshStats()=renderer?.meshStats() ?: (0 to 0)
    fun setGuideOverlay(enabled:Boolean) { guideOverlay=enabled; renderer?.debugGuides=enabled }
    internal fun trackedWalls()=planes.wallGeometry()
    internal fun wallInventory()=planes.drawingInventory()
    internal fun nativeWallHits(ray:SurfaceRay,distance:Float=0.08f):List<String> {
        val r=root ?: return emptyList()
        val o=ray.origin; val d=ray.direction
        val origin=r.convertPositionFrom(Vector3(o.x,o.y,o.z),null)
        val end=r.convertPositionFrom(Vector3(o.x+d.x,o.y+d.y,o.z+d.z),null)
        return r.scene?.rayCast(origin,end-origin,distance,CollisionCastHitMode.ALL,CollisionGroup(),r)?.results.orEmpty()
            .mapNotNull { planes.wallId(it.entity) }
    }
    override fun close() { diagnosticLifecycle("sessionClose"); exit(); scope.cancel(); renderer?.close(); renderer=null; root=null; if(current===this) current=null }
    companion object {
        const val TAG="MagicGardenIvy"
        internal var current:RoomIvySession?=null; private set
    }
}
