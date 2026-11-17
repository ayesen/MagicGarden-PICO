package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.PicoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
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
import com.ivory.magicgardenspatial.ui.hud.MainHudPanel
import com.ivory.magicgardenspatial.domain.model.MainHudPlacement
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialPointerEvent
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.pico.spatial.core.container.getSelfSpaceState
import com.pico.spatial.core.container.SpaceState
import com.ivory.magicgardenspatial.ui.developer.components.*
import androidx.compose.foundation.layout.Column
import com.pico.spatial.ui.design.Button

@Composable
fun HomeVolume() {
    com.ivory.magicgardenspatial.ui.roomgarden.WorkspaceWindowLifecycle()
    val application=LocalContext.current.applicationContext as SpatialApplication
    val enterGarden=rememberEnterGarden(application.roomGarden)
    Box(Modifier.fillMaxSize().drawWithContent { drawContent(); StartupTrace.once("FIRST_UI_DRAW_SUBMITTED") }) { GardenScreen(enterGarden) }
}

@Composable
internal fun GardenContent(state: GardenUiState,onEvent: (GardenEvent)->Unit,placements:com.ivory.magicgardenspatial.platform.PlantPlacementStores,enterGarden:()->Unit) {
    val context=LocalContext.current
    val application=context.applicationContext as SpatialApplication
    val roomNavigation=application.roomGarden
    val modeOwner=remember(roomNavigation,context) {SpaceEntityOwner(roomNavigation,context,com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace.Shared)}
    val visibility by roomNavigation.presentation.state.collectAsState()
    LaunchedEffect(modeOwner) {while(true) {modeOwner.observe();kotlinx.coroutines.delay(100)}}
    if (state.loading) {
        if(visibility.shared) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            com.ivory.magicgardenspatial.ui.designsystem.GardenNotice(state.message)
        }
        return
    }
    val services by application.developerProfiles.services.collectAsState()
    val developer=application.developerPanel
    val developerState by developer.state.collectAsState()
    val developerHost=remember {if(application.developerProfiles.debugBuild) DeveloperPanelScene(false,modeOwner) else null}
    val attachmentSession=remember {com.ivory.magicgardenspatial.ui.roomgarden.UiAttachmentSession(com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace.Shared)}
    val devAccessScale=.11f/LocalPhysicalLengthConverter.current.dpToLength(220.dp,LengthUnit.Meters)
    val devPanelScale=.52f/LocalPhysicalLengthConverter.current.dpToLength(760.dp,LengthUnit.Meters)
    val progression=services.rewards
    val progressionState by progression.state.collectAsState()
    // 5B revision: stage-0 gift and reveal-after-Confirm (display only; the ledger is not changed).
    val delivery=services.delivery
    val deliveryState by delivery.state.collectAsState()
    val giftPending by remember(delivery) {delivery.giftPending}.collectAsState(delivery.giftPendingNow())
    val pomodoroUnlocked by rememberUpdatedState(PlantAccess.pomodoro(progressionState) &&
        com.ivory.magicgardenspatial.domain.progression.PlantTypes.PomodoroPlant !in deliveryState.withheld)
    val todoAvailable by rememberUpdatedState(!giftPending && com.ivory.magicgardenspatial.domain.progression.PlantTypes.ToDoTree !in deliveryState.withheld)
    val dueReward=com.ivory.magicgardenspatial.ui.reward.rememberDueReward(delivery)
    val rewardPopup=remember {RewardPopupScene(false,modeOwner)}
    val popupDp=LocalPhysicalLengthConverter.current.dpToLength(1.dp,LengthUnit.Meters)
    val roomState by roomNavigation.state.collectAsState()
    val sharedSpace=visibility.shared
    val menu by rememberUpdatedState(com.ivory.magicgardenspatial.ui.hud.MainMenuPresentation.from(roomState).copy(
        sharedHost=visibility.shared,fullHost=visibility.full))
    LaunchedEffect(roomNavigation,roomState.phase) {
        val recovery=com.ivory.magicgardenspatial.ui.hud.WorkspacePresentation()
        while(true) {
            val actual=context.getSelfSpaceState()
            if(recovery.recover(actual==SpaceState.SHARED_SPACE,android.os.SystemClock.uptimeMillis()) &&
                roomNavigation.state.value.phase in listOf(com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Garden,
                    com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Closing)) {
                Log.w(GARDEN_TAG,"UI_WORKSPACE_RECOVER phase=${roomNavigation.state.value.phase} sdk=$actual")
                roomNavigation.workspaceConfirmed()
            }
            kotlinx.coroutines.delay(500)
        }
    }
    val hudStore=(context.applicationContext as SpatialApplication).mainHud
    val hudPlacement by hudStore.state.collectAsState()
    LaunchedEffect(hudStore) { hudStore.initialize(); hudStore.flush() }
    val treeStore=(context.applicationContext as SpatialApplication).treePanelPlacement
    val treePlacement by treeStore.state.collectAsState()
    LaunchedEffect(treeStore) {treeStore.initialize()}
    val magicStore=placements.sharedMagic
    val magicPose by magicStore.state.collectAsState()
    LaunchedEffect(magicStore) {magicStore.initialize()}
    var magicLoaded by remember {mutableStateOf(false)}
    var magicExpanded by rememberSaveable {mutableStateOf(false)}
    val magicProfile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(magicExpanded)
    val treeUi=remember(treeStore) { TemporaryTreePanelScene(treeStore::enqueue,modeOwner) }
    val treeScale=magicProfile.widthMeters / LocalPhysicalLengthConverter.current.dpToLength(magicProfile.widthDp.dp,LengthUnit.Meters)
    val hud=remember(hudStore) { MainHudScene(hudStore::enqueue,modeOwner) }
    val hudScale=MainHudPlacement.WIDTH / LocalPhysicalLengthConverter.current.dpToLength(MainHudScene.WIDTH_DP.dp,LengthUnit.Meters)
    val timerRuntime = services.timer
    val todoStore=services.tasks
    val todoController=remember(todoStore) { TodoPanelController(todoStore) }
    LaunchedEffect(todoStore) { todoStore.initialize() }
    var todoExpanded by rememberSaveable { mutableStateOf(false) }
    val todoProjection=TodoProjection.profile(todoExpanded)
    val todoScale=todoProjection.widthMeters / LocalPhysicalLengthConverter.current.dpToLength(todoProjection.widthDp.dp,LengthUnit.Meters)
    val timerSnapshot by timerRuntime.state.collectAsState()
    var timerExpanded by rememberSaveable { mutableStateOf(false) }
    val tapGate = remember { TomatoTapGate() }
    LaunchedEffect(services.epoch) {todoExpanded=false;timerExpanded=false;magicExpanded=false;tapGate.cancel()}
    LaunchedEffect(todoAvailable) {if(!todoAvailable) todoExpanded=false}
    // 5B guide: presentation only. A new step opens the Magic Tree panel once; a later collapse is respected.
    val guide=com.ivory.magicgardenspatial.ui.onboarding.rememberGardenGuide(services,com.ivory.magicgardenspatial.ui.onboarding.GuideSpace.Shared,
        visibility.shared,todoExpanded,timerExpanded,application.developerProfiles.debugBuild && services.isTest)
    LaunchedEffect(services.epoch,guide.openKey) {if(guide.openKey!=null) magicExpanded=true}
    val desiredSurface=PanelMotionPolicy.desired(timerExpanded,timerSnapshot?.phase)
    val panelMotion=rememberPanelMotion(desiredSurface)
    val projection = GardenProjection.profile(panelMotion.surface==PanelSurface.Expanded)
    val panelScale = projection.widthMeters / LocalPhysicalLengthConverter.current.dpToLength(projection.widthDp.dp, LengthUnit.Meters)
    val panelDensity = LocalDensity.current
    val view=LocalView.current
    val currentEvent by rememberUpdatedState(onEvent)
    val currentState by rememberUpdatedState(state)
    val scene=remember { GardenScene(pomodoroUnlocked,modeOwner) }
    LaunchedEffect(menu.sharedHost,roomState.phase,scene) {
        Log.i(GARDEN_TAG,"UI_PRESENTATION phase=${roomState.phase} sdk=${context.getSelfSpaceState()} shared=${menu.sharedHost} scene=${System.identityHashCode(scene)}")
    }
    SideEffect {scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)}
    val drag=remember(scene) { PotDragHandler(scene,
        select={ currentEvent(GardenEvent.Select(it)) },
        changed={ value -> if(value.type==SpatialObjectType.MAGIC_TREE) magicStore.enqueue(value.transform) else currentEvent(when(value.type) {
            SpatialObjectType.MAGIC_TREE -> error("Magic Tree placement has its own store")
            SpatialObjectType.FLOWERPOT -> GardenEvent.Move(value.id,value.transform)
            SpatialObjectType.TODO_TREE -> GardenEvent.MoveTodoTree(value.id,value.transform)
            SpatialObjectType.TOMATO_CLOCK -> GardenEvent.MoveTomatoClock(value.id,value.transform)
        }) },
    ) }
    LaunchedEffect(sharedSpace) {
        if(!sharedSpace) {tapGate.cancel();treeUi.release();hud.release();drag.release("SPACE_VISIBILITY_CANCEL")}
    }
    SideEffect {
        scene.plantPress={tapGate.begin()}
        scene.plantTap={targetEntity ->
                        if(scene.resolve(targetEntity)?.type==SpatialObjectType.MAGIC_TREE && tapGate.acceptTap()) {
                            magicExpanded=!magicExpanded
                            Log.i(GARDEN_TAG,"MAGIC_TREE_UI_TOGGLE space=Shared expanded=$magicExpanded")
                        } else if (scene.resolve(targetEntity)?.type == SpatialObjectType.TODO_TREE) {
                            val next=TodoTreeTapPolicy.treeTap(todoExpanded,tapGate)
                            if(next!=todoExpanded) {
                                scene.resolve(targetEntity)?.let { target -> currentEvent(GardenEvent.Select(target.id)) }
                                todoExpanded=next
                                Log.i(GARDEN_TAG,"TODO_TREE_CLICK expanded=$next")
                            }
                        } else if (scene.isTomatoHit(targetEntity) && tapGate.acceptTap()) {
                            scene.resolve(targetEntity)?.let { target -> currentEvent(GardenEvent.Select(target.id)) }
                            timerExpanded = !timerExpanded
                            Log.i(GARDEN_TAG,"TOMATO_UI_TOGGLE expanded=$timerExpanded target=${targetEntity?.id}")
                        }
        }
    }
    var ready by remember { mutableStateOf(false) }
    var resumeSerial by remember {mutableIntStateOf(0)}
    var presentationRevision by remember {mutableIntStateOf(0)}
    LaunchedEffect(scene,sharedSpace,resumeSerial) {
        // SDK restoration can finish after navigation/lifecycle callbacks. Resync for a bounded
        // settling period, even if every app-level value and saved pose is unchanged.
        repeat(20) {presentationRevision++;kotlinx.coroutines.delay(250)}
    }
    var sceneReady by remember { mutableStateOf(false) }
    var modelLoaded by remember { mutableStateOf(false) }
    LaunchedEffect(sceneReady,sharedSpace,roomState.phase,state.tomatoClock?.id,state.todoTree?.id) {
        if(!sceneReady || !sharedSpace || roomState.phase!=com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace) return@LaunchedEffect
        com.ivory.magicgardenspatial.platform.SharedStartupLoads.lifetime.run {
            // Factories inherit Main; only the existing documented loader IO sections overlap.
            withFrameNanos { }
            StartupTrace.mark("MODEL_BACKGROUND_TASK_BEGIN")
            // Performance B1: import the Magic Tree template alongside the plant pair. Only a
            // pristine, unparented template is created here; admission below is unchanged.
            kotlinx.coroutines.coroutineScope {
            launch { AssetModelLoader(context).prefetchQuietly(com.ivory.magicgardenspatial.domain.model.MagicTreeModel.asset) }
            val clockData=currentState.tomatoClock
            val treeData=currentState.todoTree
            kotlinx.coroutines.coroutineScope {
                listOf(
                    async {
                        clockData?.let { data ->
                            try {
                                scene.loadTomatoClock(AssetModelLoader(context),data)
                                modelLoaded=true
                            } catch(e: CancellationException) { throw e }
                            catch(e: Exception) {
                                Log.e(GARDEN_TAG,"TOMATO_LOAD_FAILED",e)
                                currentEvent(GardenEvent.AssetLoadFailed("Tomato clock could not load; flowerpots are still available."))
                            }
                        }
                    },
                    async {
                        treeData?.let { tree ->
                            try { scene.loadTodoTree(AssetModelLoader(context),tree) }
                            catch(e: CancellationException) { throw e }
                            catch(e: Exception) {
                                Log.e(GARDEN_TAG,"TODO_TREE_LOAD_FAILED",e)
                                currentEvent(GardenEvent.AssetLoadFailed("To-Do Tree could not load."))
                            }
                        }
                    },
                ).awaitAll()
            }
            ready=true
            StartupTrace.mark("SHARED_PLANT_HANDLERS_READY")
            magicStore.initialize()
            if(magicStore.state.value.writable) try {
                val saved=magicStore.state.value.transform
                val pose=saved ?: com.ivory.magicgardenspatial.domain.model.CorePlantArrangement.pose(SpatialObjectType.MAGIC_TREE,false)
                scene.loadMagicTree(AssetModelLoader(context),pose)
                StartupTrace.mark("SHARED_MAGIC_TREE_READY") // Performance A: measurement only.
                if(saved==null) magicStore.save(pose)
                magicLoaded=true
            } catch(e:CancellationException) {throw e}
            catch(e:Exception) {Log.e(GARDEN_TAG,"MAGIC_TREE_LOAD_FAILED",e);currentEvent(GardenEvent.AssetLoadFailed("Magic Tree could not load; saved placement preserved."))}
            }
        }
    }
    LaunchedEffect(modelLoaded) {
        if(modelLoaded) {
            withFrameNanos { }
            scene.diagnoseClockBoundary()
        }
    }
    LaunchedEffect(ready,todoExpanded,state.todoTree?.transform,menu.sharedHost,pomodoroUnlocked,todoAvailable) {
        if(ready && menu.sharedHost) {
            // Native physics registration is asynchronous after model/attachment creation.
            repeat(3) { withFrameNanos { } }
            kotlinx.coroutines.delay(300L)
            // The retained window's ancestors become effective after the SDK restores it.
            scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)
            if(currentState.clockNeedsPlacement && pomodoroUnlocked) scene.placeClockIfNeeded(
                onPlaced={id,transform -> currentEvent(GardenEvent.MoveTomatoClock(id,transform))},
                onUnavailable={currentEvent(GardenEvent.AssetLoadFailed("No room for tomato clock. Move a pot and restart."))})
            scene.diagnoseTodoClickRoute(todoExpanded,force=true)
            hud.diagnoseGrabRegion()
            treeUi.diagnose()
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
                    detectSpatialPointerEvent(context,targetedToEntity=TargetEntity.any()) { events ->
                        events.filter {it.kind==InteractionKind.RayBasedPinch && it.isDownEvent()}.forEach {
                            scene.dispatchPlantPress();hud.beginPress("native");treeUi.beginPress()
                            Log.i(GARDEN_TAG,"UI_NATIVE_DOWN target=${it.targetedEntity?.id} name=${it.targetedEntity?.getName()}")
                        }
                        false // Observe only; leave SDK targeting/capture and child buttons intact.
                    }
                }
                .pointerInput(scene) {
                    awaitPointerEventScope {
                        while(true) {
                            val event=awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.any { it.pressed && !it.previousPressed }) {
                                hud.beginPress()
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
                        scene.dispatchPlantTap(it.targetEntity)
                    }
                }
                .pointerInput(scene) {
                    Log.i(GARDEN_TAG,"MULTI_DRAG_HANDLER_READY")
                    try {
                        detectSpatialDragGesture(
                            context=context,
                            targetedToEntity=TargetEntity.any { hud.diagnoseDragTarget(it) || treeUi.isHit(it) || scene.diagnoseTarget(it,"drag") },
                            onDragStart={ location,value ->
                                tapGate.dragRecognized()
                                if(hud.isHit(value.targetEntity)) { treeUi.release();drag.release("HUD_DRAG_CANCEL"); hud.start(value.targetEntity) }
                                else if(treeUi.isHit(value.targetEntity)) {hud.release();drag.release("TREE_UI_DRAG_CANCEL");treeUi.start(value.targetEntity)}
                                else { treeUi.release();hud.release(); drag.start(value.targetEntity) }
                                Log.i(GARDEN_TAG,"DRAG_START locationPx=$location target=${value.targetEntity?.id} pot=${drag.activeId} kind=${value.interactionKind} pose=${value.inputDevicePose}")
                            },
                            onDragEnd={ treeUi.release();hud.release(); drag.release("DRAG_END target=${it.targetEntity?.id}") },
                            onDragCancel={ tapGate.cancel();treeUi.release(); hud.release(); drag.release("DRAG_CANCEL target=${it.targetEntity?.id}") },
                        ) { if(hud.dragging) hud.drag(it.dragAmount) else if(treeUi.dragging) treeUi.drag(it.dragAmount) else drag.drag(it.dragAmount,it.targetEntity) }
                    } finally { tapGate.cancel();treeUi.release(); hud.release(); drag.release("INPUT_SCOPE_CANCELLED") }
                },
            attachments = {
                if(developerHost!=null) {
                    AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Access),size=with(panelDensity) {IntSize(220.dp.roundToPx(),80.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        PicoTheme {if(menu.sharedHost) DeveloperAccess(developer) else Box(Modifier.fillMaxSize())}
                    }
                    AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Panel),size=with(panelDensity) {IntSize(760.dp.roundToPx(),900.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        PicoTheme {if(menu.sharedHost) DeveloperPanel(developer,"Shared Space") {
                            Column {
                                Text("Collision / placement diagnostics",color=PicoTheme.colorScheme.labelPrimary)
                                Text("Menu native: ${com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.native.enabled}; title ray: ${com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.titleRayHit}")
                                Button(onClick={scene.diagnoseClockBoundary();scene.diagnoseTodoClickRoute(todoExpanded,force=true);hud.diagnoseGrabRegion();treeUi.diagnose()},enabled=ready) {Text("Run Shared collision probes")}
                                Text("Plane detection and Ivy painting diagnostics are available in Full Space. Shared Space uses no HMD/plane tracking.")
                            }
                        } else Box(Modifier.fillMaxSize())}
                    }
                }
                AttachmentPanel(attachmentSession.id(MainHudScene.ATTACHMENT),
                    size=with(panelDensity) { IntSize(MainHudScene.WIDTH_DP.dp.roundToPx(),MainHudScene.HEIGHT_DP.dp.roundToPx()) },
                    alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    PicoTheme {
                        if(menu.sharedHost) MainHudPanel(sceneReady && hudPlacement.loaded && menu.interactive,
                            roomState.error ?: hudPlacement.error, { hud.beginPress("panel") },
                            onEnter={
                                if(!hud.suppressEnter) {
                                    treeUi.release();hud.release(); drag.release("ENTER_GARDEN_CANCEL")
                                    currentEvent(GardenEvent.Save); enterGarden()
                                }
                            },primaryLabel=menu.primaryLabel)
                        else Box(Modifier.fillMaxSize())
                    }
                }
                for(host in com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.all) {
                    AttachmentPanel(attachmentSession.id(host.id(false)),size=with(panelDensity) {IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx())},
                        alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        PicoTheme {
                            Box(Modifier.fillMaxSize().semantics {contentDescription="Shared Space Magic Tree UI"}) {
                                com.ivory.magicgardenspatial.ui.magictree.MagicTreePanelBinding(progression,host.expanded,
                                    menu.sharedHost && magicLoaded && host.expanded==magicExpanded,
                                    onExpand={magicExpanded=true},onCollapse={magicExpanded=false},guide=guide)
                            }
                        }
                    }
                }
                for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(attachmentSession.id(host.attachmentId),size=size,alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        PicoTheme {
                            TodoPanelBinding(todoController,expanded=host==TodoProjection.Expanded,
                                activeHost=menu.sharedHost && ready && todoAvailable && (host==TodoProjection.Expanded)==todoExpanded,
                                onCollapse={todoExpanded=false},onExpand={todoExpanded=true},
                                hint=guide.todoHint,charmHint=guide.todoCharm)
                        }
                    }
                }
                AttachmentPanel(attachmentSession.id(RewardPopupScene.ID),size=with(panelDensity) {IntSize(RewardPopupScene.WIDTH_DP.dp.roundToPx(),RewardPopupScene.HEIGHT_DP.dp.roundToPx())},
                    alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    PicoTheme {
                        val notice=dueReward
                        if(menu.sharedHost && notice!=null) com.ivory.magicgardenspatial.ui.reward.RewardPopupPanel(notice,{delivery.confirm(notice.id)})
                        else Box(Modifier.fillMaxSize())
                    }
                }
                // Creation-time canvas sizes must not depend on the current expanded state.
                for (host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(attachmentSession.id(host.attachmentId), size = size,
                        alignment = AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        PicoTheme {
                            val hostSurface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
                            TimerPanelBinding(timerRuntime,host==GardenProjection.Expanded,{ timerExpanded=false },
                                motion=if(panelMotion.surface==hostSurface) panelMotion.progress else 0f,
                                interactive=pomodoroUnlocked && menu.sharedHost && panelMotion.surface==hostSurface && panelMotion.interactive,
                                onExpand={ timerExpanded=true },
                                activeHost=pomodoroUnlocked && menu.sharedHost && panelMotion.surface==hostSurface)
                        }
                    }
                }
            },
            initial={ content,attachments ->
                listOf(GardenProjection.Expanded,GardenProjection.Compact).forEach {
                    attachments.entity(attachmentSession.id(it.attachmentId))?.enabled=false
                }
                listOf(TodoProjection.Expanded,TodoProjection.Compact).forEach {
                    attachments.entity(attachmentSession.id(it.attachmentId))?.enabled=false
                }
                (listOf(GardenProjection.Expanded.attachmentId,GardenProjection.Compact.attachmentId)+
                    listOf(TodoProjection.Expanded.attachmentId,TodoProjection.Compact.attachmentId)).forEach {
                    scene.registerPanel(attachments.entity(attachmentSession.id(it)))
                }
                StartupTrace.mark("SCENE_INITIAL_BEGIN")
                scene.create(content)
                developerHost?.create(content,attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
                if(developerHost!=null) {scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)));scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))}
                hud.create(content,attachments.entity(attachmentSession.id(MainHudScene.ATTACHMENT)),hudScale)
                scene.registerPanel(attachments.entity(attachmentSession.id(RewardPopupScene.ID)))
                rewardPopup.create(content,attachments.entity(attachmentSession.id(RewardPopupScene.ID)))
                treeUi.create(content,attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID)))
                treeUi.bindToPlant()
                attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID))?.enabled=false
                scene.registerPanel(attachments.entity(attachmentSession.id(MainHudScene.ATTACHMENT)))
                scene.registerPanel(attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID)))
                scene.reconcile(currentState.pots,drag.activeId,currentState.tomatoClock,currentState.todoTree)
                currentState.tomatoClock?.let(scene::showLoadingMarker)
                scene.measureRegion(content)
                scene.attachTimerPanel(attachments.entity(attachmentSession.id(projection.attachmentId)), pomodoroUnlocked && menu.sharedHost && panelMotion.surface!=PanelSurface.Hidden, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(attachmentSession.id(todoProjection.attachmentId)),menu.sharedHost && ready && todoAvailable,todoScale,todoProjection)
                sceneReady=true
                StartupTrace.mark("SCENE_INITIAL_COMPLETE")
            },
            update={ content,attachments ->
                @Suppress("UNUSED_VARIABLE") val restoredRevision=presentationRevision
                developerHost?.sync(devAccessScale,devPanelScale,menu.sharedHost,developerState.open,
                    attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
                scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)
                rewardPopup.sync(popupDp,menu.sharedHost && dueReward!=null,attachments.entity(attachmentSession.id(RewardPopupScene.ID)))
                scene.reconcile(state.pots,drag.activeId,state.tomatoClock,state.todoTree)
                scene.measureRegion(content)
                scene.attachTimerPanel(attachments.entity(attachmentSession.id(projection.attachmentId)), pomodoroUnlocked && menu.sharedHost && panelMotion.surface!=PanelSurface.Hidden, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(attachmentSession.id(todoProjection.attachmentId)),menu.sharedHost && ready && todoAvailable,todoScale,todoProjection)
                if (state.treeNeedsPlacement && ready && todoAvailable) scene.placeTreeIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTodoTree(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed("No room for To-Do Tree. Move a pot to make space.")) },
                )
                if (state.clockNeedsPlacement && pomodoroUnlocked && menu.sharedHost) scene.placeClockIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTomatoClock(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed("No room for tomato clock. Move a pot and restart.")) },
                )
                if(menu.sharedHost && hudPlacement.loaded) scene.hudDefaultReference()?.let { reference ->
                    hud.place(hudPlacement.transform,reference,scene::hudObstacles)
                }
                hud.syncAttachment(attachments.entity(attachmentSession.id(MainHudScene.ATTACHMENT)),hudScale,menu.sharedHost)
                scene.bindMagicPanel(attachments.entity(attachmentSession.id(magicProfile.id(false))),treeScale,menu.sharedHost && magicLoaded,magicExpanded)
                if(magicLoaded && magicPose.loaded) scene.placeMagicIfNeeded(magicStore::enqueue)
            },
        )
        if(menu.sharedHost && pomodoroUnlocked && !ready && state.tomatoClock!=null) {
            com.ivory.magicgardenspatial.ui.designsystem.GardenNotice("Loading tomato clock...",
                modifier=Modifier.align(Alignment.Center).padding(16.dp))
        }
        // spatial-ui: intentional-in-page-overlay actions within this volume, not detached window chrome.
        if(menu.sharedHost && (com.ivory.magicgardenspatial.platform.DeveloperFeatures.experimentalFlowerpots || state.assetError!=null || state.loadFailed)) GardenControls(state,ready,
            onAdd={
                drag.release("ADD_CANCEL")
                scene.reconcile(currentState.pots,null,currentState.tomatoClock,currentState.todoTree)
                currentEvent(GardenEvent.Add(scene.findFreeTransform()))
            },
            onRemove={ drag.release("REMOVE_CANCEL"); currentEvent(GardenEvent.RemoveSelected) },
            modifier=Modifier.align(Alignment.TopCenter).padding(24.dp),
        )
    }
    // Rune VFX Phase C: visual-only ring progress on the admitted Shared Magic Tree. Starts after the
    // tree is admitted and one frame; it reads progression flows only (never claims or saves).
    LaunchedEffect(scene,magicLoaded,services.epoch,services.rewards) {
        if(!magicLoaded) return@LaunchedEffect
        val tree=scene.magicTree() ?: return@LaunchedEffect
        withFrameNanos { }
        val previewAllowed=application.developerProfiles.debugBuild && (services.isTest || modeOwner.qaHooksAllowed)
        runMagicTreeRuneVfx(context,"Shared",tree,services.rewards,snapshotFlow {visibility.shared && magicLoaded},
            previewAllowed,services.epoch,admit={scene.ownsMagicTree(tree)},onAttached=scene::runeVfxAttached)
    }
    DisposableEffect(scene) {
        onDispose { developerHost?.destroy();rewardPopup.destroy();treeUi.destroy(); hud.destroy(); drag.release("SCENE_DISPOSED"); scene.destroy() }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_RESUME) resumeSerial++
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                tapGate.cancel()
                treeUi.release()
                hud.release()
                drag.release("LIFECYCLE_CANCEL event=$event")
                currentEvent(GardenEvent.Save)
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
}
