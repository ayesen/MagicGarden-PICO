package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementState
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.PolygonFillMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Color4
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.base.TrackingState
import com.pico.spatial.sense.plane.PlaneAnchor
import com.pico.spatial.sense.plane.PlaneOrientation
import com.pico.spatial.sense.plane.PlaneTrackingManager
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicInteger

/** Official 6.1.9 adapter. Native meshes are detected data only; no synthetic production source. */
internal class RoomPlaneSession(private val placement:SurfacePlacementController,private val diagnosticsEnabled:Boolean=false):RoomGardenFeature,IvySurfaceSource {
    private data class Visual(val owner:Entity,val wire:ModelEntity,var hit:Entity?,val kind:SurfaceKind,
        var diagnosticVertices:List<Vector3> = emptyList(),var wall:IvyWall?=null,var wallBackMesh:MeshResource?=null)
    private var ivyPlanting=false
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var root:Entity?=null
    private var unsubscribe:(()->Unit)?=null
    private var poll:Job?=null
    private var generation=0
    private var revision=0L
    private val visuals=linkedMapOf<String,Visual>()
    // Detected geometry is authoritative; hidden diagnostic meshes must not gate Ivy localization.
    private val sensedWalls=linkedMapOf<String,IvyWall>()
    // MVP B2: support planes (floor, tables) as Stage-space data, available before their deferred native meshes.
    private val sensedSupports=linkedMapOf<String,DetectedSurface>()
    fun supportGeometry():List<DetectedSurface> = sensedSupports.values.toList()
    private val pendingNative=linkedMapOf<String,Pair<PlaneAnchor,Boolean>>()
    private var nativeDrain:Job?=null
    private var flushingNative=false
    private var preview:ModelEntity?=null
    private var previewSize:SurfacePoint?=null
    private val audit=PlaneCoverageAudit()
    private val boundsKinds=mutableSetOf<SurfaceKind>()
    /**
     * Performance B2: while true, the *optional* background drain of hidden native plane meshes
     * waits (plant loading / restored Ivy still need the ~1 s-per-resource Main slots on the emulator).
     * Required native work is unaffected: debug/placement render() and the Plant/Erase Ivy
     * drawingMode(true) barrier still build their targets synchronously. Bounded by [MAX_NATIVE_DEFERRAL_MS].
     */
    internal var deferOptionalNative:()->Boolean={false}
    private var trackingStartedAt=0L
    private var deferralLogged=false
    private fun optionalNativeDeferred():Boolean {
        if(android.os.SystemClock.uptimeMillis()-trackingStartedAt>=MAX_NATIVE_DEFERRAL_MS) return false
        return runCatching {deferOptionalNative()}.getOrDefault(false)
    }
    override fun attach(root:Entity) { this.root=root }
    fun start() {
        if(root==null || unsubscribe!=null) return
        val token=++generation
        trackingStartedAt=android.os.SystemClock.uptimeMillis();deferralLogged=false
        audit.reset(); boundsKinds.clear(); checkedPlant=null
        try {
            val subscription=PlaneTrackingManager.subscribeAnchorUpdate { update ->
                scope.launch {
                    if(token!=generation || root==null) return@launch
                    rawDiagnostic(update.anchor,update.event.name)
                    revision++
                    when(update.event) {
                        AnchorUpdate.Event.REMOVED -> remove(update.anchor.anchorUUID.toString())
                        AnchorUpdate.Event.ADDED,AnchorUpdate.Event.UPDATED,AnchorUpdate.Event.LOADED ->
                            runCatching { enqueue(update.anchor) }.onFailure { Log.e(TAG,"PLANE_EVENT_FAILED event=${update.event}",it) }
                        else -> Log.w(TAG,"PLANE_EVENT_UNKNOWN event=${update.event}")
                    }
                }
            }
            unsubscribe=subscription::cancel
            liveSubscriptions.incrementAndGet()
            Log.i(TAG,"PLANE_SUBSCRIBED beforeStart=true")
            PlaneTrackingManager.start()
            Log.i(TAG,"PLANE_START state=${PlaneTrackingManager.state}")
            poll=scope.launch {
              try {
                var previous:TrackingState?=null
                var loaded=false
                while(isActive && token==generation) {
                    val state=PlaneTrackingManager.state
                    if(state!=previous) {
                        Log.i(TAG,"PLANE_STATE state=$state")
                        placement.tracking(state==TrackingState.RUNNING,state.toString())
                        if(state!=TrackingState.RUNNING) { clearVisuals(); loaded=false }
                        previous=state
                    }
                    if(state==TrackingState.RUNNING && !loaded) {
                        val before=revision
                        try {
                            val anchors=withTimeout(3000) { PlaneTrackingManager.loadAllAnchors() }
                            if(token==generation && before==revision && PlaneTrackingManager.state==TrackingState.RUNNING) {
                                anchors.forEach { enqueue(it,true) }; loaded=true
                                Log.i(TAG,"PLANE_INITIAL_LOAD count=${anchors.size}")
                            }
                        } catch(e:TimeoutCancellationException) {
                            loaded=true // one bounded seed attempt; live events or explicit Retry may recover
                            Log.w(TAG,"PLANE_LOAD_TIMEOUT no simulated data assumed")
                        }
                        catch(e:CancellationException) { throw e }
                        catch(e:Exception) { Log.e(TAG,"PLANE_LOAD_FAILED",e); loaded=true }
                    }
                    if(diagnosticsEnabled && java.lang.System.nanoTime()-lastDiagnostic>5_000_000_000L) {
                        diagnosticSummary("PERIODIC")
                        lastDiagnostic=java.lang.System.nanoTime()
                    }
                    delay(500)
                }
              } catch(e:CancellationException) { throw e }
              catch(e:Exception) {
                  Log.e(TAG,"PLANE_POLL_FAILED",e)
                  stop(); placement.tracking(false,"Plane tracking failed: ${e.javaClass.simpleName}")
              }
            }
        } catch(e:Exception) {
            Log.e(TAG,"PLANE_START_FAILED",e)
            stop()
            placement.tracking(false,"Plane tracking unavailable: ${e.javaClass.simpleName}")
        }
    }
    private var lastDiagnostic=0L
    private var checkedPlant:String?=null
    private fun rawDiagnostic(anchor:PlaneAnchor,event:String) {
        if(!diagnosticsEnabled) return
        val fact=RawPlaneFact(anchor.anchorUUID.toString(),anchor.semantics.name,anchor.planeOrientation.name,
            anchor.boundingBoxSize.x,anchor.boundingBoxSize.y,anchor.vertices.size,anchor.indices.size)
        if(audit.raw(event,fact)) Log.i(TAG,"PLANE_RAW event=$event id=${fact.id} semantic=${fact.label} orientation=${fact.orientation} dimensions=${fact.width}x${fact.height} vertices=${fact.vertices} indices=${fact.indices}")
    }
    private fun diagnosticSummary(reason:String) {
        if(!diagnosticsEnabled) return
        val state=placement.state.value
        Log.i(TAG,"PLANE_COVERAGE reason=$reason tracking=${state.tracking} debug=${state.debug} placementMode=${state.plant!=null} " +
            "${audit.summary()} appPlanes=${state.surfaces.size} visualEntities=${visuals.size} " +
            "wireEnabled=${visuals.values.count { it.owner.enabled && it.wire.enabled }}")
        // Disabled debug models report empty visual bounds. Sample a visible debug frame.
        if(state.tracking && state.debug && visuals.values.any { it.wire.enabled && it.kind !in boundsKinds }) {
            visuals.entries.filter { it.value.wire.enabled && it.value.kind !in boundsKinds }.distinctBy { it.value.kind }.take(3).forEach { (id,visual) ->
                val actual=runCatching { visual.wire.getVisualBounds(root,true,true) }.getOrNull()
                val vertices=state.surfaces[id]?.vertices.orEmpty()
                if(vertices.isNotEmpty()) Log.i(TAG,"PLANE_BOUNDS id=$id " +
                    "expectedMin=${SurfacePoint(vertices.minOf { it.x },vertices.minOf { it.y },vertices.minOf { it.z })} " +
                    "expectedMax=${SurfacePoint(vertices.maxOf { it.x },vertices.maxOf { it.y },vertices.maxOf { it.z })} rendered=$actual")
                if(vertices.isNotEmpty() && visual.diagnosticVertices.size==vertices.size) runCatching {
                    val nativePoints=visual.diagnosticVertices.map { visual.owner.convertPositionTo(it,root) }
                    val error=nativePoints.indices.maxOf { i ->
                        val p=nativePoints[i]; val e=vertices[i]
                        kotlin.math.sqrt((p.x-e.x)*(p.x-e.x)+(p.y-e.y)*(p.y-e.y)+(p.z-e.z)*(p.z-e.z))
                    }
                    val local=visual.diagnosticVertices
                    val localMesh=visual.wire.getVisualBounds(visual.owner,true,true)
                    val resourceBounds=visual.wire.components[ModelComponent::class.java]?.mesh?.getBoundingBox()
                    fun difference(a:Vector3,b:Vector3)= (a-b).length()
                    val expectedMin=Vector3(local.minOf { it.x },local.minOf { it.y },local.minOf { it.z })
                    val expectedMax=Vector3(local.maxOf { it.x },local.maxOf { it.y },local.maxOf { it.z })
                    val boundsError=maxOf(difference(localMesh.min,expectedMin),difference(localMesh.max,expectedMax),
                        difference(checkNotNull(resourceBounds).min,expectedMin),difference(resourceBounds.max,expectedMax))
                    val stageMin=Vector3(vertices.minOf { it.x },vertices.minOf { it.y },vertices.minOf { it.z })
                    val stageMax=Vector3(vertices.maxOf { it.x },vertices.maxOf { it.y },vertices.maxOf { it.z })
                    val stageBoundsError=maxOf(difference(checkNotNull(actual).min,stageMin),difference(actual.max,stageMax))
                    Log.i(TAG,"PLANE_GEOMETRY_CHECK id=$id kind=${visual.kind} nativePoseVsMathMaxError=$error boundsMaxError=$boundsError stageBoundsMaxError=$stageBoundsError " +
                        "anchorLocalMin=${Vector3(local.minOf { it.x },local.minOf { it.y },local.minOf { it.z })} " +
                        "anchorLocalMax=${Vector3(local.maxOf { it.x },local.maxOf { it.y },local.maxOf { it.z })} " +
                        "rawMeshLocal=$localMesh resourceBounds=$resourceBounds rootRotation=${root?.transform()?.quaternion} planeRotation=${visual.owner.transform().quaternion}")
                }.onFailure { Log.w(TAG,"PLANE_GEOMETRY_CHECK_UNAVAILABLE id=$id",it) }
                boundsKinds.add(visual.kind)
            }
        }
        diagnosePlacement(state)
    }
    /** Read-only native hit -> domain preview -> base-contact check. Never calls the scene/save path. */
    private fun diagnosePlacement(state:SurfacePlacementState) {
        val plant=state.plant ?: run { checkedPlant=null; return }
        val footprint=state.footprint ?: return
        if(checkedPlant==plant.id) return
        val owner=root ?: return
        val physics=owner.scene ?: return
        for((id,visual) in visuals) {
            if(visual.hit?.enabled!=true) continue
            val surface=state.surfaces[id] ?: continue
            val point=surface.triangles().asSequence().map { (a,b,c) -> (a+b+c)*(1f/3f) }
                .firstOrNull { SurfaceGeometry.fits(surface,it,footprint) } ?: continue
            val origin=point+SurfacePoint(0f,0.5f,0f)
            val expected=SurfaceGeometry.intersect(SurfaceRay(origin,SurfacePoint(0f,-1f,0f)),surface,1f) ?: continue
            val native=physics.rayCast(Vector3(origin.x,origin.y,origin.z),Vector3(0f,-1f,0f),1f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results.firstOrNull { it.entity==visual.hit }
            // Newly enabled native colliders may not be registered until the next simulation step.
            if(native==null) { Log.d(TAG,"PLANE_NATIVE_HIT_PENDING id=$id type=${plant.type}"); continue }
            val hit=SurfacePoint(native.position.x,native.position.y,native.position.z)
            val test=SurfacePlacementController().apply { tracking(true,"Diagnostic"); upsert(surface); begin(plant,footprint); previewAt(id,hit) }
            val commit=test.confirm()
            val baseError=commit?.let { kotlin.math.abs(it.objectPose.transform.position.y+footprint.min.y-expected.point.y) }
            Log.i(TAG,"PLANE_PLACEMENT_CHECK id=$id type=${plant.type} nativeVsRawError=${(hit-expected.point).length()} " +
                "footprintFits=${SurfaceGeometry.fits(surface,hit,footprint)} confirmed=${commit!=null} baseError=$baseError noProductionSave=true")
            checkedPlant=plant.id
            return
        }
    }
    private fun enqueue(anchor:PlaneAnchor,initialLoad:Boolean=false) {
        if(root==null || PlaneTrackingManager.state!=TrackingState.RUNNING) return
        if(!placement.state.value.tracking) placement.tracking(true,"RUNNING")
        val id=anchor.anchorUUID.toString();val q=anchor.transform.rotation.toQuat();val p=anchor.transform.position
        val orientation=when(anchor.planeOrientation) {
            PlaneOrientation.HORIZONTAL_UPWARD -> SurfaceOrientation.Up
            PlaneOrientation.HORIZONTAL_DOWNWARD -> SurfaceOrientation.Down
            PlaneOrientation.VERTICAL -> SurfaceOrientation.Vertical
            else -> SurfaceOrientation.Other
        }
        // RoomGardenSessionRoot is an identity Stage root; these are the same raw local triangles/Stage pose.
        val local=DetectedSurface(id,anchor.vertices.map {SurfacePoint(it.x,it.y,it.z)},anchor.indices.toList(),orientation,anchor.semantics.name)
        val wall=IvyWall(id,local,IvyWallPose(SurfacePoint(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w)))
        // QA2 P0-A: while painting, a known wall keeps its estimate through minor refinements, and the wall of
        // a stroke in progress is never changed. The newest skipped update is applied when painting ends, when
        // the stroke is committed, or as soon as an update is not minor.
        if(IvyWallSteadiness.keep(ivyPlanting,heldWall,sensedWalls[id],wall)) {
            steadied[id]=anchor to initialLoad;steadiedUpdates++
            val now=android.os.SystemClock.uptimeMillis()
            if(now-steadiedLogged>=5_000) {
                Log.i(TAG,"IVY_WALL_STEADY kept=${steadied.keys} held=$heldWall skippedUpdates=$steadiedUpdates reason=${if(id==heldWall) "stroke_in_progress" else "minor_refinement"}")
                steadiedLogged=now;steadiedUpdates=0
            }
            return
        }
        steadied.remove(id)
        if(wall.valid) sensedWalls[id]=wall else sensedWalls.remove(id)
        val stage=local.copy(vertices=anchor.vertices.map { val v=p+q.rotateVector(it);SurfacePoint(v.x,v.y,v.z) })
        // QA P1-5: plant rest planes include a labelled table or floor a few degrees off level.
        if(com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement.rests(stage)) sensedSupports[id]=stage else sensedSupports.remove(id)
        IvyRestoreTrace.mark("PLANE_DATA","id=$id walls=${sensedWalls.size}")
        if(placement.state.value.debug || placement.state.value.plant!=null || (ivyPlanting && wall.valid)) {
            pendingNative.remove(id);accept(anchor,initialLoad)
        } else {pendingNative[id]=anchor to initialLoad;scheduleNative()}
    }
    // QA round 2 (P1-C): while a core plant is dragged every plane it can be dropped on is shown. Visual only:
    // no collider, so the overlay never takes the ray or the drag. One mesh and one material per plane.
    private val highlights=linkedMapOf<String,Pair<DetectedSurface,ModelEntity>>()
    fun highlightSupports(active:Boolean) {
        val parent=root ?: return
        if(!active) { highlights.values.forEach { if(it.second.enabled) it.second.enabled=false };return }
        (highlights.keys-sensedSupports.keys).toList().forEach { highlights.remove(it)?.second?.destroy() }
        var built=0
        for((id,surface) in sensedSupports) {
            val existing=highlights[id]
            if(existing?.first==surface) { existing.second.enabled=true;continue }
            if(built>=MAX_HIGHLIGHTS_PER_DRAG || highlights.size>=MAX_HIGHLIGHTS) { existing?.second?.enabled=true;continue }
            runCatching {
                val mesh=PlaneMeshGeometry.create(surface.vertices.map { Vector3(it.x,it.y+HIGHLIGHT_LIFT,it.z) },surface.indices,"SupportHighlight_$id")
                val material=UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
                    setBaseColor(Color4(0.35f,1f,0.55f,1f));setOpacity(0.24f)
                    setCullingMode(MaterialCullingMode.NONE);setDepthTest(true);setDepthWrite(false)
                }
                val entity=ModelEntity(mesh,material).also { it.setName("SupportHighlight_$id");parent.addChild(it) }
                existing?.second?.destroy()
                highlights[id]=surface to entity;built++
            }.onFailure { Log.e(TAG,"SUPPORT_HIGHLIGHT_FAILED id=$id",it) }
        }
        Log.i(TAG,"SUPPORT_HIGHLIGHT shown=${highlights.count { it.value.second.enabled }} supports=${sensedSupports.size} built=$built labels=${sensedSupports.values.map { it.label }}")
    }
    internal fun highlightedSupports()=highlights.filter { it.value.second.enabled }.keys.toSet()
    // v1.1 wall items: while one is dragged every wall it can hang on is shown, like the supports above. Visual
    // only: no collider, so the overlay never takes a ray (Ivy rays included). One mesh and one material per wall.
    private val wallHighlights=linkedMapOf<String,Pair<com.ivory.magicgardenspatial.domain.decor.WallFace,ModelEntity>>()
    /** Frozen copies of the walls an item can hang on, facing [toward] (the player's head). */
    fun wallFaces(toward:SurfacePoint?):List<com.ivory.magicgardenspatial.domain.decor.WallFace> =
        if(com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.hideWalls) emptyList() else sensedWalls.values.mapNotNull { com.ivory.magicgardenspatial.domain.decor.WallMount.face(it,toward) }
    /** @param first a wall that is shown before the others (the wall a dragged item is on): the number built per drag is limited. */
    fun highlightWalls(active:Boolean,toward:SurfacePoint?=null,first:String?=null) {
        val parent=root ?: return
        if(!active) { wallHighlights.values.forEach { if(it.second.enabled) it.second.enabled=false };return }
        val faces=wallFaces(toward).sortedBy { if(it.id==first) 0 else 1 }.associateBy { it.id }
        (wallHighlights.keys-faces.keys).toList().forEach { wallHighlights.remove(it)?.second?.destroy() }
        var built=0
        for((id,face) in faces) {
            val existing=wallHighlights[id]
            if(existing?.first==face) { existing.second.enabled=true;continue }
            if(built>=MAX_HIGHLIGHTS_PER_DRAG || wallHighlights.size>=MAX_HIGHLIGHTS) { existing?.second?.enabled=true;continue }
            runCatching {
                val lift=face.normal*HIGHLIGHT_LIFT
                val mesh=PlaneMeshGeometry.create(face.vertices.map { Vector3(it.x+lift.x,it.y+lift.y,it.z+lift.z) },face.indices,"WallHighlight_$id")
                val material=UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
                    setBaseColor(Color4(0.35f,1f,0.55f,1f));setOpacity(0.20f)
                    setCullingMode(MaterialCullingMode.NONE);setDepthTest(true);setDepthWrite(false)
                }
                val entity=ModelEntity(mesh,material).also { it.setName("WallHighlight_$id");parent.addChild(it) }
                existing?.second?.destroy()
                wallHighlights[id]=face to entity;built++
            }.onFailure { Log.e(TAG,"WALL_HIGHLIGHT_FAILED id=$id",it) }
        }
        Log.i(TAG,"WALL_HIGHLIGHT shown=${wallHighlights.count { it.value.second.enabled }} walls=${faces.size} built=$built")
    }
    internal fun highlightedWalls()=wallHighlights.filter { it.value.second.enabled }.keys.toSet()
    private var heldWall:String?=null
    private val steadied=linkedMapOf<String,Pair<PlaneAnchor,Boolean>>()
    private var steadiedUpdates=0
    private var steadiedLogged=0L
    /** QA2 P0-A: the wall of the stroke in progress (or waiting to be committed); null releases it. */
    override fun holdWall(id:String?) {
        if(id==heldWall) return
        val released=heldWall;heldWall=id
        Log.i(TAG,"IVY_WALL_HOLD wall=$id released=$released")
        // The released wall takes its newest estimate now, unless that is only a minor refinement.
        if(released!=null) steadied.remove(released)?.let { runCatching { enqueue(it.first,it.second) }.onFailure { e -> Log.e(TAG,"PLANE_EVENT_FAILED event=steadied",e) } }
    }
    private fun releaseSteadied() {
        heldWall=null
        val pending=steadied.values.toList();steadied.clear()
        pending.forEach { runCatching { enqueue(it.first,it.second) }.onFailure { e -> Log.e(TAG,"PLANE_EVENT_FAILED event=steadied",e) } }
    }
    private fun scheduleNative() {
        if(nativeDrain?.isActive==true || pendingNative.isEmpty() || root==null) return
        val token=generation
        nativeDrain=scope.launch(Dispatchers.Main) {
            val mine=currentCoroutineContext().job
            try {
                while(isActive && token==generation && root!=null && pendingNative.isNotEmpty()) {
                    // Planting has a synchronous wall-target barrier; do not introduce background input stalls.
                    if(ivyPlanting) {delay(33);continue}
                    if(optionalNativeDeferred()) {
                        if(!deferralLogged) {deferralLogged=true;IvyRestoreTrace.mark("PLANE_NATIVE_DEFERRED","pending=${pendingNative.size}")}
                        delay(33);continue
                    }
                    if(deferralLogged) {deferralLogged=false;IvyRestoreTrace.mark("PLANE_NATIVE_RESUMED","pending=${pendingNative.size} sinceTrackingMs=${android.os.SystemClock.uptimeMillis()-trackingStartedAt}")}
                    // Walls first: they are the only optional meshes a later Plant/Erase barrier needs.
                    val id=pendingNative.keys.firstOrNull { it in sensedWalls } ?: pendingNative.keys.first()
                    val next=pendingNative.remove(id) ?: continue
                    accept(next.first,next.second)
                    delay(1) // Give restore, rendering, input and lifecycle continuations a turn between native calls.
                }
            } finally {if(nativeDrain===mine) nativeDrain=null}
        }
    }
    private fun flushNative(wallsOnly:Boolean=false) {
        if(flushingNative) return
        flushingNative=true
        try {
            val ids=pendingNative.keys.filter { !wallsOnly || it in sensedWalls }
            for(id in ids) pendingNative.remove(id)?.let {accept(it.first,it.second)}
        } finally {flushingNative=false}
    }
    private fun accept(anchor:PlaneAnchor,initialLoad:Boolean=false) {
        val begin=System.nanoTime()
        try {acceptPlane(anchor,initialLoad)} finally {
            IvyRestoreTrace.mark("PLANE_APPLY","id=${anchor.anchorUUID} durationMs=${(System.nanoTime()-begin)/1e6} walls=${wallGeometry().size}")
        }
    }
    private fun acceptPlane(anchor:PlaneAnchor,initialLoad:Boolean=false) {
        if(initialLoad) rawDiagnostic(anchor,"INITIAL_LOAD")
        val parent=root ?: return
        if(PlaneTrackingManager.state!=TrackingState.RUNNING) { if(diagnosticsEnabled) audit.failure("not_running"); return }
        if(!placement.state.value.tracking) placement.tracking(true,"RUNNING")
        val rotation=anchor.transform.rotation.toQuat()
        val vertices=anchor.vertices.map { vertex ->
            val v=parent.convertPositionFrom(anchor.transform.position+rotation.rotateVector(vertex),null)
            SurfacePoint(v.x,v.y,v.z)
        }
        val orientation=when(anchor.planeOrientation) {
            PlaneOrientation.HORIZONTAL_UPWARD -> SurfaceOrientation.Up
            PlaneOrientation.HORIZONTAL_DOWNWARD -> SurfaceOrientation.Down
            PlaneOrientation.VERTICAL -> SurfaceOrientation.Vertical
            else -> SurfaceOrientation.Other
        }
        val id=anchor.anchorUUID.toString()
        val surface=DetectedSurface(id,vertices,anchor.indices.toList(),orientation,anchor.semantics.name)
        if(diagnosticsEnabled) {
            val assessment=audit.classified(surface)
            if(placement.state.value.surfaces[id]!=surface) Log.i(TAG,"PLANE_CLASSIFICATION id=$id class=${assessment.kind} normal=${assessment.normal} " +
                "supportReasons=${assessment.supportReasons} wallReasons=${assessment.wallReasons} centre=${vertices.takeIf { it.isNotEmpty() }?.let { points -> points.reduce { a,b -> a+b }*(1f/points.size) }}")
        }
        if(surface.triangles().isEmpty()) { remove(id); Log.w(TAG,"PLANE_INVALID_GEOMETRY id=$id"); return }
        if(placement.state.value.surfaces[id]==surface && visuals.containsKey(id)) return
        val kind=surface.kind()
        val wall=if(kind==SurfaceKind.Wall) IvyWall(id,
            surface.copy(vertices=anchor.vertices.map { SurfacePoint(it.x,it.y,it.z) }),
            IvyWallPose(SurfacePoint(anchor.transform.position.x,anchor.transform.position.y,anchor.transform.position.z),
                PotRotation(rotation.x,rotation.y,rotation.z,rotation.w))) else null
        val existing=visuals[id]
        if(existing?.kind==SurfaceKind.Wall && wall!=null) {
            // Keep the native target Entity identity across plane refinement/pose updates.
            val changed=existing.wall?.local?.vertices!=wall.local.vertices || existing.wall?.local?.indices!=wall.local.indices
            if(changed) {
                val mesh=checkNotNull(existing.wire.components[ModelComponent::class.java]?.mesh)
                check(mesh.replaceWithMeshModel(MeshModel(anchor.vertices,anchor.indices),PlaneMeshGeometry.bounds(anchor.vertices)))
            }
            existing.owner.transform().setPosition(parent.convertPositionFrom(anchor.transform.position,null))
                .setQuaternion(parent.convertRotationFrom(rotation,null))
            existing.wall=wall
            existing.diagnosticVertices=if(diagnosticsEnabled) anchor.vertices.toList() else emptyList()
            if(changed && existing.hit!=null) updateWallCollision(existing)
            placement.upsert(surface); render(placement.state.value)
            if(diagnosticsEnabled) Log.i(TAG,"IVY_WALL_UPDATED id=$id geometryChanged=$changed preservedTarget=true")
            return
        }
        var pending:Entity?=null
        try {
            // The 6.1.9 helper was observed flattening raw XZ/YZ data into XY.
            // Use the exact anchor-local vertices/indices for BOTH visual and hit mesh.
            val meshBegin=System.nanoTime()
            val mesh=PlaneMeshGeometry.create(anchor.vertices,anchor.indices,"DetectedPlaneMesh_$id")
            val materialBegin=System.nanoTime()
            val material=UnlitMaterial.create().apply {
                setBaseColor(when(kind) {
                    SurfaceKind.Support -> Color4(0.3f,0.85f,0.45f,1f)
                    SurfaceKind.Wall -> Color4(0.35f,0.65f,1f,1f)
                    else -> Color4(0.6f,0.6f,0.6f,1f)
                })
                setPolygonFillMode(PolygonFillMode.LINE)
                setCullingMode(MaterialCullingMode.NONE)
            }
            val assemblyBegin=System.nanoTime()
            if(diagnosticsEnabled && visuals.size<3) Log.i(TAG,"PLANE_RENDER_CONFIG id=$id culling=${material.getCullingMode()} depthTest=${material.getDepthTest()} depthWrite=${material.getDepthWrite()} fill=${material.getPolygonFillMode()}")
            val owner=Entity().apply { setName("DetectedPlane_$id"); parent.addChild(this) }
            pending=owner
            owner.transform().setPosition(parent.convertPositionFrom(anchor.transform.position,null))
                .setQuaternion(parent.convertRotationFrom(rotation,null))
            val wire=ModelEntity(mesh,material).also { owner.addChild(it) }
            val hit=if(kind==SurfaceKind.Support) Entity().also {
                owner.addChild(it)
                it.components.set(CollisionComponent(listOf(ShapeResource.createStaticMesh(mesh)),PhysicsMaterialResource()))
                it.components.set(InteractableComponent())
            } else null
            visuals.remove(id)?.owner?.destroy()
            visuals[id]=Visual(owner,wire,hit,kind,if(diagnosticsEnabled) anchor.vertices.toList() else emptyList(),wall)
            placement.upsert(surface)
            render(placement.state.value)
            IvyRestoreTrace.mark("PLANE_RESOURCES","id=$id meshMs=${(materialBegin-meshBegin)/1e6} materialMs=${(assemblyBegin-materialBegin)/1e6} assemblyMs=${(System.nanoTime()-assemblyBegin)/1e6}")
            Log.i(TAG,"PLANE_UPSERT id=$id label=${anchor.semantics} orientation=${anchor.planeOrientation} dimensions=${anchor.boundingBoxSize} vertices=${vertices.size} triangles=${anchor.indices.size/3} class=$kind")
        } catch(e:Exception) {
            if(diagnosticsEnabled) audit.failure("mesh_${e.javaClass.simpleName}")
            pending?.destroy(); remove(id); Log.e(TAG,"PLANE_MESH_FAILED id=$id",e)
        }
    }
    private fun remove(id:String) {
        sensedWalls.remove(id);sensedSupports.remove(id);pendingNative.remove(id);steadied.remove(id)
        visuals.remove(id)?.owner?.destroy(); placement.remove(id)
        Log.i(TAG,"PLANE_REMOVED id=$id")
    }
    fun hitId(entity:Entity?):String? {
        var node=entity
        while(node!=null) {
            visuals.entries.firstOrNull { it.value.owner==node && it.value.kind==SurfaceKind.Support }?.let { return it.key }
            node=node.getParent()
        }
        return null
    }
    override fun wallGeometry():Map<String,IvyWall> = sensedWalls.toMap()
    override fun drawingInventory():String {
        val surfaces=placement.state.value.surfaces.values
        return "raw=${surfaces.size} rawVertical=${surfaces.count { it.orientation==SurfaceOrientation.Vertical }} " +
            "eligibleWalls=${wallGeometry().size} verticalLabels=${surfaces.filter { it.orientation==SurfaceOrientation.Vertical }.groupingBy { it.label }.eachCount()}"
    }
    override fun wallId(entity:Entity?):String? {
        var node=entity
        while(node!=null) {
            visuals.entries.firstOrNull { it.value.owner==node && it.value.kind==SurfaceKind.Wall }?.let { return it.key }
            node=node.getParent()
        }
        return null
    }
    override fun trackingRunning()=placement.state.value.tracking
    /** Read-only tracking status text (state name or failure reason) for player hints. */
    override fun trackingStatus()=placement.state.value.status
    /** Count of currently eligible sensed walls, without copying the map. */
    override fun wallCount()=sensedWalls.size
    override fun drawingMode(enabled:Boolean) {
        ivyPlanting=enabled
        if(enabled) flushNative(wallsOnly=true) else {releaseSteadied();scheduleNative()}
        render(placement.state.value)
    }
    private fun updateWallCollision(visual:Visual) {
        val wall=checkNotNull(visual.wall)
        val vertices=wall.local.vertices.map { Vector3(it.x,it.y,it.z) }
        val oldBack=visual.wallBackMesh
        val back=if(oldBack==null) PlaneMeshGeometry.create(vertices,wall.reverseTriangleIndices,"IvyWallBack_${wall.id}")
            .also { visual.wallBackMesh=it } else oldBack.also {
                check(it.replaceWithMeshModel(MeshModel(vertices,wall.reverseTriangleIndices),PlaneMeshGeometry.bounds(vertices)))
            }
        val front=checkNotNull(visual.wire.components[ModelComponent::class.java]?.mesh)
        // The SDK static triangle shape is one-sided. Two opposite-winding shapes use exactly
        // the same raw triangles, enabling room-side hits without extending a plane or its bounds.
        checkNotNull(visual.hit).components.set(CollisionComponent(
            listOf(ShapeResource.createStaticMesh(front),ShapeResource.createStaticMesh(back)),PhysicsMaterialResource()))
    }
    fun render(state:SurfacePlacementState) {
        if(!flushingNative && pendingNative.isNotEmpty() && (state.debug || state.plant!=null)) {
            flushNative();return render(placement.state.value)
        }
        for(visual in visuals.values) {
            // Allocate wall hit targets only for explicit planting, preserving normal-mode physics work.
            if(ivyPlanting && state.tracking && visual.kind==SurfaceKind.Wall && visual.hit==null) {
                runCatching {
                    visual.hit=Entity().also {
                        visual.owner.addChild(it)
                        it.components.set(InteractableComponent())
                    }
                    updateWallCollision(visual)
                }.onFailure { Log.e(TAG,"IVY_WALL_COLLIDER_FAILED",it) }
            }
            // No plane collider can steal ordinary plant or UI interactions outside placement mode.
            val ownerEnabled=state.tracking && (state.debug || state.plant!=null || (ivyPlanting && visual.kind==SurfaceKind.Wall))
            if(visual.owner.enabled!=ownerEnabled) visual.owner.enabled=ownerEnabled
            if(visual.wire.enabled!=state.debug) visual.wire.enabled=state.debug
            visual.hit?.let {hit ->
                val enabled=state.tracking && if(visual.kind==SurfaceKind.Wall) ivyPlanting else state.plant!=null
                if(hit.enabled!=enabled) hit.enabled=enabled
            }
        }
        val candidate=state.preview
        val footprint=state.footprint
        if(candidate==null || footprint==null || !state.tracking) { preview?.enabled=false; return }
        val size=footprint.size
        if(previewSize!=size) {
            preview?.destroy()
            preview=ModelEntity(MeshResource.createBox(Vector3(size.x,size.y,size.z)),UnlitMaterial.create().apply {
                setBaseColor(Color4(0.3f,1f,0.5f,1f)); setPolygonFillMode(PolygonFillMode.LINE)
            }).also { root?.addChild(it); it.setName("SurfacePlacementPreview") }
            previewSize=size
        }
        val p=candidate.objectPose.transform.position
        val centre=(footprint.min+footprint.max)*0.5f
        preview?.transform()?.setPosition(Vector3(p.x+centre.x,p.y+centre.y,p.z+centre.z))
        preview?.enabled=true
    }
    private fun clearVisuals() {
        nativeDrain?.cancel();nativeDrain=null;pendingNative.clear();sensedWalls.clear();sensedSupports.clear();steadied.clear();heldWall=null
        visuals.values.forEach { it.owner.destroy() }; visuals.clear(); preview?.enabled=false
        highlights.values.forEach { it.second.destroy() };highlights.clear()
        wallHighlights.values.forEach { it.second.destroy() };wallHighlights.clear()
    }
    fun stop() {
        diagnosticSummary("STOP_BEFORE_CLEAR")
        generation++; poll?.cancel(); poll=null
        val cancel=unsubscribe; unsubscribe=null
        if(cancel!=null) {
            try { runCatching { cancel() }.onFailure { Log.e(TAG,"PLANE_UNSUBSCRIBE_FAILED",it) } } finally {
                liveSubscriptions.decrementAndGet()
                runCatching { PlaneTrackingManager.stop() }.onFailure { Log.e(TAG,"PLANE_STOP_FAILED",it) }
            }
        }
        placement.tracking(false,"Stopped"); clearVisuals()
        Log.i(TAG,"PLANE_STOP subscriptions=${liveSubscriptions.get()}")
    }
    override fun close() { stop(); placement.cancel(); preview?.destroy(); preview=null; root=null; scope.cancel() }
    companion object {
        const val TAG="MagicGardenSurface"
        internal const val MAX_NATIVE_DEFERRAL_MS=12_000L
        internal const val MAX_HIGHLIGHTS=16
        internal const val MAX_HIGHLIGHTS_PER_DRAG=16
        internal const val HIGHLIGHT_LIFT=0.004f
        internal val liveSubscriptions=AtomicInteger()
    }
}
