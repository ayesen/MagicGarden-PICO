package com.ivory.magicgardenspatial.ui.roomgarden

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomPlaneSession
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.content.roomgarden.IvyAndroidInputObserver
import com.ivory.magicgardenspatial.ui.roomgarden.components.IvyPlantingToolbar
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.ui.roomgarden.components.SurfacePlacementPanel
import com.ivory.magicgardenspatial.content.PotDragHandler
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.timer.*
import com.ivory.magicgardenspatial.ui.todo.*
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.designsystem.EnchantedPanel
import com.ivory.magicgardenspatial.ui.designsystem.GardenPalette
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.*
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import kotlinx.coroutines.*

@Composable
internal fun RoomGardenScreen() {
    val context=LocalContext.current
    val application=context.applicationContext as SpatialApplication
    val navigation=application.roomGarden
    val layoutStore=application.roomLayout
    val layoutState by layoutStore.state.collectAsState()
    val state by navigation.state.collectAsState()
    val navigator=LocalSpatialNavigator.current
    val scope=rememberCoroutineScope()
    val placement=remember { SurfacePlacementController() }
    val surfaceState by placement.state.collectAsState()
    val planeSession=remember { RoomPlaneSession(placement,
        diagnosticsEnabled=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0) }
    val ivy=remember { RoomIvySession(planeSession,context.applicationContext) }
    val ivyState by ivy.state.collectAsState()
    LaunchedEffect(surfaceState.debug) { ivy.setGuideOverlay(surfaceState.debug) }
    val scene=remember { RoomGardenScene(listOf(planeSession,ivy)) }
    val snapRelease=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val drag=remember(scene,layoutStore) { PotDragHandler(scene,select={},changed={ snapshot ->
        val snapped=if(snapRelease.get()) scene.footprint(snapshot.id)?.let { placement.snapReleased(snapshot,it) } else null
        val pose=snapped?.objectPose ?: snapshot
        scene.place(pose)
        layoutStore.enqueue(pose)
    }) }
    val gate=remember { TomatoTapGate() }
    var panels by remember { mutableStateOf(RoomPlantPanels()) }
    val todoController=remember(application.todoTasks) { TodoPanelController(application.todoTasks) }
    val timer by application.pomodoro.state.collectAsState()
    val motion=rememberPanelMotion(PanelMotionPolicy.desired(panels.timerExpanded,timer?.phase))
    var sceneReady by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    val density=LocalDensity.current
    val converter=LocalPhysicalLengthConverter.current
    val scale=RoomGardenSpec.ControlsWidthMeters / converter.dpToLength(640.dp,LengthUnit.Meters)
    val view=LocalView.current
    DisposableEffect(view,ivy) {
        val remove=IvyAndroidInputObserver.install(view.context,ivy)
        onDispose { remove() }
    }
    val loadingJob=remember { java.util.concurrent.atomic.AtomicReference<Job?>() }
    LaunchedEffect(layoutStore) { layoutStore.initialize() }
    LaunchedEffect(application.todoTasks) { application.todoTasks.initialize() }
    LaunchedEffect(sceneReady,layoutState.layout?.clock?.id) {
        if(!sceneReady || layoutState.layout==null) return@LaunchedEffect
        // A prior Stage may have queued its final release during lifecycle disposal.
        layoutStore.flush()
        val layout=layoutStore.state.value.layout ?: return@LaunchedEffect
        val job=currentCoroutineContext().job
        loadingJob.set(job)
        try {
            withFrameNanos { }
            scene.loadPlants(AssetModelLoader(context),layout)
            loaded=true
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            android.util.Log.e("MagicGardenRoom","ROOM_MODEL_LOAD_FAILED",e)
            loadError="Plants could not load. Return to Workspace and enter again to retry."
        } finally { loadingJob.compareAndSet(job,null) }
    }
    LaunchedEffect(loaded,panels) {
        if(loaded) { repeat(3) { withFrameNanos { } }; delay(300); scene.diagnoseRays() }
    }
    // Avoid native plane-mesh work competing with the existing optimized GLB worker.
    LaunchedEffect(loaded) { if(loaded) planeSession.start() }
    DisposableEffect(scene,navigation) {
        val token=navigation.sceneAttached()
        onDispose {
            gate.cancel(); drag.release("ROOM_SCENE_DISPOSED")
            try { scene.close() } finally { navigation.sceneDisposed(token) }
        }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            ivy.diagnosticLifecycle("activity_$event")
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                ivy.exit()
                gate.cancel(); drag.release("ROOM_LIFECYCLE_CANCEL event=$event")
                planeSession.stop()
            }
            if(event==Lifecycle.Event.ON_RESUME && sceneReady && loaded) planeSession.start()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    SpatialView(modifier=Modifier.fillMaxSize()
        .pointerInput(scene) {
            try { awaitPointerEventScope {
                while(true) {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if(ivy.drawing.planting && event.changes.any { it.pressed!=it.previousPressed }) {
                        ivy.diagnosticCompose(event.type.toString(),event.changes.joinToString { "${it.id.value}:${it.previousPressed}->${it.pressed}:${it.type}" })
                    }
                    if(event.changes.any { it.pressed && !it.previousPressed }) {
                        if(!ivy.drawing.planting && event.changes.count { it.pressed }==1) gate.begin() else gate.cancel()
                    }
                }
            } } finally { ivy.diagnosticLifecycle("pressObserverScopeFinished") }
        }
        .pointerInput(scene) {
            try {
                detectSpatialPointerEvent(context,targetedToEntity=TargetEntity.any()) { events ->
                    if(!ivy.drawing.planting) false else {
                        for(info in events) if(info.kind==InteractionKind.RayBasedPinch) {
                            ivy.nativeEvent(info.pointerId.value,planeSession.wallId(info.targetedEntity),
                                scene.tapPoint(info.position3D)?.let(ivy::scenePointToStage),info.pressed,info.isDownEvent(),info.uptimeMillis,info.isUpEvent(),
                                targetMissing=info.targetedEntity==null)
                        }
                        // Observe the native stream. Do not alter SDK pointer consumption/capture state.
                        false
                    }
                }
            } finally {
                ivy.diagnosticLifecycle("spatialPointerScopeFinished")
                if(ivy.drawing.planting) ivy.exit()
            }
        }
        .pointerInput(scene) {
            detectSpatialTapGesture(context,targetedToEntity=TargetEntity.any {
                !ivy.drawing.planting && (scene.resolve(it)!=null || (placement.state.value.plant!=null && planeSession.hitId(it)!=null))
            }) { value ->
                val plane=planeSession.hitId(value.targetEntity)
                if(plane!=null && placement.state.value.plant!=null && gate.acceptTap()) {
                    scene.tapPoint(value.position)?.let { placement.previewAt(plane,it) }
                } else scene.resolve(value.targetEntity)?.let {
                    panels=panels.tap(it.type,gate)
                    android.util.Log.i("MagicGardenRoom","ROOM_PLANT_TAP type=${it.type} panels=$panels")
                }
            }
        }
        .pointerInput(scene) {
            try {
                detectSpatialDragGesture(context,targetedToEntity=TargetEntity.any { !ivy.drawing.planting && scene.resolve(it)!=null },
                    onDragStart={ _,value -> placement.cancel(); gate.dragRecognized(); drag.start(value.targetEntity) },
                    onDragEnd={
                        snapRelease.set(true)
                        try { drag.release("ROOM_DRAG_END") } finally { snapRelease.set(false) }
                    },
                    onDragCancel={ gate.cancel(); drag.release("ROOM_DRAG_CANCEL") }) {
                    drag.drag(it.dragAmount,it.targetEntity)
                }
            } finally { gate.cancel(); drag.release("ROOM_INPUT_SCOPE_CANCELLED") }
        },attachments={
        AttachmentPanel("room-ivy-tools-760x160",
            size=with(density) { IntSize(760.dp.roundToPx(),160.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            PicoTheme {
                IvyPlantingToolbar(ivyState,loaded,
                    onEnter={gate.cancel(); drag.release("IVY_PLANTING_BEGIN"); placement.cancel(); ivy.enter()},
                    onExit={ivy.exit(); gate.cancel()})
            }
        }
        AttachmentPanel("room-surface-controls-760x400",
            size=with(density) { IntSize(760.dp.roundToPx(),400.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            PicoTheme {
                SurfacePlacementPanel(surfaceState,loaded,
                    onPotato={
                        if(ivy.drawing.planting) ivy.exit()
                        drag.release("PLACEMENT_BEGIN"); gate.cancel(); panels=RoomPlantPanels()
                        scene.plant(SpatialObjectType.TOMATO_CLOCK)?.let { plant ->
                            scene.footprint(plant.id)?.let { placement.begin(plant.snapshotObject(),it) }
                        }
                    },onTree={
                        if(ivy.drawing.planting) ivy.exit()
                        drag.release("PLACEMENT_BEGIN"); gate.cancel(); panels=RoomPlantPanels()
                        scene.plant(SpatialObjectType.TODO_TREE)?.let { plant ->
                            scene.footprint(plant.id)?.let { placement.begin(plant.snapshotObject(),it) }
                        }
                    },onConfirm={
                        gate.cancel(); drag.release("PLACEMENT_CONFIRM")
                        placement.confirm()?.let {
                            scene.place(it.objectPose); layoutStore.enqueue(it.objectPose)
                            android.util.Log.i("MagicGardenSurface","PLACEMENT_CONFIRMED plane=${it.detectedPlaneId} pose=${it.objectPose}")
                        }
                    },onCancel={placement.cancel()},onDebug={placement.debug()},
                    onRetry={planeSession.stop(); planeSession.start()})
            }
        }
        AttachmentPanel(RoomGardenSpec.ControlsId,
            size=with(density) { IntSize(640.dp.roundToPx(),200.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            PicoTheme {
                EnchantedPanel(Modifier.fillMaxSize(),GardenPalette.SageGreen) {
                    Column(Modifier.fillMaxSize().padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally,
                        verticalArrangement=Arrangement.SpaceEvenly) {
                        Text("Room Garden",color=GardenPalette.Parchment)
                        Button(onClick={
                            ivy.exit()
                            loadingJob.getAndSet(null)?.cancel()
                            gate.cancel(); drag.release("ROOM_EXIT")
                            scope.launch { layoutStore.flush(); exitRoomGarden(navigation,navigator) }
                        },enabled=!state.busy,
                            size=ButtonDefaults.buttonSize(width=420.dp,height=72.dp)) { Text("Back to Workspace") }
                        state.error?.let { Text(it,color=GardenPalette.TomatoCoral) }
                        (loadError ?: layoutState.error)?.let { Text(it,color=GardenPalette.TomatoCoral) }
                        if(!loaded && loadError==null && layoutState.error==null) Text("Loading garden plants…")
                    }
                }
            }
        }
        for(host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
            val surface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
            AttachmentPanel(roomAttachmentId(host.attachmentId),
                size=with(density) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) },
                alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                PicoTheme {
                    Box(Modifier.fillMaxSize().semantics { contentDescription="Room Pomodoro panel" }) {
                    TimerPanelBinding(application.pomodoro,host==GardenProjection.Expanded,
                        onCollapse={panels=panels.copy(timerExpanded=false)},motion=motion.progress,
                        interactive=motion.interactive,
                        activeHost=loaded && !ivyState.planting && !panels.todoExpanded && motion.surface==surface,
                        onExpand={panels=RoomPlantPanels(timerExpanded=true)})
                    }
                }
            }
        }
        for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            AttachmentPanel(roomAttachmentId(host.attachmentId),
                size=with(density) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) },
                alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                PicoTheme {
                    Box(Modifier.fillMaxSize().semantics { contentDescription="Room To-Do Tree panel" }) {
                    TodoPanelBinding(todoController,host==TodoProjection.Expanded,
                        activeHost=loaded && !ivyState.planting && !panels.timerExpanded && motion.surface!=PanelSurface.Expanded &&
                            (host==TodoProjection.Expanded)==panels.todoExpanded,
                        onCollapse={panels=panels.copy(todoExpanded=false)},
                        onExpand={panels=RoomPlantPanels(todoExpanded=true)})
                    }
                }
            }
        }
    },initial={content,attachments ->
        scene.create(content,checkNotNull(attachments.entity(RoomGardenSpec.ControlsId)),scale)
        attachments.entity("room-ivy-tools-760x160")?.let {
            scene.registerPanel(it)
            it.components[com.pico.spatial.core.ecs.TransformComponent::class.java]?.apply {
                setPosition(com.pico.spatial.core.math.Vector3(-0.8f,1.6f,-1.65f))
                val toolbarScale=0.64f/converter.dpToLength(760.dp,LengthUnit.Meters)
                setScaleVector(com.pico.spatial.core.math.Vector3(toolbarScale,toolbarScale,toolbarScale))
            }
            it.enabled=true
        }
        attachments.entity("room-surface-controls-760x400")?.let {
            scene.registerPanel(it)
            // Independent native canvas: existing return/timer/task attachment IDs stay unchanged.
            it.components[com.pico.spatial.core.ecs.TransformComponent::class.java]?.apply {
                setPosition(com.pico.spatial.core.math.Vector3(0f,0.3f,-1.3f))
                val panelScale=0.64f/converter.dpToLength(760.dp,LengthUnit.Meters)
                setScaleVector(com.pico.spatial.core.math.Vector3(panelScale,panelScale,panelScale))
            }
            it.enabled=true
        }
        (listOf(GardenProjection.Expanded.attachmentId,GardenProjection.Compact.attachmentId)+
            listOf(TodoProjection.Expanded.attachmentId,TodoProjection.Compact.attachmentId)).forEach {
            scene.registerPanel(attachments.entity(roomAttachmentId(it)))
        }
        sceneReady=true
    },update={_,attachments ->
        planeSession.render(surfaceState)
        for(host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
            val surface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
            scene.bindPanel(SpatialObjectType.TOMATO_CLOCK,attachments.entity(roomAttachmentId(host.attachmentId)),
                loaded && !ivyState.planting && !panels.todoExpanded && motion.surface==surface,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
        for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            scene.bindPanel(SpatialObjectType.TODO_TREE,attachments.entity(roomAttachmentId(host.attachmentId)),
                loaded && !ivyState.planting && !panels.timerExpanded && motion.surface!=PanelSurface.Expanded &&
                    (host==TodoProjection.Expanded)==panels.todoExpanded,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
    })
}
