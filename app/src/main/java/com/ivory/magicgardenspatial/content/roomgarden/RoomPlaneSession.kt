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
internal class RoomPlaneSession(private val placement:SurfacePlacementController,private val diagnosticsEnabled:Boolean=false):RoomGardenFeature {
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
    private var preview:ModelEntity?=null
    private var previewSize:SurfacePoint?=null
    private val audit=PlaneCoverageAudit()
    private val boundsKinds=mutableSetOf<SurfaceKind>()
    override fun attach(root:Entity) { this.root=root }
    fun start() {
        if(root==null || unsubscribe!=null) return
        val token=++generation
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
                            runCatching { accept(update.anchor) }.onFailure { Log.e(TAG,"PLANE_EVENT_FAILED event=${update.event}",it) }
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
                                anchors.forEach { accept(it,true) }; loaded=true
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
    private fun accept(anchor:PlaneAnchor,initialLoad:Boolean=false) {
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
            val mesh=PlaneMeshGeometry.create(anchor.vertices,anchor.indices,"DetectedPlaneMesh_$id")
            val material=UnlitMaterial.create().apply {
                setBaseColor(when(kind) {
                    SurfaceKind.Support -> Color4(0.3f,0.85f,0.45f,1f)
                    SurfaceKind.Wall -> Color4(0.35f,0.65f,1f,1f)
                    else -> Color4(0.6f,0.6f,0.6f,1f)
                })
                setPolygonFillMode(PolygonFillMode.LINE)
                setCullingMode(MaterialCullingMode.NONE)
            }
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
            Log.i(TAG,"PLANE_UPSERT id=$id label=${anchor.semantics} orientation=${anchor.planeOrientation} dimensions=${anchor.boundingBoxSize} vertices=${vertices.size} triangles=${anchor.indices.size/3} class=$kind")
        } catch(e:Exception) {
            if(diagnosticsEnabled) audit.failure("mesh_${e.javaClass.simpleName}")
            pending?.destroy(); remove(id); Log.e(TAG,"PLANE_MESH_FAILED id=$id",e)
        }
    }
    private fun remove(id:String) {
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
    fun wallGeometry():Map<String,IvyWall> = visuals.mapNotNull { (id,v) -> v.wall?.let { id to it } }.toMap()
    internal fun drawingInventory():String {
        val surfaces=placement.state.value.surfaces.values
        return "raw=${surfaces.size} rawVertical=${surfaces.count { it.orientation==SurfaceOrientation.Vertical }} " +
            "eligibleWalls=${wallGeometry().size} verticalLabels=${surfaces.filter { it.orientation==SurfaceOrientation.Vertical }.groupingBy { it.label }.eachCount()}"
    }
    fun wallId(entity:Entity?):String? {
        var node=entity
        while(node!=null) {
            visuals.entries.firstOrNull { it.value.owner==node && it.value.kind==SurfaceKind.Wall }?.let { return it.key }
            node=node.getParent()
        }
        return null
    }
    fun trackingRunning()=placement.state.value.tracking
    fun drawingMode(enabled:Boolean) { ivyPlanting=enabled; render(placement.state.value) }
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
            visual.owner.enabled=state.tracking && (state.debug || state.plant!=null || (ivyPlanting && visual.kind==SurfaceKind.Wall))
            visual.wire.enabled=state.debug
            visual.hit?.enabled=state.tracking && if(visual.kind==SurfaceKind.Wall) ivyPlanting else state.plant!=null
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
    private fun clearVisuals() { visuals.values.forEach { it.owner.destroy() }; visuals.clear(); preview?.enabled=false }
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
        internal val liveSubscriptions=AtomicInteger()
    }
}
