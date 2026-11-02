package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.PicoTheme
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import com.pico.spatial.core.ecs.AttachmentPanelComponent
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.LengthUnit
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.timer.*
import com.ivory.magicgardenspatial.ui.todo.*
import com.ivory.magicgardenspatial.ui.roomgarden.rememberEnterGarden
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.ivory.magicgardenspatial.platform.StartupTrace
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.ivory.magicgardenspatial.ui.garden.*
import com.ivory.magicgardenspatial.ui.garden.components.GardenControls
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture

@Composable
fun HomeVolume() {
    Box(Modifier.fillMaxSize().drawWithContent { drawContent(); StartupTrace.once("FIRST_UI_DRAW_SUBMITTED") }) { GardenScreen() }
}

@Composable
internal fun GardenContent(state: GardenUiState,onEvent: (GardenEvent)->Unit) {
    if (state.loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(state.message, color = PicoTheme.colorScheme.labelPrimary)
        }
        return
    }
    val context=LocalContext.current
    val roomNavigation=(context.applicationContext as SpatialApplication).roomGarden
    val roomState by roomNavigation.state.collectAsState()
    val enterGarden=rememberEnterGarden(roomNavigation)
    val timerRuntime = (context.applicationContext as SpatialApplication).pomodoro
    val todoStore=(context.applicationContext as SpatialApplication).todoTasks
    val todoController=remember(todoStore) { TodoPanelController(todoStore) }
    LaunchedEffect(todoStore) { todoStore.initialize() }
    var todoExpanded by rememberSaveable { mutableStateOf(false) }
    val todoProjection=TodoProjection.profile(todoExpanded)
    val todoScale=todoProjection.widthMeters / LocalPhysicalLengthConverter.current.dpToLength(todoProjection.widthDp.dp,LengthUnit.Meters)
    val timerSnapshot by timerRuntime.state.collectAsState()
    var timerExpanded by rememberSaveable { mutableStateOf(false) }
    val tapGate = remember { TomatoTapGate() }
    val desiredSurface=PanelMotionPolicy.desired(timerExpanded,timerSnapshot?.phase)
    val panelMotion=rememberPanelMotion(desiredSurface)
    val projection = GardenProjection.profile(panelMotion.surface==PanelSurface.Expanded)
    val panelScale = projection.widthMeters / LocalPhysicalLengthConverter.current.dpToLength(projection.widthDp.dp, LengthUnit.Meters)
    val panelDensity = LocalDensity.current
    val view=LocalView.current
    val currentEvent by rememberUpdatedState(onEvent)
    val currentState by rememberUpdatedState(state)
    val scene=remember { GardenScene() }
    val drag=remember(scene) { PotDragHandler(scene,
        select={ currentEvent(GardenEvent.Select(it)) },
        changed={ value -> currentEvent(when(value.type) {
            SpatialObjectType.FLOWERPOT -> GardenEvent.Move(value.id,value.transform)
            SpatialObjectType.TODO_TREE -> GardenEvent.MoveTodoTree(value.id,value.transform)
            SpatialObjectType.TOMATO_CLOCK -> GardenEvent.MoveTomatoClock(value.id,value.transform)
        }) },
    ) }
    var ready by remember { mutableStateOf(false) }
    var sceneReady by remember { mutableStateOf(false) }
    var modelLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(sceneReady,state.tomatoClock?.id) {
        if(!sceneReady) return@LaunchedEffect
        val data=currentState.tomatoClock
        if(data!=null) {
        // Give the marker/initial scene a frame before beginning model work.
        withFrameNanos { }
        StartupTrace.mark("MODEL_BACKGROUND_TASK_BEGIN")
        try {
            scene.loadTomatoClock(AssetModelLoader(context),data)
            modelLoaded=true
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) {
            Log.e(GARDEN_TAG,"TOMATO_LOAD_FAILED",e)
            currentEvent(GardenEvent.AssetLoadFailed("Tomato clock could not load; flowerpots are still available."))
        }
        }
        currentState.todoTree?.let { tree ->
            try { scene.loadTodoTree(AssetModelLoader(context),tree) }
            catch(e: CancellationException) { throw e }
            catch(e: Exception) {
                Log.e(GARDEN_TAG,"TODO_TREE_LOAD_FAILED",e)
                currentEvent(GardenEvent.AssetLoadFailed("To-Do Tree could not load."))
            }
        }
        ready=true
    }
    LaunchedEffect(modelLoaded) {
        if(modelLoaded) {
            withFrameNanos { }
            scene.diagnoseClockBoundary()
        }
    }
    LaunchedEffect(ready,todoExpanded,state.todoTree?.transform) {
        if(ready) {
            // Native physics registration is asynchronous after model/attachment creation.
            repeat(3) { withFrameNanos { } }
            kotlinx.coroutines.delay(300L)
            scene.diagnoseTodoClickRoute(todoExpanded,force=true)
        }
    }
    Box(Modifier.fillMaxSize().drawWithContent {
        drawContent()
        if(sceneReady) StartupTrace.once("SCENE_FIRST_DRAW_SUBMITTED")
        if(sceneReady && !ready) StartupTrace.once("PLACEHOLDER_DRAW_SUBMITTED")
        if(modelLoaded) StartupTrace.once("TOMATO_FRAME_SUBMITTED")
    }) {
        SpatialView(
            modifier=Modifier.fillMaxSize()
                .onSizeChanged { Log.i(GARDEN_TAG,"VIEW_SIZE pixels=$it") }
                .pointerInput(scene) {
                    awaitPointerEventScope {
                        while(true) {
                            val event=awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed && !it.previousPressed }) {
                                if (event.changes.count { it.pressed } == 1) tapGate.begin() else tapGate.cancel()
                            }
                            Log.d(GARDEN_TAG,"POINTER type=${event.type} "+event.changes.joinToString {
                                "id=${it.id} pressed=${it.pressed} type=${it.type} pos=${it.position}"
                            })
                        }
                    }
                }
                .pointerInput(scene) {
                    detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { scene.diagnoseTarget(it,"tap") }) {
                        if (scene.resolve(it.targetEntity)?.type == SpatialObjectType.TODO_TREE) {
                            val next=TodoTreeTapPolicy.treeTap(todoExpanded,tapGate)
                            if(next!=todoExpanded) {
                                scene.resolve(it.targetEntity)?.let { target -> currentEvent(GardenEvent.Select(target.id)) }
                                todoExpanded=next
                                if(next) timerExpanded=false
                                Log.i(GARDEN_TAG,"TODO_TREE_CLICK expanded=$next")
                            }
                        } else if (scene.isTomatoHit(it.targetEntity) && tapGate.acceptTap()) {
                            scene.resolve(it.targetEntity)?.let { target -> currentEvent(GardenEvent.Select(target.id)) }
                            timerExpanded = !timerExpanded
                            if(timerExpanded) todoExpanded=false
                            Log.i(GARDEN_TAG,"TOMATO_UI_TOGGLE expanded=$timerExpanded target=${it.targetEntity?.id}")
                        }
                    }
                }
                .pointerInput(scene) {
                    Log.i(GARDEN_TAG,"MULTI_DRAG_HANDLER_READY")
                    try {
                        detectSpatialDragGesture(
                            context=context,
                            targetedToEntity=TargetEntity.any { scene.diagnoseTarget(it,"drag") },
                            onDragStart={ location,value ->
                                tapGate.dragRecognized()
                                drag.start(value.targetEntity)
                                Log.i(GARDEN_TAG,"DRAG_START locationPx=$location target=${value.targetEntity?.id} pot=${drag.activeId} kind=${value.interactionKind} pose=${value.inputDevicePose}")
                            },
                            onDragEnd={ drag.release("DRAG_END target=${it.targetEntity?.id}") },
                            onDragCancel={ tapGate.cancel(); drag.release("DRAG_CANCEL target=${it.targetEntity?.id}") },
                        ) { drag.drag(it.dragAmount,it.targetEntity) }
                    } finally { tapGate.cancel(); drag.release("INPUT_SCOPE_CANCELLED") }
                },
            attachments = {
                for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(host.attachmentId,size=size,alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        PicoTheme {
                            TodoPanelBinding(todoController,expanded=host==TodoProjection.Expanded,
                                activeHost=ready && !timerExpanded && panelMotion.surface!=PanelSurface.Expanded && (host==TodoProjection.Expanded)==todoExpanded,
                                onCollapse={todoExpanded=false},onExpand={todoExpanded=true;timerExpanded=false})
                        }
                    }
                }
                // Creation-time canvas sizes must not depend on the current expanded state.
                for (host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(host.attachmentId, size = size,
                        alignment = AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        PicoTheme {
                            val hostSurface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
                            TimerPanelBinding(timerRuntime,host==GardenProjection.Expanded,{ timerExpanded=false },
                                motion=if(panelMotion.surface==hostSurface) panelMotion.progress else 0f,
                                interactive=panelMotion.surface==hostSurface && panelMotion.interactive && !todoExpanded,
                                onExpand={ timerExpanded=true },
                                activeHost=panelMotion.surface==hostSurface && !todoExpanded)
                        }
                    }
                }
            },
            initial={ content,attachments ->
                listOf(GardenProjection.Expanded,GardenProjection.Compact).forEach {
                    attachments.entity(it.attachmentId)?.enabled=false
                }
                listOf(TodoProjection.Expanded,TodoProjection.Compact).forEach {
                    attachments.entity(it.attachmentId)?.enabled=false
                }
                (listOf(GardenProjection.Expanded.attachmentId,GardenProjection.Compact.attachmentId)+
                    listOf(TodoProjection.Expanded.attachmentId,TodoProjection.Compact.attachmentId)).forEach {
                    scene.registerPanel(attachments.entity(it))
                }
                StartupTrace.mark("SCENE_INITIAL_BEGIN")
                scene.create(content)
                scene.reconcile(currentState.pots,drag.activeId,currentState.tomatoClock,currentState.todoTree)
                currentState.tomatoClock?.let(scene::showLoadingMarker)
                scene.measureRegion(content)
                scene.attachTimerPanel(attachments.entity(projection.attachmentId), panelMotion.surface!=PanelSurface.Hidden && !todoExpanded, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(todoProjection.attachmentId),ready && !timerExpanded && panelMotion.surface!=PanelSurface.Expanded,todoScale,todoProjection)
                sceneReady=true
                StartupTrace.mark("SCENE_INITIAL_COMPLETE")
            },
            update={ content,attachments ->
                scene.reconcile(state.pots,drag.activeId,state.tomatoClock,state.todoTree)
                scene.measureRegion(content)
                scene.attachTimerPanel(attachments.entity(projection.attachmentId), panelMotion.surface!=PanelSurface.Hidden && !todoExpanded, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(todoProjection.attachmentId),ready && !timerExpanded && panelMotion.surface!=PanelSurface.Expanded,todoScale,todoProjection)
                if (state.treeNeedsPlacement && ready) scene.placeTreeIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTodoTree(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed("No room for To-Do Tree. Move a pot to make space.")) },
                )
                if (state.clockNeedsPlacement) scene.placeClockIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTomatoClock(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed("No room for tomato clock. Move a pot and restart.")) },
                )
            },
        )
        if(!ready && state.tomatoClock!=null) {
            Text("Loading tomato clock...",color=PicoTheme.colorScheme.labelPrimary,
                modifier=Modifier.align(Alignment.Center).padding(16.dp))
        }
        // spatial-ui: intentional-in-page-overlay actions within this volume, not detached window chrome.
        GardenControls(state,ready,
            onEnterGarden={ drag.release("ENTER_GARDEN_CANCEL"); currentEvent(GardenEvent.Save); enterGarden() },
            roomBusy=roomState.busy,roomError=roomState.error,
            onAdd={
                drag.release("ADD_CANCEL")
                scene.reconcile(currentState.pots,null,currentState.tomatoClock,currentState.todoTree)
                currentEvent(GardenEvent.Add(scene.findFreeTransform()))
            },
            onRemove={ drag.release("REMOVE_CANCEL"); currentEvent(GardenEvent.RemoveSelected) },
            modifier=Modifier.align(Alignment.TopCenter).padding(24.dp),
        )
    }
    DisposableEffect(scene) {
        onDispose { drag.release("SCENE_DISPOSED"); scene.destroy() }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                tapGate.cancel()
                drag.release("LIFECYCLE_CANCEL event=$event")
                currentEvent(GardenEvent.Save)
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
}
