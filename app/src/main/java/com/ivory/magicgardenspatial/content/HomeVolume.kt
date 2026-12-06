package com.ivory.magicgardenspatial.content

import com.ivory.magicgardenspatial.domain.text.Str
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.PicoTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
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
    // 1.1.0: the "Welcome back" card and the "Start over" confirm step use the reward popup's canvas.
    val welcome by com.ivory.magicgardenspatial.platform.WelcomeBack.state.collectAsState()
    val welcomeShown=welcome.stage!=com.ivory.magicgardenspatial.platform.WelcomeBack.Stage.Hidden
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
    // v1.1: one small system button in place of the always-open menu; its position has its own new file.
    val hudStore=(context.applicationContext as SpatialApplication).systemButtonShared
    val hudPlacement by hudStore.state.collectAsState()
    LaunchedEffect(hudStore) { hudStore.initialize(); hudStore.flush() }
    // v1.1 portal: its textures are loaded while the Workspace is shown, so the garden can open the portal at once.
    // The Workspace keeps one reference for as long as it exists. Display only.
    val portalHolder=remember { arrayOfNulls<com.ivory.magicgardenspatial.content.assets.PortalAssets.Textures>(1) }
    DisposableEffect(Unit) {
        val holder=portalHolder
        val job=kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main.immediate).launch {
            try { kotlinx.coroutines.delay(1500);holder[0]=com.ivory.magicgardenspatial.content.assets.PortalAssets.acquire(context) }
            catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(e:Exception) { Log.w(GARDEN_TAG,"PORTAL_TEXTURES_FAILED",e) }
        }
        onDispose { job.cancel();holder[0]?.let(com.ivory.magicgardenspatial.content.assets.PortalAssets::release);holder[0]=null }
    }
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
    var menuOpen by remember { mutableStateOf(com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.pinOpen) }
    val hud=remember(hudStore) { SystemButtonScene(false,hudStore::enqueue,modeOwner) { menuOpen=it } }
    // Drag bars fade with the ray (see PanelHover); a few steps per fade.
    LaunchedEffect(Unit) { while(true) { PanelGrabBar.tickAll();kotlinx.coroutines.delay(60) } }
    val hudSpec=com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec
    val menuSpec=com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec
    val hudScale=hudSpec.SHARED_M / LocalPhysicalLengthConverter.current.dpToLength(hudSpec.CANVAS_DP.dp,LengthUnit.Meters)
    val menuScale=menuSpec.SHARED_WIDTH_M / LocalPhysicalLengthConverter.current.dpToLength(menuSpec.WIDTH_DP.dp,LengthUnit.Meters)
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
    // v1.1 Workspace grow-in: a core plant grows in with a small star burst the first time it is visible in this
    // app run (app start, or revealed after a reward popup). Display only; saved poses and colliders are untouched.
    var sharedArriving by remember { mutableStateOf(emptySet<SpatialObjectType>()) }
    val sharedArrival=remember(scene) { PlantArrivalScene("Shared",com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalTuning.SHARED_BURST_SCALE) { sharedArriving=it } }
    SideEffect {
        scene.arrivalHold={ type -> when(type) {
            SpatialObjectType.TODO_TREE -> currentState.treeNeedsPlacement
            SpatialObjectType.TOMATO_CLOCK -> currentState.clockNeedsPlacement
            else -> false
        } }
        scene.onAdmitted={ plant -> if(SharedArrivalSeen.first(plant.id)) sharedArrival.prepare(plant) }
    }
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
            SpatialObjectType.MUSHROOM_CLUSTER, SpatialObjectType.GRASS_PATCH, SpatialObjectType.MOONBELL_LANTERN, SpatialObjectType.MAGIC_DOOR, SpatialObjectType.MEADOW -> error("Decorative items exist only in Full Space")
        }) },
    ) }
    // v1.1 movable panels: each one is moved by the small bar under it. Plant panels keep an offset from their
    // plant (saved, Workspace entries) and stay inside the volume; the popup's place is not kept.
    val panelLayout=application.panelLayout
    val panelOffsets by panelLayout.state.collectAsState()
    var layoutTick by remember { mutableIntStateOf(0) }
    val plantPanelDrags=remember(scene,panelLayout) { com.ivory.magicgardenspatial.domain.model.PanelKey.entries.map { key ->
        key to PanelDrag("Shared:${key.name}",{ scene.panelBar(key) },{ scene.dragPanel(key,it) },
            { panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Shared,key,scene.panelOffset(key)) })
    } }
    val popupDrag=remember(rewardPopup) { PanelDrag("Shared:Popup",{ rewardPopup.bar },rewardPopup::dragBy,{}) }
    val panelDrags=remember(plantPanelDrags,popupDrag) { plantPanelDrags.map { it.second }+popupDrag }
    fun releasePanels() { panelDrags.forEach { it.release() } }
    // v1.1: tap or drag. A press moves nothing until it has travelled about 1 cm or lasted about 0.25 s.
    val press=remember { com.ivory.magicgardenspatial.domain.model.PressIntent() }
    val pressTarget=remember { arrayOfNulls<com.pico.spatial.core.ecs.Entity>(1) }
    // v1.1 rotate bars: one per core plant, shown with the plant's expanded panel. The turn is saved on release,
    // in the Workspace's own pose record of the plant.
    val rotateBars=remember(scene) { listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)
        .associateWith { RotateBar("Shared${it.name}RotateBar",false) } }
    fun saveTurn(value:com.ivory.magicgardenspatial.domain.model.SpatialObjectSnapshot) {
        when(value.type) {
            SpatialObjectType.MAGIC_TREE -> magicStore.enqueue(value.transform)
            SpatialObjectType.TODO_TREE -> currentEvent(GardenEvent.MoveTodoTree(value.id,value.transform))
            SpatialObjectType.TOMATO_CLOCK -> currentEvent(GardenEvent.MoveTomatoClock(value.id,value.transform))
            else -> return
        }
        Log.i(GARDEN_TAG,"OBJECT_TURN_END space=Shared type=${value.type} rotation=${value.transform.rotation}")
    }
    fun barType(bar:RotateBar?)=rotateBars.entries.firstOrNull { it.value===bar }?.key
    val turnTapAt=remember { java.util.concurrent.ConcurrentHashMap<SpatialObjectType,Long>() }
    /** A tap on an end of a rotate bar: one step, saved at once. Two reports of one tap count once. */
    fun turnTap(type:SpatialObjectType,steps:Int) {
        val now=android.os.SystemClock.uptimeMillis()
        if(steps==0 || now-(turnTapAt[type] ?: 0L)<RotateBar.TAP_DEBOUNCE_MS) return
        turnTapAt[type]=now
        val base=scene.plantInstance(type)?.snapshotObject()?.transform?.rotation ?: return
        scene.turn(type,base,steps)?.let(::saveTurn)
        layoutTick++
    }
    val turnPull=remember { arrayOfNulls<Any>(3) } // [bar, type, rotation before the pull]
    val turnApplied=remember { intArrayOf(0) }
    fun turnStart(bar:RotateBar):Boolean {
        val type=barType(bar) ?: return false
        val base=scene.plantInstance(type)?.snapshotObject()?.transform?.rotation ?: return false
        turnPull[0]=bar;turnPull[1]=type;turnPull[2]=base;turnApplied[0]=0
        bar.startHandle();return bar.dragging
    }
    fun turnDrag(delta:com.pico.spatial.core.math.Vector3?) {
        val bar=turnPull[0] as? RotateBar ?: return
        val steps=bar.dragHandle(delta ?: return)
        if(steps!=turnApplied[0]) {
            // A turn that has no room in the volume is not applied; the plant keeps the last one that had.
            if(scene.turn(turnPull[1] as SpatialObjectType,turnPull[2] as com.ivory.magicgardenspatial.domain.model.PotRotation,steps)!=null) turnApplied[0]=steps
            layoutTick++
        }
    }
    fun turnRelease() {
        val bar=turnPull[0] as? RotateBar ?: return
        val type=turnPull[1] as SpatialObjectType
        turnPull[0]=null;turnPull[1]=null;turnPull[2]=null
        bar.releaseHandle()
        if(turnApplied[0]!=0) scene.plantInstance(type)?.snapshotObject()?.let(::saveTurn)
        turnApplied[0]=0
    }
    SideEffect { com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.let { d ->
        rotateBars.forEach { (type,bar) -> d.rotateBars["Shared:"+type.name]=bar }
        d.sharedTurnTap={ type,steps -> turnTap(type,steps) }
        d.sharedTurnPull={ type,notches -> rotateBars[type]?.let { bar ->
            if(turnStart(bar)) { turnDrag(com.pico.spatial.core.math.Vector3(notches*bar.notch,0f,0f));turnRelease() } } }
    } }
    // "Reset layout": default places for the Workspace panels (plant panels, popup, menu). Panel positions only.
    val resetLayout:()->Unit={
        releasePanels();treeUi.release();hud.release()
        // 1.1.0 last round: plant panels are fixed here too; the saved offsets are not read and the file is not touched.
        // Whatever the scene holds (a drag in progress, a place that was never saved) is dropped too.
        scene.setPanelOffsets({ com.ivory.magicgardenspatial.domain.model.PanelOffset.Zero })
        rewardPopup.resetDrag()
        hud.reset(null)
        layoutTick++
        PanelDragDiagnostics.resetCount.incrementAndGet()
        Log.i(GARDEN_TAG,"PANEL_LAYOUT_RESET space=Shared")
    }
    DisposableEffect(panelDrags) {
        panelDrags.forEach { PanelDragDiagnostics.drags[it.name]=it }
        onDispose { panelDrags.forEach { PanelDragDiagnostics.drags.remove(it.name,it) };PanelDragDiagnostics.resets.remove("Shared") }
    }
    SideEffect { PanelDragDiagnostics.resets["Shared"]=resetLayout }
    LaunchedEffect(sharedSpace) {
        if(!sharedSpace) {press.cancel();tapGate.cancel();treeUi.release();hud.release();hud.close("space");releasePanels();turnRelease();drag.release("SPACE_VISIBILITY_CANCEL")}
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
    // v1.1 guide attention cues: display only. A new step pulses the Magic Tree panel; the control a step
    // asks for gets the same gold border, and a plant to open gets a few floating stars.
    val guideTarget=guide.target(magicExpanded)
    val guidePulse=com.ivory.magicgardenspatial.ui.onboarding.components.rememberGuidePulse("Shared",services.epoch,guide.openKey,guide.card!=null && !magicExpanded)
    val sparkleScene=remember(scene) {GuideSparkleScene("Shared",1f)}
    // v1.1 enter-garden transition, Workspace half: stars rise around the Magic Tree for a moment, then the
    // garden is requested. Display only. The Workspace is hidden as soon as the request starts.
    val sendOff=remember(scene) {GardenSendOffScene()}
    var departing by remember {mutableStateOf(false)}
    LaunchedEffect(scene,sendOff) {while(true) {sendOff.sync(menu.sharedHost);kotlinx.coroutines.delay(50)}}
    LaunchedEffect(departing) {
        if(!departing) return@LaunchedEffect
        try {
            kotlinx.coroutines.delay(com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalTuning.SEND_OFF_HOLD_MS)
            enterGarden()
            // The button comes back if the garden did not open.
            kotlinx.coroutines.withTimeoutOrNull(3_000) {roomNavigation.state.first {it.phase!=com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace}}
        } finally {departing=false}
    }
    // v1.1 switch inside the Full Space: the garden asked for the other one and closed its Stage (the Workspace
    // window stays minimized). As soon as that Stage is gone, the Stage opens again in the other style.
    // v1.1 sky: decoded in the background from the moment the app's first window is up (kept for the process).
    val skyContext=androidx.compose.ui.platform.LocalContext.current.applicationContext
    LaunchedEffect(Unit) { com.ivory.magicgardenspatial.content.roomgarden.ImmersiveSky.preload(skyContext) }
    // Headset P0: Android blocks an activity start (the Stage) from an app with no visible, resumed activity
    // ("Background activity launch blocked"): the Workspace's own activity must be resumed before a switch re-enters.
    val switchLifecycle=androidx.compose.ui.platform.LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    LaunchedEffect(roomNavigation) {
        roomNavigation.state.collect { state ->
            val to=com.ivory.magicgardenspatial.platform.ImmersiveGarden.switchTo
            if(to!=null && state.phase==com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace) {
                com.ivory.magicgardenspatial.platform.ImmersiveGarden.switchTo=null
                com.ivory.magicgardenspatial.platform.ImmersiveGarden.choose(to)
                if(to) com.ivory.magicgardenspatial.content.roomgarden.CourtyardPreload.start(skyContext)
                Log.i("MagicGardenRoom","GARDEN_SWITCH_REOPEN immersive=$to error=${state.error}")
                // A failed close leaves the player in the garden they were in; nothing is reopened.
                if(state.error!=null) roomNavigation.presentation.curtain(false)
                if(state.error==null) {
                    // Headset P0: the other garden is entered only when the old Stage is completely gone (its scene
                    // disposed, the app back in the Shared Space) and has been for a moment; then exactly as the
                    // Workspace button enters it. If that never happens, the player is in the Workspace.
                    val gone=kotlinx.coroutines.withTimeoutOrNull(GardenSwitch.GONE_TIMEOUT_MS) {
                        while(!GardenSwitch.stageGone(context,switchLifecycle)) kotlinx.coroutines.delay(50)
                        true
                    }==true
                    kotlinx.coroutines.delay(GardenSwitch.SETTLE_MS)
                    val still=roomNavigation.state.value
                    if(gone && still.phase==com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace && GardenSwitch.stageGone(context,switchLifecycle)) {
                        com.ivory.magicgardenspatial.platform.ImmersiveGarden.reopening=true
                        GardenSwitch.reopens.incrementAndGet()
                        Log.i("MagicGardenRoom","GARDEN_SWITCH_ENTER immersive=$to")
                        enterGarden()
                    } else { roomNavigation.presentation.curtain(false);GardenSwitch.abandoned.incrementAndGet();Log.w("MagicGardenRoom","GARDEN_SWITCH_ABANDONED immersive=$to gone=$gone phase=${still.phase}") }
                }
            }
        }
    }
    // v1.1 one continuous portal: during a switch nothing of the Workspace is shown (the curtain); the portal is
    // open at the middle of the volume until the other garden's Stage has opened. Display only.
    val curtain by roomNavigation.presentation.curtain.collectAsState()
    val switchPortal=remember(scene) { GardenPortalScene("Shared") }
    LaunchedEffect(curtain,sceneReady,scene) {
        if(!curtain || !sceneReady) return@LaunchedEffect
        val began=android.os.SystemClock.uptimeMillis()
        try {
            val textures=portalHolder[0]?.takeIf { !it.closed }
            val half=scene.regionHalf()
            if(textures!=null && half!=null) {
                val size=GardenSwitch.portalScale(half.x,half.y)
                val made=switchPortal.enter(textures,com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan.Place(com.ivory.magicgardenspatial.domain.model.PotVector(0f,0f,0f),0f)) { anchor ->
                    anchor.transform().setScaleVector(com.pico.spatial.core.math.Vector3(size,size,size));scene.attachFree(anchor) }
                if(made) GardenSwitch.portals.incrementAndGet()
                Log.i("MagicGardenRoom","GARDEN_SWITCH_PORTAL made=$made scale=$size sharedShown=${roomNavigation.presentation.state.value.shared}")
            } else Log.w("MagicGardenRoom","GARDEN_SWITCH_PORTAL made=false textures=${textures!=null} region=${half!=null}")
            // The curtain never stays down: a switch that neither opens the garden nor reports a failure ends here.
            while(android.os.SystemClock.uptimeMillis()-began<GardenSwitch.CURTAIN_MAX_MS) {
                switchPortal.sync(true,false)
                // Evidence for "nothing of the Workspace flashes": no Workspace root is enabled under the curtain.
                if(SpaceVisualDiagnostics.roots.values.any { it.space==com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace.Shared && it.lease.registered && it.entity.get()?.enabled==true }) GardenSwitch.flashes.incrementAndGet()
                kotlinx.coroutines.delay(50)
            }
            Log.w("MagicGardenRoom","GARDEN_SWITCH_CURTAIN_TIMEOUT");roomNavigation.presentation.curtain(false)
        } finally { switchPortal.close() }
    }
    SideEffect { GardenSwitch.curtainDown=curtain;if(curtain && visibility.shared) GardenSwitch.flashes.incrementAndGet() }
    val sparklePlant by rememberUpdatedState(guideTarget?.plant)
    val sparkleShown by rememberUpdatedState(menu.sharedHost && ready && sharedArriving.isEmpty())
    LaunchedEffect(scene,sharedArrival) { while(true) { sharedArrival.sync(menu.sharedHost,drag.activeId,false);kotlinx.coroutines.delay(50) } }
    SideEffect {com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics.targets.let {if(guideTarget!=null) it["Shared"]=guideTarget else it.remove("Shared")}}
    LaunchedEffect(scene,sparkleScene) {while(true) {sparkleScene.sync(sparklePlant?.let(scene::plantInstance),sparkleShown);kotlinx.coroutines.delay(200)}}
    LaunchedEffect(sceneReady,sharedSpace,roomState.phase,state.tomatoClock?.id,state.todoTree?.id) {
        if(!sceneReady || !sharedSpace || roomState.phase!=com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace) return@LaunchedEffect
        com.ivory.magicgardenspatial.platform.SharedStartupLoads.lifetime.run {
            // Factories inherit Main; only the existing documented loader IO sections overlap.
            withFrameNanos { }
            StartupTrace.mark("com.ivory.magicgardenspatial.domain.model._BACKGROUND_TASK_BEGIN")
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
                                currentEvent(GardenEvent.AssetLoadFailed(Str.POMODORO_LOAD_FAILED.text()))
                            }
                        }
                    },
                    async {
                        treeData?.let { tree ->
                            try { scene.loadTodoTree(AssetModelLoader(context),tree) }
                            catch(e: CancellationException) { throw e }
                            catch(e: Exception) {
                                Log.e(GARDEN_TAG,"TODO_TREE_LOAD_FAILED",e)
                                currentEvent(GardenEvent.AssetLoadFailed(Str.TODO_TREE_LOAD_FAILED.text()))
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
            catch(e:Exception) {Log.e(GARDEN_TAG,"MAGIC_TREE_LOAD_FAILED",e);currentEvent(GardenEvent.AssetLoadFailed(Str.MAGIC_TREE_LOAD_FAILED.text()))}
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
                onUnavailable={currentEvent(GardenEvent.AssetLoadFailed(Str.NO_ROOM_POMODORO.text()))})
            scene.diagnoseTodoClickRoute(todoExpanded,force=true)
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
                        // Round 7: a press with a hand counts like the controller's (InputProbe.press).
                        events.filter {it.isDownEvent()}.forEach {InputProbe.seen(it.kind,"Shared",it.targetedEntity?.getName())}
                        events.filter {InputProbe.press(it.kind) && it.isDownEvent()}.forEach {
                            scene.dispatchPlantPress();treeUi.beginPress()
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
                                if (event.changes.count { it.pressed } == 1) tapGate.begin() else tapGate.cancel()
                            }
                            Log.d(GARDEN_TAG,"POINTER type=${event.type} "+event.changes.joinToString {
                                "id=${it.id} pressed=${it.pressed} type=${it.type} pos=${it.position}"
                            })
                        }
                    }
                }
                .pointerInput(scene) {
                    detectSpatialTapGesture(context, targetedToEntity = TargetEntity.any { hud.isHit(it) || rotateBars.values.any { b -> b.isHit(it) } || scene.diagnoseTarget(it,"tap") }) {
                        val bar=rotateBars.values.firstOrNull { b -> b.isHit(it.targetEntity) }
                        if(bar!=null) barType(bar)?.let { type -> turnTap(type,bar.endSteps(it.targetEntity)) }
                        else if(hud.isHit(it.targetEntity)) hud.tap("native") else scene.dispatchPlantTap(it.targetEntity)
                    }
                }
                .pointerInput(scene) {
                    Log.i(GARDEN_TAG,"MULTI_DRAG_HANDLER_READY")
                    try {
                        detectSpatialDragGesture(
                            context=context,
                            targetedToEntity=TargetEntity.any { hud.isHit(it) || treeUi.isHit(it) || panelDrags.any { d -> d.isHit(it) } || rotateBars.values.any { b -> b.isHit(it) } || scene.diagnoseTarget(it,"drag") },
                            onDragStart={ location,value ->
                                // v1.1: the press is only noted here. It starts to move its target once it is a drag (PressIntent).
                                releasePanels();turnRelease()
                                press.begin(android.os.SystemClock.uptimeMillis());pressTarget[0]=value.targetEntity
                                Log.i(GARDEN_TAG,"PRESS_START locationPx=$location target=${value.targetEntity?.id} kind=${value.interactionKind} pose=${value.inputDevicePose}")
                            },
                            onDragEnd={
                                val tapped=press.end(android.os.SystemClock.uptimeMillis())
                                val target=pressTarget[0];pressTarget[0]=null
                                releasePanels();turnRelease();treeUi.release();hud.release(); drag.release("DRAG_END target=${it.targetEntity?.id}")
                                // A short press that never moved its target is a tap on it.
                                if(tapped) {
                                    val bar=rotateBars.values.firstOrNull { b -> b.isHit(target) }
                                    if(bar!=null) barType(bar)?.let { type -> turnTap(type,bar.endSteps(target)) }
                                    else if(hud.isHit(target)) hud.tap("press")
                                    else if(!treeUi.isHit(target) && panelDrags.none { d -> d.isHit(target) }) scene.dispatchPlantTap(target)
                                }
                            },
                            onDragCancel={ press.cancel();pressTarget[0]=null;tapGate.cancel();releasePanels();turnRelease();treeUi.release(); hud.release(); drag.release("DRAG_CANCEL target=${it.targetEntity?.id}") },
                        ) { val moved=scene.parentDelta(com.pico.spatial.core.math.Vector3(it.dragAmount.x,it.dragAmount.y,it.dragAmount.z))
                            // Headset round: one report that would move a panel or the star button by more than a hand can is dropped.
                            if(moved!=null && (panelDrags.any { d -> d.dragging } || hud.dragging) && !com.ivory.magicgardenspatial.domain.model.PanelReach.step(moved.x,moved.y,moved.z)) {
                                PanelDragDiagnostics.jumps.incrementAndGet()
                                Log.w("MagicGardenInput","PANEL_DRAG_JUMP_IGNORED space=Shared delta=$moved")
                                return@detectSpatialDragGesture
                            }
                            if(press.active && !press.dragging) {
                                if(!press.travel(moved?.x ?: 0f,moved?.y ?: 0f,moved?.z ?: 0f,android.os.SystemClock.uptimeMillis())) return@detectSpatialDragGesture
                                // The press has become a drag: its target starts to move now.
                                val target=pressTarget[0]
                                tapGate.dragRecognized()
                                val panelDrag=panelDrags.firstOrNull { d -> d.isHit(target) }
                                val bar=rotateBars.values.firstOrNull { b -> b.isHit(target) }
                                if(bar!=null) { treeUi.release();hud.release();drag.release("ROTATE_DRAG_CANCEL");if(bar.handleHit(target)) turnStart(bar) }
                                else if(panelDrag!=null) { treeUi.release();hud.release();drag.release("PANEL_DRAG_CANCEL");panelDrag.start(target) }
                                else if(hud.isHit(target)) { treeUi.release();drag.release("HUD_DRAG_CANCEL"); hud.start(target) }
                                else if(treeUi.isHit(target)) {hud.release();drag.release("TREE_UI_DRAG_CANCEL");treeUi.start(target)}
                                else { treeUi.release();hud.release();sharedArrival.finishAll("drag"); drag.start(target) }
                                Log.i(GARDEN_TAG,"DRAG_START target=${target?.id} pot=${drag.activeId}")
                            }
                            val held=panelDrags.firstOrNull { d -> d.dragging }
                            if(turnPull[0]!=null) turnDrag(moved) else if(held!=null) held.drag(moved) else if(hud.dragging) hud.drag(it.dragAmount) else if(treeUi.dragging) treeUi.drag(it.dragAmount) else drag.drag(it.dragAmount,it.targetEntity)
                        }
                    } finally { press.cancel();tapGate.cancel();releasePanels();turnRelease();treeUi.release(); hud.release(); drag.release("INPUT_SCOPE_CANCELLED") }
                },
            attachments = {
                if(developerHost!=null) {
                    AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Access),size=with(panelDensity) {IntSize(220.dp.roundToPx(),80.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        // v1.1: the DEV entry is a button of the system menu; this canvas stays empty and hidden.
                        PicoTheme {Box(Modifier.fillMaxSize())}
                    }
                    AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Panel),size=with(panelDensity) {IntSize(760.dp.roundToPx(),900.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        PicoTheme {if(menu.sharedHost) DeveloperPanel(developer,"Shared Space") {
                            Column {
                                Text("Collision / placement diagnostics",color=PicoTheme.colorScheme.labelPrimary)
                                Text("Menu native: ${com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.native.enabled}; title ray: ${com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.titleRayHit}")
                                Button(onClick={scene.diagnoseClockBoundary();scene.diagnoseTodoClickRoute(todoExpanded,force=true);treeUi.diagnose()},enabled=ready) {Text("Run Shared collision probes")}
                                Text("Plane detection and Ivy painting diagnostics are available in Full Space. Shared Space uses no HMD/plane tracking.")
                            }
                        } else Box(Modifier.fillMaxSize())}
                    }
                }
                AttachmentPanel(attachmentSession.id(hudSpec.SHARED_ID),
                    size=with(panelDensity) { IntSize(hudSpec.CANVAS_DP.dp.roundToPx(),hudSpec.CANVAS_DP.dp.roundToPx()) },
                    alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    PicoTheme {
                        if(menu.sharedHost) com.ivory.magicgardenspatial.ui.hud.SystemButtonFace(menuOpen,deliveryState.dot,guideTarget.takeIf { !menuOpen }) { hud.tap("panel") }
                        else Box(Modifier.fillMaxSize())
                    }
                }
                AttachmentPanel(attachmentSession.id(menuSpec.SHARED_ID),
                    size=with(panelDensity) { IntSize(menuSpec.WIDTH_DP.dp.roundToPx(),menuSpec.HEIGHT_DP.dp.roundToPx()) },
                    alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    PicoTheme {
                        if(menu.sharedHost && menuOpen) {
                            // v1.1 menu redesign: two primary buttons, one per garden. The choice is not saved.
                            val enter:(Boolean)->Unit={ immersive ->
                                if(!hud.dragging && !departing) {
                                    releasePanels();treeUi.release();hud.release(); drag.release("ENTER_GARDEN_CANCEL")
                                    currentEvent(GardenEvent.Save)
                                    com.ivory.magicgardenspatial.platform.ImmersiveGarden.choose(immersive)
                                    if(immersive) com.ivory.magicgardenspatial.content.roomgarden.CourtyardPreload.start(skyContext)
                                    sendOff.play(scene.magicTree());departing=true
                                }
                            }
                            com.ivory.magicgardenspatial.ui.hud.SystemMenuPanel(
                            primaryLabel=menu.primaryLabel,
                            ready=sceneReady && hudPlacement.loaded && menu.interactive && !departing && !welcomeShown,
                            error=roomState.error ?: hudPlacement.error,
                            status=com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalTuning.SEND_OFF_LABEL.takeIf { departing },
                            onPrimary={ enter(false) },
                            secondLabel=com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.IMMERSIVE,
                            secondDescription=com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.IMMERSIVE_DESCRIPTION,
                            onSecond={ enter(true) },
                            onResetLayout={ if(!hud.dragging && !departing) resetLayout() },
                            devLabel=if(developerState.open) com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.DEV_CLOSE else com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.DEV_OPEN,
                            onDev=if(developerHost!=null && !developerState.busy) ({ developer.toggle();hud.close("dev") }) else null,
                            guideTarget=guideTarget,
                            onStartOver=if(!services.isTest && !departing) ({ com.ivory.magicgardenspatial.platform.WelcomeBack.askStartOver();hud.close("start-over") }) else null)
                        }
                        else Box(Modifier.fillMaxSize())
                    }
                }
                for(host in com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.all) {
                    AttachmentPanel(attachmentSession.id(host.id(false)),size=with(panelDensity) {IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx())},
                        alignment=AttachmentPanelComponent.Alignment.CENTER) {
                        com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Shared:Magic") {
                            Box(Modifier.fillMaxSize().semantics {contentDescription="Shared Space Magic Tree UI"}) {
                                com.ivory.magicgardenspatial.ui.magictree.MagicTreePanelBinding(progression,host.expanded,
                                    menu.sharedHost && magicLoaded && host.expanded==magicExpanded,
                                    onExpand={magicExpanded=true},onCollapse={magicExpanded=false},guide=guide,
                                    pulse=guidePulse,guideTarget=guideTarget)
                            }
                        }
                    }
                }
                for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(attachmentSession.id(host.attachmentId),size=size,alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Shared:Todo") {
                            TodoPanelBinding(todoController,expanded=host==TodoProjection.Expanded,
                                activeHost=menu.sharedHost && ready && todoAvailable && (host==TodoProjection.Expanded)==todoExpanded,
                                onCollapse={todoExpanded=false},onExpand={todoExpanded=true},
                                hint=guide.todoHint,charmHint=guide.todoCharm,guideTarget=guideTarget)
                        }
                    }
                }
                AttachmentPanel(attachmentSession.id(RewardPopupScene.ID),size=with(panelDensity) {IntSize(RewardPopupScene.WIDTH_DP.dp.roundToPx(),RewardPopupScene.HEIGHT_DP.dp.roundToPx())},
                    alignment=AttachmentPanelComponent.Alignment.CENTER) {
                    com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Shared:Popup") {
                        val notice=dueReward
                        if(menu.sharedHost && welcomeShown) {
                            val w=com.ivory.magicgardenspatial.platform.WelcomeBack
                            com.ivory.magicgardenspatial.ui.reward.WelcomeBackPanel(welcome,onContinue={ w.keepGarden() },onStartOver={ w.askStartOver() },
                                onCancel={ w.cancel() },onConfirm={
                                    if(welcome.stage==com.ivory.magicgardenspatial.platform.WelcomeBack.Stage.Confirm) {
                                        w.working()
                                        releasePanels();treeUi.release();hud.release();drag.release("START_OVER")
                                        currentEvent(GardenEvent.Save)
                                        // Not the composition's scope: the new garden replaces this screen while the call returns.
                                        w.scope.launch {
                                            val result=runCatching { application.developerProfiles.startOver { old -> application.plantPlacements(old).flushRoom() } }
                                            android.util.Log.i("MagicGardenProgression","START_OVER ok=${result.isSuccess} backup=${result.getOrNull()?.name} error=${result.exceptionOrNull()?.message}")
                                            if(result.isSuccess) w.done() else w.failed()
                                        }
                                    }
                                })
                        }
                        else if(menu.sharedHost && notice!=null) com.ivory.magicgardenspatial.ui.reward.RewardPopupPanel(notice,{delivery.confirm(notice.id)})
                        else Box(Modifier.fillMaxSize())
                    }
                }
                // Creation-time canvas sizes must not depend on the current expanded state.
                for (host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
                    val size=with(panelDensity) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) }
                    AttachmentPanel(attachmentSession.id(host.attachmentId), size = size,
                        alignment = AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                        com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Shared:Timer") {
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
                hud.create(content,attachments.entity(attachmentSession.id(hudSpec.SHARED_ID)),attachments.entity(attachmentSession.id(menuSpec.SHARED_ID))) { scene.registerPanel(it) }
                scene.registerPanel(attachments.entity(attachmentSession.id(RewardPopupScene.ID)))
                rewardPopup.create(content,attachments.entity(attachmentSession.id(RewardPopupScene.ID)))
                scene.registerPanel(rewardPopup.bar.entity()) // Plant gestures skip it; the popup owner places it.
                treeUi.create(content,attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID)))
                treeUi.bindToPlant()
                attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID))?.enabled=false
                scene.registerPanel(attachments.entity(attachmentSession.id(TemporaryTreePanelScene.ID)))
                scene.reconcile(currentState.pots,drag.activeId,currentState.tomatoClock,currentState.todoTree)
                currentState.tomatoClock?.let(scene::showLoadingMarker)
                scene.measureRegion(content)
                scene.attachTimerPanel(attachments.entity(attachmentSession.id(projection.attachmentId)), pomodoroUnlocked && menu.sharedHost && panelMotion.surface!=PanelSurface.Hidden, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(attachmentSession.id(todoProjection.attachmentId)),menu.sharedHost && ready && todoAvailable,todoScale,todoProjection)
                rotateBars.values.forEach { scene.attachControl(it.entity()) } // Children of the volume's owner, skipped by plant gestures.
                sceneReady=true
                StartupTrace.mark("SCENE_INITIAL_COMPLETE")
            },
            update={ content,attachments ->
                @Suppress("UNUSED_VARIABLE") val restoredRevision=presentationRevision
                @Suppress("UNUSED_VARIABLE") val layoutRevision=layoutTick
                scene.setPanelOffsets({ panelOffsets[com.ivory.magicgardenspatial.domain.model.PanelSpace.Shared,it] },plantPanelDrags.firstOrNull { it.second.dragging }?.first)
                developerHost?.sync(devAccessScale,devPanelScale,menu.sharedHost,developerState.open,
                    attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
                scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)
                rewardPopup.sync(popupDp,menu.sharedHost && (dueReward!=null || welcomeShown),attachments.entity(attachmentSession.id(RewardPopupScene.ID)),key=if(welcomeShown) "welcome" else dueReward?.id)
                scene.reconcile(state.pots,drag.activeId,state.tomatoClock,state.todoTree)
                scene.measureRegion(content)
                // A plant that is still growing in shows its panel when it has its size (the panel sits on its bounds).
                scene.attachTimerPanel(attachments.entity(attachmentSession.id(projection.attachmentId)), pomodoroUnlocked && menu.sharedHost && panelMotion.surface!=PanelSurface.Hidden && SpatialObjectType.TOMATO_CLOCK !in sharedArriving, panelScale, projection)
                scene.attachTodoPanel(attachments.entity(attachmentSession.id(todoProjection.attachmentId)),menu.sharedHost && ready && todoAvailable && SpatialObjectType.TODO_TREE !in sharedArriving,todoScale,todoProjection)
                if (state.treeNeedsPlacement && ready && todoAvailable) scene.placeTreeIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTodoTree(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed(Str.NO_ROOM_TODO.text())) },
                )
                if (state.clockNeedsPlacement && pomodoroUnlocked && menu.sharedHost) scene.placeClockIfNeeded(
                    onPlaced={ id,transform -> currentEvent(GardenEvent.MoveTomatoClock(id,transform)) },
                    onUnavailable={ currentEvent(GardenEvent.AssetLoadFailed(Str.NO_ROOM_POMODORO.text())) },
                )
                if(menu.sharedHost && hudPlacement.loaded) hud.place(hudPlacement.transform,null)
                @Suppress("UNUSED_VARIABLE") val menuRevision=menuOpen
                hud.sync(hudScale,menuScale,menu.sharedHost,true,
                    attachments.entity(attachmentSession.id(hudSpec.SHARED_ID)),attachments.entity(attachmentSession.id(menuSpec.SHARED_ID)))
                scene.bindMagicPanel(attachments.entity(attachmentSession.id(magicProfile.id(false))),treeScale,menu.sharedHost && magicLoaded && SpatialObjectType.MAGIC_TREE !in sharedArriving,magicExpanded)
                if(magicLoaded && magicPose.loaded) scene.placeMagicIfNeeded(magicStore::enqueue)
                // v1.1 rotate bars: shown with the plant's expanded panel.
                for((type,bar) in rotateBars) {
                    val expanded=when(type) {
                        SpatialObjectType.MAGIC_TREE -> magicLoaded && magicExpanded
                        SpatialObjectType.TODO_TREE -> ready && todoAvailable && todoExpanded
                        else -> pomodoroUnlocked && timerExpanded
                    }
                    val at=if(menu.sharedHost && expanded && type !in sharedArriving && drag.activeId==null) scene.rotateBarAt(type,bar.width/2+0.03f) else null
                    if(at!=null) bar.place(null,at,0f,true) else bar.hide()
                }
                scene.announce()
            },
        )
        if(menu.sharedHost && pomodoroUnlocked && !ready && state.tomatoClock!=null) {
            com.ivory.magicgardenspatial.ui.designsystem.GardenNotice(Str.LOADING_POMODORO.text(),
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
        runMagicTreeRuneVfx(context,"Shared",tree,services.rewards,snapshotFlow {visibility.shared && magicLoaded && SpatialObjectType.MAGIC_TREE !in sharedArriving},
            previewAllowed,services.epoch,admit={scene.ownsMagicTree(tree)},onAttached=scene::runeVfxAttached)
    }
    DisposableEffect(scene) {
        // The guide arrow is a child of a plant: stop and release it before the scene destroys the plants.
        onDispose { turnRelease();rotateBars.values.forEach { it.close() };releasePanels();switchPortal.close();sharedArrival.close();scene.onAdmitted=null;sparkleScene.close();sendOff.close();developerHost?.destroy();rewardPopup.destroy();treeUi.destroy(); hud.destroy(); drag.release("SCENE_DISPOSED"); scene.destroy() }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_RESUME) resumeSerial++
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                tapGate.cancel()
                releasePanels()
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

/** v1.1 switch between the gardens: when the second half (entering the other garden) may start. */
internal object GardenSwitch {
    const val GONE_TIMEOUT_MS = 6000L
    /** The old Stage has been gone for this long before the other one is opened. */
    const val SETTLE_MS = 600L
    /** The curtain (Workspace content hidden for a switch) is raised after this long whatever happens. */
    const val CURTAIN_MAX_MS = 12_000L
    /** The switch portal fills this part of the volume's smaller side (width or height). */
    const val PORTAL_FILL = 0.8f
    /** Scale of the switch portal (its rim picture is DIAMETER / 0.86 wide) in a volume of this half size; never larger than the garden's portal. */
    fun portalScale(halfX: Float, halfY: Float): Float =
        (minOf(halfX, halfY) * 2f * PORTAL_FILL / (com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalTuning.DIAMETER_M / 0.86f)).coerceIn(0.05f, 1f)
    /** Switch portals shown in the Shared Space; moments at which Workspace content was shown under the curtain (must stay 0). */
    val portals = java.util.concurrent.atomic.AtomicInteger()
    val flashes = java.util.concurrent.atomic.AtomicInteger()
    @Volatile var curtainDown = false
    val reopens = java.util.concurrent.atomic.AtomicInteger()
    val abandoned = java.util.concurrent.atomic.AtomicInteger()
    fun stageGone(context: android.content.Context, workspace: androidx.lifecycle.Lifecycle?): Boolean =
        (workspace == null || workspace.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) &&
        com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene.liveRoots.get() == 0 &&
            runCatching { context.getSelfSpaceState() == SpaceState.SHARED_SPACE }.getOrDefault(true)
}
