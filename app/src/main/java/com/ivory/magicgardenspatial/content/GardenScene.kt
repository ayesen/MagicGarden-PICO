package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.TomatoClockFactory
import com.ivory.magicgardenspatial.content.assets.TomatoClockInstance
import kotlinx.coroutines.CancellationException
import com.ivory.magicgardenspatial.content.assets.TodoTreeFactory
import com.ivory.magicgardenspatial.content.assets.TodoTreeInstance
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import java.util.UUID
import kotlin.math.abs
import com.ivory.magicgardenspatial.ui.todo.TodoProjectionProfile
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import com.ivory.magicgardenspatial.ui.designsystem.ProjectionProfile

internal class GardenScene {
    private var owner: Entity?=null
    private var factory: FlowerpotVisualFactory?=null
    private var content: SpatialViewContent?=null
    private val instances=linkedMapOf<String,PotInstance>()
    private val applied=mutableMapOf<String,FlowerpotData>()
    private var halfExtent: Vector3?=null
    private var tree: TodoTreeInstance?=null
    private var appliedTree: TodoTreeData?=null
    private var treePlacementAttempted=false
    private var clock: TomatoClockInstance?=null
    private var loadingMarker: Entity?=null
    private val panelRoots=mutableSetOf<Entity>()
    private var todoPanel: Entity?=null
    private var todoProfile: TodoProjectionProfile?=null
    private var todoPanelScale=1f
    private var todoPanelVisible=false
    private var previousTodoFit: PanelFit?=null
    private var previousTreeRayProbe: String?=null
    private var timerPanel: Entity?=null
    private var timerPanelVisible: Boolean?=null
    private var projection: ProjectionProfile?=null
    private var projectionScale=1f
    private var projectionRequested=false
    private var previousPanelFit: PanelFit?=null
    private var projectionDiagnosticPending=true
    private var appliedClock: TomatoClockData?=null
    private var clockPlacementAttempted=false
    fun create(content: SpatialViewContent) {
        check(owner==null)
        this.content=content
        owner=Entity().apply { setName("GardenPlacementOwner"); content.addEntity(this) }
        factory=FlowerpotFactory()
        Log.i(GARDEN_TAG,"MULTI_SCENE_READY owner=${owner?.id}")
    }
    fun reconcile(pots: List<FlowerpotData>,draggingId: String?,clockData: TomatoClockData?=null, treeData: TodoTreeData?=null) {
        val parent=owner ?: return
        val ids=pots.map { it.id }.toSet()
        instances.keys.filterNot { it in ids }.forEach { id ->
            instances.remove(id)?.destroy(); applied.remove(id)
            Log.i(GARDEN_TAG,"POT_REMOVED id=$id count=${instances.size}")
        }
        pots.forEach { data ->
            val instance=instances[data.id] ?: checkNotNull(factory).create(data).also {
                parent.addChild(it.root); instances[data.id]=it
                Log.i(GARDEN_TAG,"POT_CREATED id=${data.id} entity=${it.root.id} transform=${data.transform} bounds=${it.visualBounds(parent)}")
            }
            // Selection/status recomposition must not reset a live dragged transform.
            if(data.id!=draggingId && applied[data.id]!=data) { instance.apply(data); applied[data.id]=data }
        }
        if (treeData != null && treeData.id == tree?.id && treeData.id != draggingId && treeData != appliedTree) {
            tree?.root?.applyTransform(treeData.transform); appliedTree = treeData
        }
        if (clockData != null && clockData.id == clock?.id && clockData.id != draggingId && clockData != appliedClock) {
            clock?.root?.applyTransform(clockData.transform)
            appliedClock = clockData
        }
    }
    suspend fun loadTodoTree(loader: AssetModelLoader, data: TodoTreeData) {
        if(tree != null) return
        val parent = owner ?: return
        val started = android.os.SystemClock.elapsedRealtime()
        val instance = TodoTreeFactory(loader).create(data, parent)
        if(owner !== parent) { instance.destroy(); throw CancellationException("Scene disposed") }
        tree = instance; appliedTree = data
        Log.i(GARDEN_TAG,"TODO_TREE_LOAD_COMPLETE id=${data.id} durationMs=${android.os.SystemClock.elapsedRealtime()-started}")
    }
    fun placeTreeIfNeeded(onPlaced: (String, PotTransform)->Unit, onUnavailable: ()->Unit) {
        val instance=tree ?: return
        if(halfExtent==null || treePlacementAttempted) return
        treePlacementAttempted=true
        val pose=findPlacement(instance, instances.values.toList()+listOfNotNull(clock?.takeIf { it.root.enabled }))
        if(pose!=null) { treePlacementAttempted=true; instance.root.enabled=true; onPlaced(instance.id,pose) }
        else { instance.root.enabled=false; onUnavailable() }
    }
    fun showLoadingMarker(data: TomatoClockData) {
        val parent=owner ?: return
        if(loadingMarker!=null) return
        val material=com.pico.spatial.core.ecs.resource.UnlitMaterial.create().apply {
            setBaseColor(com.pico.spatial.core.math.Color4(0.91f,0.55f,0.43f,1f))
        }
        loadingMarker=com.pico.spatial.core.ecs.ModelEntity(
            com.pico.spatial.core.ecs.resource.MeshResource.createSphere(0.035f),material).apply {
            setName("TomatoLoadingMarker"); applyTransform(data.transform); parent.addChild(this)
        }
        com.ivory.magicgardenspatial.platform.StartupTrace.mark("PLACEHOLDER_CREATED")
    }
    suspend fun loadTomatoClock(loader: AssetModelLoader, data: TomatoClockData) {
        val parent = owner ?: return
        val instance = TomatoClockFactory(loader).create(data, parent)
        if (owner !== parent) { instance.destroy(); throw CancellationException("Scene disposed while loading model") }
        clock = instance
        appliedClock = data
        loadingMarker?.destroy(); loadingMarker=null
    }
    fun placeClockIfNeeded(onPlaced: (String, PotTransform) -> Unit, onUnavailable: () -> Unit) {
        val instance = clock ?: return
        if (halfExtent == null || clockPlacementAttempted) return
        clockPlacementAttempted = true
        val transform = findPlacement(instance, instances.values.toList())
        if (transform != null) {
            Log.i(GARDEN_TAG, "TOMATO_PLACED id=${instance.id} transform=$transform bounds=${instance.visualBounds(owner)}")
            onPlaced(instance.id, transform)
        } else {
            instance.root.enabled = false
            onUnavailable()
        }
    }
    fun registerPanel(panel: Entity?) { panel?.let { panelRoots.add(it) } }
    fun attachTodoPanel(panel: Entity?, visible: Boolean, panelScale: Float, profile: TodoProjectionProfile) {
        val instance=tree ?: return
        panel ?: return
        registerPanel(panel)
        if(todoPanel !== panel) {
            todoPanel?.enabled=false
            todoPanel=panel; instance.root.addChild(panel); panel.setName("TodoTaskPanel")
            previousTodoFit=null
            Log.i(GARDEN_TAG,"TODO_PANEL_ATTACHED id=${profile.attachmentId} tree=${instance.id}")
        }
        todoProfile=profile; todoPanelScale=panelScale; todoPanelVisible=visible
        refreshTodoPanel()
    }
    private fun refreshTodoPanel() {
        val instance=tree ?: return
        val panel=todoPanel ?: return
        val parent=owner ?: return
        val half=halfExtent ?: run { panel.enabled=false; return }
        val profile=todoProfile ?: return
        val bounds=instance.visualBounds(instance.root)
        val top=bounds.max.y
        val origin=instance.root.convertPositionTo(Vector3.ZERO,parent)
        val right=instance.root.convertPositionTo(Vector3(1f,0f,0f),parent)-origin
        val up=instance.root.convertPositionTo(Vector3(0f,1f,0f),parent)-origin
        val anchor=instance.root.convertPositionTo(Vector3(0f,top+GardenProjection.PlantGapMeters,0f),parent)
        fun point(v: Vector3)=PanelPoint(v.x,v.y,v.z)
        val fit=PanelPlacement.fit(point(anchor),point(right),point(up),profile.widthMeters,profile.heightMeters,point(half))
        if(fit!=null) {
            panel.transform().setPosition(parent.convertPositionTo(Vector3(fit.anchor.x,fit.anchor.y,fit.anchor.z),instance.root))
                .setScaleVector(Vector3(todoPanelScale*fit.scale,todoPanelScale*fit.scale,todoPanelScale*fit.scale))
            if(previousTodoFit!=fit) {
                Log.i(GARDEN_TAG,"TODO_PANEL_FIT id=${profile.attachmentId} scale=${fit.scale} widthMeters=${profile.widthMeters*fit.scale} inside=true")
                previousTodoFit=fit
            }
        }
        panel.enabled=todoPanelVisible && instance.root.enabled && fit!=null
    }
    fun attachTimerPanel(panel: Entity?, visible: Boolean, panelScale: Float, profile: ProjectionProfile) {
        val instance=clock ?: return
        panel ?: return
        registerPanel(panel)
        if (timerPanel !== panel) {
            // Size-specific SDK attachments can be cached; only the current mode may render or receive input.
            timerPanel?.enabled=false
            timerPanel=panel
            instance.root.addChild(panel)
            panel.setName("TomatoTimerPanel")
            previousPanelFit=null
            Log.i(GARDEN_TAG,"P0_INPUT_PANEL localId="+panel.id+" uuid="+panel.getUUID()+" host="+profile.attachmentId)
            Log.i(GARDEN_TAG,"TIMER_PANEL_ATTACHED clock=${instance.id} panel=${panel.id}")
        }
        require(panelScale.isFinite() && panelScale>0f)
        projection=profile; projectionScale=panelScale; projectionRequested=visible
        refreshTimerPanel()
    }
    /** Called after every live drag transform as well as every declarative panel update. */
    fun refreshTimerPanel() {
        refreshTodoPanel()
        val instance=clock ?: return
        val panel=timerPanel ?: return
        val parent=owner ?: return
        val half=halfExtent ?: run { panel.enabled=false; return }
        val profile=projection ?: return
        fun point(v: Vector3)=PanelPoint(v.x,v.y,v.z)
        fun vector(p: PanelPoint)=Vector3(p.x,p.y,p.z)
        val origin=instance.root.convertPositionTo(Vector3.ZERO,parent)
        val right=instance.root.convertPositionTo(Vector3(1f,0f,0f),parent)-origin
        val up=instance.root.convertPositionTo(Vector3(0f,1f,0f),parent)-origin
        val top=instance.visualBounds(instance.root).max.y
        val anchor=instance.root.convertPositionTo(Vector3(0f,top+GardenProjection.PlantGapMeters,0f),parent)
        if(projectionDiagnosticPending) {
            for(candidate in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
                val preview=PanelPlacement.fit(point(anchor),point(right),point(up),candidate.widthMeters,candidate.heightMeters,point(half))
                Log.i(GARDEN_TAG,"TIMER_PANEL_LAYOUT previewOnly=true targetWidth=${candidate.widthMeters} "+
                    "fit=${preview?.scale} widthLocalMeters=${preview?.let { candidate.widthMeters*it.scale }} inside=${preview!=null} corners=${preview?.corners}")
            }
            projectionDiagnosticPending=false
        }
        val fit=PanelPlacement.fit(point(anchor),point(right),point(up),profile.widthMeters,profile.heightMeters,point(half))
        if(fit!=null) {
            panel.transform().setPosition(parent.convertPositionTo(vector(fit.anchor),instance.root))
                .setScaleVector(Vector3(projectionScale*fit.scale,projectionScale*fit.scale,projectionScale*fit.scale))
            if(previousPanelFit!=fit) {
                Log.i(GARDEN_TAG,"TIMER_PANEL_FIT targetWidth=${profile.widthMeters} widthLocalMeters=${profile.widthMeters*fit.scale} "+
                    "heightLocalMeters=${profile.heightMeters*fit.scale} fit=${fit.scale} inside=true corners=${fit.corners}")
                previousPanelFit=fit
            }
        } else if(projectionRequested) Log.w(GARDEN_TAG,"TIMER_PANEL_NO_FIT anchor=$anchor half=$half")
        panel.enabled=projectionRequested && instance.root.enabled && fit!=null
        if(timerPanelVisible!=panel.enabled) {
            timerPanelVisible=panel.enabled
            Log.i(GARDEN_TAG,"TIMER_PANEL_VISIBILITY visible=${panel.enabled} clock=${instance.id}")
        }
    }
    private fun isPanelHit(hit: Entity?): Boolean {
        var node = hit
        while (node != null) {
            if (node in panelRoots) return true
            node = node.getParent()
        }
        return false
    }
    /** Diagnostic evidence only: never bypass a UI hit to force a model click. */
    fun diagnoseTodoClickRoute(expanded: Boolean, force: Boolean = false) {
        val instance=tree ?: return
        val parent=owner ?: return
        val half=halfExtent ?: return
        val scene=parent.scene ?: return
        val bounds=instance.visualBounds(parent)
        val key="$expanded:$bounds:${todoPanel?.enabled}"
        if(!force && previousTreeRayProbe==key) return
        previousTreeRayProbe=key
        for(fraction in listOf(0.12f,0.5f,0.8f)) {
            val hits=scene.rayCast(Vector3(bounds.center.x,bounds.min.y+bounds.size.y*fraction,half.z+0.02f),
                Vector3(0f,0f,-1f),half.z*2+0.1f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),parent).results
            Log.i(GARDEN_TAG,"TREE_CLICK_RAY expanded=$expanded heightFraction=$fraction treeHit=${hits.any { it.entity==instance.root }} "+
                "panelHits=${hits.count { isPanelHit(it.entity) }} hits=${hits.map { it.entity.getName()+":"+it.distance }}")
        }
    }
    fun diagnoseClockBoundary() {
        val instance=clock ?: return
        val parent=owner ?: return
        val half=halfExtent ?: return
        val physics=parent.scene ?: return
        val bounds=instance.visualBounds(parent)
        Log.i(GARDEN_TAG,"P0_BOUNDARY visual="+bounds+" volumeHalf="+half+" root="+instance.root.transform().position)
        for(z in listOf(half.z+0.02f,half.z,half.z-0.004f)) {
            val hits=physics.rayCast(Vector3(bounds.center.x,bounds.center.y,z),Vector3(0f,0f,-1f),half.z*2+0.1f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),parent).results
            Log.i(GARDEN_TAG,"P0_BOUNDARY_RAY originZ="+z+" hits="+hits.map { it.entity.getName()+":"+it.distance }+
                " clockHit="+hits.any { it.entity==instance.root })
        }
    }
    fun diagnoseTarget(hit: Entity?, purpose: String): Boolean {
        val target=resolve(hit)
        Log.i(GARDEN_TAG,"P0_INPUT_TARGET purpose="+purpose+" hit="+hit?.id+
            " uuid="+hit?.getUUID()+" name="+hit?.getName()+" enabled="+hit?.enabled+
            " resolved="+target?.id+" kind="+target?.type+" panel="+isPanelHit(hit))
        return if(purpose=="tap") target?.type==SpatialObjectType.TOMATO_CLOCK || target?.type==SpatialObjectType.TODO_TREE else target!=null
    }
    fun isTomatoHit(hit: Entity?) = resolve(hit)?.type == SpatialObjectType.TOMATO_CLOCK
    fun resolve(hit: Entity?): SpatialObjectInstance? {
        if (isPanelHit(hit)) return null
        var node=hit
        while(node!=null) {
            instances.values.firstOrNull { it.root==node }?.let { return it }
            tree?.takeIf { it.root == node && it.root.enabled }?.let { return it }
            clock?.takeIf { it.root == node && it.root.enabled }?.let { return it }
            node=node.getParent()
        }
        return null
    }
    fun get(id: String): SpatialObjectInstance? = instances[id] ?: clock?.takeIf { it.id == id } ?: tree?.takeIf { it.id == id }
    fun measureRegion(content: SpatialViewContent) {
        val parent=owner ?: return
        val corner=content.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,parent)
        val half=Vector3(abs(corner.x),abs(corner.y),abs(corner.z))
        if(half.x<=0f || half.y<=0f || half.z<=0f || half==halfExtent) return
        halfExtent=half
        Log.i(GARDEN_TAG,"REGION_READY halfExtentMeters=$half count=${instances.size}")
    }
    fun parentDelta(pixels: Vector3): Vector3? {
        val parent=owner ?: return null
        val converter=content ?: return null
        // Verified pixels -> parent meters conversion; translated origins cancel.
        return converter.convertPosition(pixels,ViewCoordinateSpace.Global,parent)-
            converter.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Global,parent)
    }
    fun constrain(instance: SpatialObjectInstance,delta: Vector3): Vector3? {
        val parent=owner ?: return null
        val half=halfExtent ?: return null
        val b=instance.visualBounds(parent)
        if(b.isEmpty()) return null
        val low=Vector3(-half.x,-half.y,-half.z)-b.min
        val high=Vector3(half.x,half.y-CONTROL_CLEARANCE_METERS,half.z)-b.max
        if(low.x>high.x || low.y>high.y || low.z>high.z) {
            Log.w(GARDEN_TAG,"POT_NO_FIT id=${instance.id} bounds=$b half=$half"); return null
        }
        return Vector3(delta.x.coerceIn(low.x,high.x),delta.y.coerceIn(low.y,high.y),delta.z.coerceIn(low.z,high.z))
    }
    fun findFreeTransform(): PotTransform? {
        val parent = owner ?: return null
        if (halfExtent == null || instances.size >= LayoutValidation.MAX_POTS) return null
        val probe = checkNotNull(factory).create(FlowerpotData(UUID.randomUUID().toString()))
        parent.addChild(probe.root)
        return try {
            findPlacement(probe, instances.values.toList() + listOfNotNull(clock?.takeIf { it.root.enabled }, tree?.takeIf { it.root.enabled }))
        } finally { probe.destroy() }
    }
    private fun findPlacement(target: SpatialObjectInstance, neighbors: List<SpatialObjectInstance>): PotTransform? {
        val parent = owner ?: return null
        val half = halfExtent ?: return null
        val original = target.root.transform().position
        val bounds = neighbors.map { it.visualBounds(parent) }
        for (y in listOf(0f,-0.25f,0.25f)) for (z in listOf(0f,0.25f,-0.25f)) for (x in listOf(0f,-0.25f,0.25f)) {
            target.root.transform().setPosition(Vector3(x,y,z))
            val b = target.visualBounds(parent)
            if (b.isEmpty() || b.min.x < -half.x || b.max.x > half.x || b.min.y < -half.y ||
                b.max.y > half.y-CONTROL_CLEARANCE_METERS || b.min.z < -half.z || b.max.z > half.z) continue
            if (bounds.none { n -> b.min.x < n.max.x+GAP && b.max.x > n.min.x-GAP &&
                b.min.y < n.max.y+GAP && b.max.y > n.min.y-GAP && b.min.z < n.max.z+GAP && b.max.z > n.min.z-GAP }) {
                return target.snapshotObject().transform
            }
        }
        target.root.transform().setPosition(original)
        return null
    }
    fun destroy() {
        owner?.destroy(); instances.clear(); applied.clear(); tree=null; appliedTree=null; treePlacementAttempted=false; panelRoots.clear(); todoPanel=null; todoProfile=null; previousTodoFit=null; previousTreeRayProbe=null
        loadingMarker=null; timerPanel=null; timerPanelVisible=null; projection=null; previousPanelFit=null; projectionDiagnosticPending=true; projectionRequested=false; factory?.close(); factory=null; owner=null; content=null; halfExtent=null; clock=null; appliedClock=null; clockPlacementAttempted=false
        Log.i(GARDEN_TAG,"MULTI_SCENE_DESTROYED")
    }
    companion object {
        private const val GAP=0.01f
        // Leave room for the compact in-page control region at the top.
        private const val CONTROL_CLEARANCE_METERS=0.12f
    }
}
