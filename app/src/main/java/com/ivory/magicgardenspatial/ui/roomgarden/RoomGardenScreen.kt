package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.text.Str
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
import com.ivory.magicgardenspatial.ui.roomgarden.components.GardenToolbar
import com.ivory.magicgardenspatial.content.InventoryPanelScene
import com.ivory.magicgardenspatial.content.roomgarden.FullHead
import com.ivory.magicgardenspatial.content.roomgarden.PanelFacingHold
import com.ivory.magicgardenspatial.content.roomgarden.quat
import com.ivory.magicgardenspatial.content.turn
import com.ivory.magicgardenspatial.content.MushroomClusterPlaceholder
import com.ivory.magicgardenspatial.domain.decor.DecorRules
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.decor.GrassPatches
import com.ivory.magicgardenspatial.ui.inventory.DecorSelect
import com.ivory.magicgardenspatial.domain.model.SpatialObjectSnapshot
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.ivory.magicgardenspatial.ui.inventory.InventoryPanel
import com.ivory.magicgardenspatial.ui.inventory.InventoryPresentation
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.ui.roomgarden.components.SurfacePlacementPanel
import com.ivory.magicgardenspatial.content.PotDragHandler
import com.ivory.magicgardenspatial.content.DeveloperPanelScene
import com.ivory.magicgardenspatial.ui.developer.components.*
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

/** v1.1: the menu's native title grab target ends before the Reset layout button at the right of the title line (metres). */
internal object RoomMenuGrab {
    const val WIDTH=.34f
    const val CENTRE_X=-.07f
}

/** [leaveGarden]: null = back to the Workspace; true / false = switch to the Immersive Garden / the room garden. */
@Composable
internal fun RoomGardenScreen(placements:com.ivory.magicgardenspatial.platform.PlantPlacementStores,leaveGarden:(Boolean?)->Unit) {
    val context=LocalContext.current
    val application=context.applicationContext as SpatialApplication
    val modeOwner=remember(application,context) {com.ivory.magicgardenspatial.content.SpaceEntityOwner(application.roomGarden,context,VisualSpace.Full)}
    val visibility by application.roomGarden.presentation.state.collectAsState()
    LaunchedEffect(modeOwner) {while(true) {modeOwner.observe();delay(100)}}
    val services by application.developerProfiles.services.collectAsState()
    val developer=application.developerPanel
    val developerState by developer.state.collectAsState()
    val developerHost=remember {if(application.developerProfiles.debugBuild) DeveloperPanelScene(true,modeOwner) else null}
    val attachmentSession=remember {com.ivory.magicgardenspatial.ui.roomgarden.UiAttachmentSession(com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace.Full)}
    val progressionState by services.rewards.state.collectAsState()
    // 5B revision: stage-0 gift and reveal-after-Confirm (display only; the ledger is not changed).
    val delivery=services.delivery
    val deliveryState by delivery.state.collectAsState()
    val giftPending by remember(delivery) {delivery.giftPending}.collectAsState(delivery.giftPendingNow())
    val pomodoroUnlocked by rememberUpdatedState(com.ivory.magicgardenspatial.ui.garden.PlantAccess.pomodoro(progressionState) &&
        com.ivory.magicgardenspatial.domain.progression.PlantTypes.PomodoroPlant !in deliveryState.withheld)
    val todoAvailable by rememberUpdatedState(!giftPending && com.ivory.magicgardenspatial.domain.progression.PlantTypes.ToDoTree !in deliveryState.withheld)
    val ivyRevealed=com.ivory.magicgardenspatial.domain.progression.PlantTypes.MagicIvy !in deliveryState.withheld
    val dueReward=com.ivory.magicgardenspatial.ui.reward.rememberDueReward(delivery)
    val rewardPopup=remember {com.ivory.magicgardenspatial.content.RewardPopupScene(true,modeOwner)}
    var popupPosition by remember {mutableStateOf<com.ivory.magicgardenspatial.domain.model.PopupPlacement.Pose?>(null)}
    val developmentClaims=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
    val navigation=application.roomGarden
    // v1.1 Immersive Garden: the mode of this Stage, decided at Enter Garden. False = the real-room garden, unchanged.
    val immersive=remember { com.ivory.magicgardenspatial.platform.ImmersiveGarden.active }
    val magicStore=placements.fullMagic(immersive)
    val magicPose by magicStore.state.collectAsState()
    var magicLoaded by remember {mutableStateOf(false)}
    LaunchedEffect(magicStore) {magicStore.initialize()}
    val layoutStore=placements.room(immersive)
    val layoutState by layoutStore.state.collectAsState()
    val state by navigation.state.collectAsState()
    val menu by rememberUpdatedState(com.ivory.magicgardenspatial.ui.hud.MainMenuPresentation.from(state).copy(sharedHost=visibility.shared,fullHost=visibility.full))
    val placement=remember { SurfacePlacementController() }
    val surfaceState by placement.state.collectAsState()
    val planeSession=remember { RoomPlaneSession(placement,
        diagnosticsEnabled=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0) }
    val garden=remember { if(immersive) com.ivory.magicgardenspatial.content.roomgarden.ImmersiveGardenSession(context.applicationContext) else null }
    val surfaces:com.ivory.magicgardenspatial.content.roomgarden.IvySurfaceSource=garden ?: planeSession
    // Where plants stand and items hang: the detected room, or the Immersive Garden's ground and panels.
    val supportsNow:()->List<com.ivory.magicgardenspatial.domain.surface.DetectedSurface> ={ garden?.supports() ?: planeSession.supportGeometry() }
    val wallFacesNow:(com.ivory.magicgardenspatial.domain.surface.SurfacePoint?)->List<com.ivory.magicgardenspatial.domain.decor.WallFace> ={ garden?.wallFaces(it) ?: planeSession.wallFaces(it) }
    // The Immersive Garden has no plane tracking: its surfaces are there from the start.
    val startSurfaces:()->Unit={ if(immersive) placement.tracking(true,"IMMERSIVE") else planeSession.start() }
    val ivy=remember { RoomIvySession(surfaces,context.applicationContext) }
    val ivyState by ivy.state.collectAsState()
    LaunchedEffect(surfaceState.debug) { ivy.setGuideOverlay(surfaceState.debug) }
    // v1.1 enter-garden transition: each plant grows in. Display only; saved poses and colliders are untouched.
    var arriving by remember { mutableStateOf(emptySet<SpatialObjectType>()) }
    val arrival=remember { com.ivory.magicgardenspatial.content.PlantArrivalScene("Full",1f) { arriving=it } }
    // The Immersive Garden's surroundings are attached first, so the sky exists before anything else is made.
    val scene=remember { RoomGardenScene(listOfNotNull(garden,planeSession,ivy),pomodoroUnlocked,modeOwner,arrival::prepare,immersive) }
    // MVP B1: spatial data access. A refusal is a normal state. The SDK-owned Stage activity gives the app no
    // permission callback, so the result is polled.
    // The Immersive Garden uses no spatial data: it never asks, and nothing waits for the permission.
    var spatialAccess by remember { mutableStateOf(immersive || com.ivory.magicgardenspatial.platform.SpatialDataAccess.granted(context)) }
    // MVP B2: one-time surface placement of the core plants, from one head pose sampled at entry.
    // QA P2-6: the receipt belongs to the profile, so a reset isolated test profile is placed again.
    val roomFrameScope=rememberCoroutineScope()
    // Round 7: the real-room garden's reference anchor. Saved poses are in the room's coordinates (RoomFrame); they
    // are turned into this session's Stage coordinates where they are shown (inStage) and back where they are saved
    // (inRoom). The frame is found once, before anything is shown, and kept until the garden closes. Immersive Garden:
    // none (its yard is fixed round the Stage's origin).
    val roomFrame=remember(services) { if(immersive) null else com.ivory.magicgardenspatial.content.roomgarden.RoomFrameAnchor(roomFrameScope,services.roomFrame) { scene.stageLocal(it) } }
    DisposableEffect(roomFrame) { onDispose { roomFrame?.close() } }
    val roomFrameReady=remember(roomFrame) { CompletableDeferred<Unit>().apply { if(roomFrame==null) complete(Unit) } }
    var roomFrameShown by remember(roomFrame) { mutableStateOf(roomFrame==null) }
    fun inStage(t:com.ivory.magicgardenspatial.domain.model.PotTransform)=roomFrame?.frame?.toStage(t) ?: t
    fun inRoom(t:com.ivory.magicgardenspatial.domain.model.PotTransform):com.ivory.magicgardenspatial.domain.model.PotTransform { roomFrame?.edited();return roomFrame?.frame?.toRoom(t) ?: t }
    fun inRoom(o:SpatialObjectSnapshot)=o.copy(transform=inRoom(o.transform))
    val settler=remember(scene,layoutStore,magicStore,services.epoch) { FullPlantSettler(scene,layoutStore,magicStore,services.surface(immersive),immersive,
        inStage={ roomFrame?.frame?.toStage(it) ?: it },inRoom={ roomFrame?.edited();roomFrame?.frame?.toRoom(it) ?: it }) }
    val currentSettler by rememberUpdatedState(settler)
    val playerFrame=remember { CompletableDeferred<com.ivory.magicgardenspatial.domain.surface.PlayerFrame>() }
    // v1.1: one small system button in place of the always-open menu; its position has its own new file.
    val menuPose by application.systemButtonFull.state.collectAsState()
    var menuOpen by remember { mutableStateOf(com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.pinOpen) }
    val treePose by application.roomTreePlacement.state.collectAsState()
    LaunchedEffect(application) {application.systemButtonFull.initialize();application.roomTreePlacement.initialize()}
    val menuGrab=remember {com.ivory.magicgardenspatial.content.SystemButtonScene(true,application.systemButtonFull::enqueue,modeOwner) { menuOpen=it }}
    // Drag bars fade with the ray (see PanelHover); a few steps per fade.
    LaunchedEffect(Unit) { while(true) { com.ivory.magicgardenspatial.content.PanelGrabBar.tickAll();delay(60) } }
    val treeGrab=remember {com.ivory.magicgardenspatial.content.roomgarden.RoomPanelGrab(
        "RoomTreeTitleGrab",.40f,.14f-.036f,.038f,application.roomTreePlacement::enqueue)}
    SideEffect {scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)}
    // v1.1 Inventory and decorative items (Mushroom Cluster, Grass Patch). Positions only: the reward ledger counts
    // the seeds and is never written from here.
    val decorStore=services.decor(immersive)
    val currentDecor by rememberUpdatedState(decorStore)
    val decorState by decorStore.state.collectAsState()
    LaunchedEffect(decorStore) { decorStore.initialize() }
    var decorMode by remember { mutableStateOf<DecorMode>(DecorMode.Idle) }
    // v1.1 Grass Patch: two per meadow stage (the delivered first gift and each claimed reward stage). Worked out
    // from what the profile already records; nothing is stored, so an older save needs no conversion.
    val grassGranted=GrassPatches.granted(giftDelivered=!giftPending,claimedStages=progressionState.claimedStageIds.size)
    // v1.1 Magic Door: worked out the same way (one door, in the room garden).
    val doors=com.ivory.magicgardenspatial.domain.decor.DerivedItems.doors(roomGarden=!immersive)
    val decorSeeds=remember(progressionState.seedQuantities,grassGranted,doors) { GrassPatches.seeds(progressionState.seedQuantities,grassGranted,doors=doors) }
    val currentDecorSeeds by rememberUpdatedState(decorSeeds)
    var grassReady by remember(scene) { mutableStateOf(false) }
    var decorModelsReady by remember(scene) { mutableStateOf(false) }
    var inventoryOpen by remember { mutableStateOf(false) }
    var inventoryKey by remember { mutableIntStateOf(0) }
    var inventoryReset by remember { mutableIntStateOf(0) }
    var inventoryPose by remember { mutableStateOf<com.ivory.magicgardenspatial.domain.model.PotVector?>(null) }
    val inventoryPanel=remember { InventoryPanelScene(modeOwner) }
    val ivyStrokes=services.strokes(immersive).state.collectAsState().value.snapshot.strokes.size
    // v1.1: the Inventory is an entry of the system menu; the tool bar exists only inside a mode.
    val inventoryAvailable=InventoryPresentation.barShown(progressionState,ivyRevealed,ivyStrokes)
    // v1.1: the Immersive Garden's house door was tapped: it shows its one "Back to room" button. In memory only.
    var doorPrompt by remember { mutableStateOf(false) }
    val barShown=InventoryPresentation.toolsShown(ivyState.editing,decorMode) || doorPrompt
    // Red dots: opening the Inventory clears the one on the system button, closing it clears the slots'. In memory only.
    val inventorySeen=remember { booleanArrayOf(false) }
    LaunchedEffect(inventoryOpen,delivery) {
        if(inventoryOpen) { inventorySeen[0]=true;delivery.inventoryOpened();services.inventoryGuide.update { it.copy(inventoryOpened=true) } }
        else if(inventorySeen[0]) { inventorySeen[0]=false;delivery.inventoryClosed() }
    }
    SideEffect { menuGrab.dotShown={ deliveryState.dot } }
    val snapRelease=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val anchorScope=rememberCoroutineScope()
    // Immersive Garden: no world anchors; an item on a panel is kept by its saved place alone.
    val wallAnchors=remember(services) { if(immersive) null else com.ivory.magicgardenspatial.content.roomgarden.WallDecorAnchors(anchorScope,services.wallAnchors) }
    DisposableEffect(wallAnchors) { onDispose { wallAnchors?.close() } }
    val seenItems=remember { intArrayOf(-1) }
    val releaseScope=rememberCoroutineScope()
    val drag=remember(scene,layoutStore) { PotDragHandler(scene,select={},changed={ snapshot ->
        planeSession.highlightSupports(false) // QA2 P1-C: every release path ends the surface highlight.
        planeSession.highlightWalls(false)
        if(snapshot.type.wallMounted) {
            // v1.1 wall item: it stays where it was slid to on its frozen wall, flush and upright; no floor snap.
            val face=scene.endWallDrag()
            val p=snapshot.transform.position
            val pose=if(face!=null) snapshot.copy(transform=com.ivory.magicgardenspatial.domain.decor.WallMount.pose(face,com.ivory.magicgardenspatial.domain.surface.SurfacePoint(p.x,p.y,p.z))) else snapshot
            scene.place(pose)
            releaseScope.launch {
                val ok=currentDecor.move(pose.id,inRoom(pose.transform))
                android.util.Log.i("MagicGardenDecor","DECOR_MOVED id=${pose.id} saved=$ok wall=${face?.id} position=${pose.transform.position}")
                // A world anchor for the released pose (its own file); without one the saved Stage pose is used.
                if(ok && face!=null) wallAnchors?.attach(pose.id,pose.transform)
            }
            return@PotDragHandler
        }
        // v1.1: a floor-only item (Magic Door, Meadow) comes to rest on a floor, never on a table.
        val supports=supportsNow().let { all -> if(snapshot.type.floorOnly) com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement.floors(all) else all }
        val snapped=if(snapRelease.get()) scene.footprint(snapshot.id)?.let { placement.snapReleased(snapshot,it,supports) } else null
        val pose=snapped?.objectPose ?: snapshot
        scene.place(pose)
        android.util.Log.i("MagicGardenRoom","FULL_PLANT_RELEASED type=${pose.type} snapped=${snapped!=null} surface=${snapped?.detectedPlaneId} " +
            "from=${snapshot.transform.position} position=${pose.transform.position} supports=${supports.map { it.label+"@"+"%.2f".format(it.vertices.map { v -> v.y }.average()) }}")
        // The player placed it with the room known: the one-time surface placement never moves this plant again.
        // A release while no surface is known (spatial access refused) is not a surface choice; the plant is
        // still set on a surface once when planes arrive (QA: plants dragged during refusal stayed floating).
        if(pose.type.decorative) {
            // Headset round: an item is moved like a core plant; the release is saved.
            releaseScope.launch {
                val ok=currentDecor.move(pose.id,inRoom(pose.transform))
                android.util.Log.i("MagicGardenDecor","DECOR_MOVED id=${pose.id} saved=$ok position=${pose.transform.position}")
            }
        } else {
        if(snapRelease.get() && supports.isNotEmpty()) releaseScope.launch { currentSettler.moved(pose.type) }
        if(pose.type==SpatialObjectType.MAGIC_TREE) magicStore.enqueue(inRoom(pose.transform))
        else layoutStore.enqueue(inRoom(pose))
        }
    }) }
    LaunchedEffect(scene,arrival) { while(true) { arrival.sync(menu.fullHost,drag.activeId,ivyState.editing);delay(50) } }
    // v1.1 Immersive Garden: a soft contact shadow under every plant and decoration (a held one has none until it is set down).
    if(garden!=null) LaunchedEffect(scene,garden) { while(true) { runCatching { garden.objectShadows(scene.shadowSpots(drag.activeId)) };delay(120) } }
    // v1.1 movable panels: each one is moved by the small bar under it. Plant panels keep an offset from their
    // plant (saved, Full Space entries); the Ivy toolbar is remembered for this app run; the popup is not kept.
    val panelLayout=application.panelLayout
    val panelOffsets by panelLayout.state.collectAsState()
    var layoutTick by remember { mutableIntStateOf(0) }
    val toolbarEntity=remember { arrayOfNulls<com.pico.spatial.core.ecs.Entity>(1) }
    val toolbarBar=remember { com.ivory.magicgardenspatial.content.PanelGrabBar("RoomIvyToolbarBar",true,"Full:Toolbar") }
    val toolbarMoved=remember { arrayOfNulls<com.pico.spatial.core.math.Vector3>(1) }
    // v1.1 panel facing: a garden panel's direction is never saved or kept. It is worked out from the head when the
    // panel is shown and whenever it is moved. Without a head sample the player is assumed at the Stage origin.
    val toolsFacing=remember { PanelFacingHold() }
    val headFallback=remember { arrayOf(com.ivory.magicgardenspatial.domain.model.PotVector(0f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.NominalEyeHeight,0f)) }
    DisposableEffect(visibility.full) {
        if(visibility.full) FullHead.start()
        onDispose { FullHead.stop() }
    }
    val plantPanelDrags=remember(scene,panelLayout) { listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).map { type ->
        val key=checkNotNull(com.ivory.magicgardenspatial.domain.model.PanelKey.of(type))
        type to com.ivory.magicgardenspatial.content.PanelDrag("Full:${key.name}",{ scene.panelBar(type) },{ scene.dragPanel(type,it) },
            { scene.panelDragEnded(type);panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,key,scene.panelOffset(type)) })
    } }
    // Headset round: a moved plant panel that is out of reach, or whose place is not a number, is back on its plant; that is saved.
    DisposableEffect(scene,panelLayout) {
        scene.onPanelRecovered={ type,reason -> com.ivory.magicgardenspatial.domain.model.PanelKey.of(type)?.let { key ->
            panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,key,com.ivory.magicgardenspatial.domain.model.PanelOffset.Zero)
            android.util.Log.i("MagicGardenRoom","PANEL_RECOVERY_SAVED key=${key.key} reason=$reason") } }
        // Round 8: a panel brought back to within the limit of its plant keeps that new place.
        scene.onPanelPulledBack={ type,offset -> com.ivory.magicgardenspatial.domain.model.PanelKey.of(type)?.let { key ->
            panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,key,offset) } }
        onDispose { scene.onPanelRecovered={ _,_ -> };scene.onPanelPulledBack={ _,_ -> } }
    }
    val toolbarDefault={ com.pico.spatial.core.math.Vector3(-0.8f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullToolbarBottom(null),-1.65f) }
    val toolbarDrag=remember(scene) { com.ivory.magicgardenspatial.content.PanelDrag("Full:Toolbar",{ toolbarBar },{ d ->
        toolbarEntity[0]?.let { tools ->
            val p=tools.transform().position
            // Round 8: the tool panel follows the view, so it may be anywhere round the player (no box in front of the entry pose).
            val boxed=if(com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS_FOLLOW) com.pico.spatial.core.math.Vector3(p.x+d.x,(p.y+d.y).coerceIn(.3f,2.6f),p.z+d.z)
                else com.pico.spatial.core.math.Vector3((p.x+d.x).coerceIn(-3f,3f),(p.y+d.y).coerceIn(.3f,2.6f),(p.z+d.z).coerceIn(-4f,-.4f))
            // Headset round: the tool bar stays within the player's reach while it is dragged.
            val next=toolbarDefault().let { def -> com.ivory.magicgardenspatial.domain.model.PanelReach.clamp(com.ivory.magicgardenspatial.domain.model.PotVector(boxed.x,boxed.y,boxed.z),scene.headPlace(),com.ivory.magicgardenspatial.domain.model.PotVector(def.x,def.y,def.z)) }
                ?.let { com.pico.spatial.core.math.Vector3(it.x,it.y,it.z) } ?: p
            val facing=toolsFacing.update(next,true,FullHead.inFrameOf(tools.getParent(),headFallback[0]))
            tools.transform().setPosition(next).setQuaternion(facing.quat())
            toolbarBar.place(null,next+facing.rotation.turn(com.pico.spatial.core.math.Vector3(0f,-com.ivory.magicgardenspatial.content.PanelGrabBar.DROP,com.ivory.magicgardenspatial.content.PanelGrabBar.FRONT)),true,facing.quat())
        }
    },{ toolbarEntity[0]?.transform()?.position?.let {
        toolbarMoved[0]=it
        panelLayout.toolbar=com.ivory.magicgardenspatial.domain.model.PotVector(it.x,it.y,it.z)
        android.util.Log.i("MagicGardenRoom","IVY_TOOLBAR_MOVED position=$it")
    } }) }
    val popupDrag=remember(rewardPopup) { com.ivory.magicgardenspatial.content.PanelDrag("Full:Popup",{ rewardPopup.bar },rewardPopup::dragBy,{}) }
    // The tray keeps the place it was dragged to until the app closes (not saved).
    val inventoryDrag=remember(inventoryPanel) { com.ivory.magicgardenspatial.content.PanelDrag("Full:Inventory",{ inventoryPanel.bar },inventoryPanel::dragBy,{
        inventoryPanel.currentPlace()?.let { panelLayout.inventory=it;android.util.Log.i("MagicGardenDecor","INVENTORY_MOVED place=$it") }
    }) }
    val panelDrags=remember(plantPanelDrags,toolbarDrag,popupDrag,inventoryDrag) { plantPanelDrags.map { it.second }+toolbarDrag+popupDrag+inventoryDrag }
    fun releasePanels() { panelDrags.forEach { it.release() } }
    DisposableEffect(panelDrags) {
        panelDrags.forEach { com.ivory.magicgardenspatial.content.PanelDragDiagnostics.drags[it.name]=it }
        onDispose { panelDrags.forEach { com.ivory.magicgardenspatial.content.PanelDragDiagnostics.drags.remove(it.name,it) } }
    }
    val gate=remember { TomatoTapGate() }
    // v1.1: tap or drag. A press moves nothing until it has travelled about 1 cm or lasted about 0.25 s.
    val press=remember { com.ivory.magicgardenspatial.domain.model.PressIntent() }
    val pressTarget=remember { arrayOfNulls<com.pico.spatial.core.ecs.Entity>(1) }
    var panels by remember { mutableStateOf(RoomPlantPanels()) }
    val todoController=remember(services.tasks) { TodoPanelController(services.tasks) }
    val timer by services.timer.state.collectAsState()
    LaunchedEffect(services.epoch) {panels=RoomPlantPanels();gate.cancel()}
    // Headset round (2026-12-03): no edit mode. An item is moved and turned like a core plant (saved on release).
    // A tap on an item shows its rotate bar and one Take back button; a tap on it again, or elsewhere, hides them.
    // One item at a time; exclusive with the Ivy modes.
    val decorScope=rememberCoroutineScope()
    // v1.1 wall items: a short line in the tray when one cannot be hung (no wall in front); it clears itself.
    var decorHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(decorHint) { if(decorHint!=null) { delay(6_000);decorHint=null } }
    /** Hides the selected item's controls. Nothing is undone: every move and turn was saved when it was released. */
    fun cancelDecor(reason:String) {
        if(doorPrompt) { doorPrompt=false;android.util.Log.i("MagicGardenDecor","DOOR_PROMPT shown=false reason=$reason") }
        val mode=decorMode
        if(mode==DecorMode.Idle) return
        if(mode is DecorMode.Selected && mode.busy) return // Take back is being saved; its result ends the selection.
        decorMode=DecorMode.Idle
        android.util.Log.i("MagicGardenDecor","DECOR_SELECT_END id=${(mode as? DecorMode.Selected)?.id} reason=$reason")
    }
    /** A tap on a placed item: shows its controls, or hides them when it is the selected one. */
    fun itemTap(id:String) {
        if(ivy.editing) return
        if(DecorSelect.hides(decorMode,id)) { cancelDecor("tap_again");return }
        if(!DecorSelect.selects(decorMode,id)) return
        val record=currentDecor.state.value.takeIf { it.editable }?.snapshot?.records?.firstOrNull { it.id==id } ?: return
        scene.get(id)?.takeIf { it.type==record.type.objectType } ?: return
        gate.cancel();placement.cancel()
        decorMode=DecorMode.Selected(record.type,id)
        android.util.Log.i("MagicGardenDecor","DECOR_SELECTED id=$id type=${record.type.key}")
    }
    LaunchedEffect(services.epoch) { cancelDecor("profile");inventoryOpen=false }
    LaunchedEffect(ivyState.editing) { if(ivyState.editing) { inventoryOpen=false;cancelDecor("ivy") } }
    val enterDraw:()->Unit={
        // B1: without spatial data there is no wall to draw on; ask again instead of entering.
        if(!immersive && !com.ivory.magicgardenspatial.platform.SpatialDataAccess.granted(context)) com.ivory.magicgardenspatial.platform.SpatialDataAccess.request(context)
        else {gate.cancel(); drag.release("IVY_PLANTING_BEGIN"); placement.cancel(); cancelDecor("ivy"); ivy.enter()}
    }
    val enterErase:()->Unit={gate.cancel(); drag.release("IVY_ERASE_BEGIN"); placement.cancel(); cancelDecor("ivy"); ivy.enterErase()}
    // A tap on a decoration slot: one item is put on a surface in front of the player and saved (it counts as
    // placed). There is no edit step; the tray stays open.
    val beginPlace:(DecorType)->Unit={ type ->
        cancelDecor("place_another")
        if(decorMode==DecorMode.Idle && !ivy.editing && decorState.editable && (type!=DecorType.GrassPatch || scene.grassReady) &&
            (scene.decorModels!=null || type.objectType !in com.ivory.magicgardenspatial.content.DecorModels.entries()) &&
            DecorRules.canPlace(currentDecorSeeds,decorState.snapshot.records,type)) {
            gate.cancel();drag.release("DECOR_PLACE_BEGIN");placement.cancel()
            val preparing=DecorMode.Spawning(type,java.util.UUID.randomUUID().toString())
            decorMode=preparing
            decorScope.launch {
                // In front of where the player is now: a table first, else the floor (the core plants' rule), clear of
                // what already stands there. Without a known surface: the comfort pose in front of the player.
                val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
                val sampled=com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.samplePose(800)
                val head=sampled?.first?.let(scene::stageLocal)?.takeIf {defaults.measured(it.y) && it.x.isFinite() && it.z.isFinite()}
                val tip=sampled?.let { scene.stageLocal(it.first+it.second) }
                val frame=if(head!=null && tip!=null) com.ivory.magicgardenspatial.domain.surface.PlayerFrame(
                    com.ivory.magicgardenspatial.domain.surface.SurfacePoint(head.x,head.y,head.z),
                    com.ivory.magicgardenspatial.domain.surface.SurfacePoint(tip.x-head.x,tip.y-head.y,tip.z-head.z))
                    else withTimeoutOrNull(100) { playerFrame.await() } ?: com.ivory.magicgardenspatial.domain.surface.PlayerFrame(
                        com.ivory.magicgardenspatial.domain.surface.SurfacePoint(0f,defaults.NominalEyeHeight,0f))
                if(type.wall) {
                    // v1.1 wall item: on the nearest wall in front, about eye height. No wall there: a hint, nothing placed.
                    val faces=if(spatialAccess) wallFacesNow(frame.head) else emptyList()
                    // 2026-12-05 crash fix: the scene is read here, on the main thread (an entity must never be read from
                    // a worker: the headset stops the app). Only the pure search runs on the worker.
                    val taken=scene.wallItems()
                    val spot=withContext(Dispatchers.Default) {
                        val mount=com.ivory.magicgardenspatial.domain.decor.WallMount
                        mount.spot(faces,frame.head,frame.forward,taken) ?: if(!immersive) null else
                            // Immersive Garden: there is no wall in front (only the fence), so the nearest wall to where the
                            // player looks is used: the item is hung there and the player turns to see it.
                            faces.map { f -> f to f.vertices.reduce { a,b -> a+b }.let { c -> (c*(1f/f.vertices.size))-frame.head } }
                                .map { (f,d) -> f to com.ivory.magicgardenspatial.domain.surface.SurfacePoint(d.x,0f,d.z) }
                                .filter { it.second.length()>0.05f }
                                .sortedByDescending { (_,d) -> (d*(1f/d.length())).dot(frame.ahead) }
                                .firstNotNullOfOrNull { (f,d) -> mount.spot(listOf(f),frame.head,d,taken) }
                    }
                    val pose=spot?.let { com.ivory.magicgardenspatial.domain.decor.WallMount.pose(it.face,it.point) }
                    val saved=pose!=null && decorMode==preparing &&
                        runCatching { com.ivory.magicgardenspatial.domain.model.LayoutValidation.validate(listOf(com.ivory.magicgardenspatial.domain.model.FlowerpotData(preparing.id,pose))) }.isSuccess &&
                        currentDecor.place(type,preparing.id,inRoom(pose))
                    val added=saved && (scene.get(preparing.id)!=null || scene.addDecor(SpatialObjectSnapshot(preparing.id,type.objectType,pose!!)))
                    if(decorMode==preparing) decorMode=DecorMode.Idle
                    if(spot==null) decorHint=if(spatialAccess) InventoryCopy.NO_WALL else InventoryCopy.NO_WALL_ACCESS
                    android.util.Log.i("MagicGardenDecor","DECOR_SPAWNED type=${type.key} id=${preparing.id} saved=$saved added=$added source=${if(spot==null) "no_wall" else "wall"} " +
                        "surface=${spot?.face?.id} position=${pose?.position} walls=${faces.size} head=${frame.head}")
                    if(saved) wallAnchors?.attach(preparing.id,pose!!)
                    return@launch
                }
                val floorOnly=type.objectType.floorOnly
                val request=com.ivory.magicgardenspatial.domain.surface.PlantRequest(preparing.id,when(type) {
                    DecorType.MushroomCluster -> MushroomClusterPlaceholder.footprint
                    DecorType.MagicDoor -> com.ivory.magicgardenspatial.content.MagicDoor.footprint
                    DecorType.Meadow -> return@launch // Never offered (the item is gone).
                    else -> com.ivory.magicgardenspatial.content.GrassPatchTuning.footprint
                },0f,floorOnly)
                val supports=if(spatialAccess) supportsNow() else emptyList()
                val occupied=scene.occupied()
                val rest=if(supports.isEmpty()) null else withContext(Dispatchers.Default) {
                    com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement.choose(supports,frame,listOf(request),occupied)[preparing.id] }
                // No surface known: a floor-only item stands at the Stage's floor level in front of the player (it is never left floating).
                val p=rest?.position ?: if(floorOnly) frame.point(com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement.FLOOR_FORWARD,0f,-request.footprint.min.y)
                    else com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement.comfort(frame,request)
                val pose=com.ivory.magicgardenspatial.domain.model.PotTransform(com.ivory.magicgardenspatial.domain.model.PotVector(p.x,p.y,p.z))
                // Saved and acknowledged before the item appears.
                val saved=decorMode==preparing &&
                    runCatching { com.ivory.magicgardenspatial.domain.model.LayoutValidation.validate(listOf(com.ivory.magicgardenspatial.domain.model.FlowerpotData(preparing.id,pose))) }.isSuccess &&
                    currentDecor.place(type,preparing.id,inRoom(pose))
                val added=saved && (scene.get(preparing.id)!=null || scene.addDecor(SpatialObjectSnapshot(preparing.id,type.objectType,pose)))
                if(decorMode==preparing) decorMode=DecorMode.Idle
                android.util.Log.i("MagicGardenDecor","DECOR_SPAWNED type=${type.key} id=${preparing.id} saved=$saved added=$added source=${when {rest==null->"comfort";rest.surfaceId==null->"floor-level";rest.table->"table";else->"floor"}} " +
                    "surface=${rest?.surfaceId} position=$p supports=${supports.size} occupied=${occupied.size} head=${frame.head}")
            }
        }
    }
    // Take back: the record is deleted and acknowledged first (its seed is available again); the scene then follows the store.
    val takeBackEdit:()->Unit={
        (decorMode as? DecorMode.Selected)?.takeIf { !it.busy }?.let { mode ->
            gate.cancel();drag.release("DECOR_TAKE_BACK")
            val saving=mode.copy(busy=true,error=null)
            decorMode=saving
            decorScope.launch {
                val ok=currentDecor.takeBack(mode.id)
                android.util.Log.i("MagicGardenDecor","DECOR_TAKEN_BACK id=${mode.id} saved=$ok remaining=${currentDecor.state.value.snapshot.records.size}")
                if(ok) { scene.removeDecor(mode.id);if(mode.type.wall) wallAnchors?.forget(mode.id) }
                if(decorMode==saving) decorMode=if(ok) DecorMode.Idle else mode.copy(error=InventoryCopy.SAVE_FAILED)
            }
        }
    }
    // An item that left the store (another profile, a reset) cannot stay selected.
    LaunchedEffect(decorMode,decorState) {
        val mode=decorMode as? DecorMode.Selected ?: return@LaunchedEffect
        if(!mode.busy && decorState.loaded && decorState.snapshot.records.none { it.id==mode.id }) decorMode=DecorMode.Idle
    }
    // v1.1 rotate bars. Core plants: one each, shown with the plant's expanded panel; the turn is saved on release.
    // Item: one, shown while the item is selected; its turn is saved the same way, in the decorations file.
    val plantBars=remember(scene) { listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)
        .associateWith { com.ivory.magicgardenspatial.content.RotateBar("Room${it.name}RotateBar",true) } }
    val itemBar=remember(scene) { com.ivory.magicgardenspatial.content.RotateBar("RoomItemRotateBar",true,ring=true) }
    val allBars=remember(plantBars,itemBar) { plantBars.values+itemBar }
    fun barTarget(bar:com.ivory.magicgardenspatial.content.RotateBar):String?=
        if(bar===itemBar) (decorMode as? DecorMode.Selected)?.takeIf { !it.busy && !it.type.wall }?.id // A wall item has no rotate bar.
        else plantBars.entries.firstOrNull { it.value===bar }?.let { scene.plant(it.key)?.id }
    fun saveTurn(snapshot:SpatialObjectSnapshot) {
        when(snapshot.type) {
            SpatialObjectType.MOONBELL_LANTERN -> Unit // Never turned: a wall item always faces out of its wall.
            SpatialObjectType.MUSHROOM_CLUSTER,SpatialObjectType.GRASS_PATCH,SpatialObjectType.MAGIC_DOOR,SpatialObjectType.MEADOW -> decorScope.launch {
                val ok=currentDecor.move(snapshot.id,inRoom(snapshot.transform))
                android.util.Log.i("MagicGardenDecor","DECOR_TURNED id=${snapshot.id} saved=$ok rotation=${snapshot.transform.rotation}")
            }
            SpatialObjectType.MAGIC_TREE -> magicStore.enqueue(inRoom(snapshot.transform))
            else -> layoutStore.enqueue(inRoom(snapshot))
        }
        android.util.Log.i("MagicGardenRoom","OBJECT_TURN_END type=${snapshot.type} rotation=${snapshot.transform.rotation}")
    }
    val turnTapAt=remember { java.util.concurrent.ConcurrentHashMap<String,Long>() }
    /** A tap on an end of a rotate bar: one step, saved at once. Two reports of one tap count once. */
    fun turnTap(id:String,steps:Int) {
        val now=android.os.SystemClock.uptimeMillis()
        if(steps==0 || now-(turnTapAt[id] ?: 0L)<com.ivory.magicgardenspatial.content.RotateBar.TAP_DEBOUNCE_MS) return
        turnTapAt[id]=now
        val base=scene.get(id)?.snapshotObject()?.transform?.rotation ?: return
        scene.turn(id,base,steps)?.let(::saveTurn)
        layoutTick++
    }
    // A pull of a rotate handle: the rotation from before the pull, and the steps applied so far.
    val turnPull=remember { arrayOfNulls<Any>(3) } // [bar, id, base rotation]
    val turnApplied=remember { intArrayOf(0) }
    fun turnStart(bar:com.ivory.magicgardenspatial.content.RotateBar):Boolean {
        val id=barTarget(bar) ?: return false
        val base=scene.get(id)?.snapshotObject()?.transform?.rotation ?: return false
        turnPull[0]=bar;turnPull[1]=id;turnPull[2]=base;turnApplied[0]=0
        bar.startHandle();return bar.dragging
    }
    fun turnDrag(delta:com.pico.spatial.core.math.Vector3?) {
        val bar=turnPull[0] as? com.ivory.magicgardenspatial.content.RotateBar ?: return
        val steps=bar.dragHandle(delta ?: return)
        if(steps!=turnApplied[0]) {
            scene.turn(turnPull[1] as String,turnPull[2] as com.ivory.magicgardenspatial.domain.model.PotRotation,steps)
            turnApplied[0]=steps;layoutTick++
        }
    }
    fun turnRelease() {
        val bar=turnPull[0] as? com.ivory.magicgardenspatial.content.RotateBar ?: return
        val id=turnPull[1] as String
        turnPull[0]=null;turnPull[1]=null;turnPull[2]=null
        bar.releaseHandle()
        if(turnApplied[0]!=0) scene.get(id)?.snapshotObject()?.let(::saveTurn)
        turnApplied[0]=0
    }
    val turning:()->Boolean={ turnPull[0]!=null }
    SideEffect { com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.let { d ->
        d.mode=decorMode;d.inventoryOpen=inventoryOpen;d.barShown=inventoryAvailable;d.toolsShown=barShown
        d.openInventory={ if(inventoryAvailable && !ivyState.editing) inventoryOpen=true }
        d.drag=drag;d.panel=inventoryPanel
        d.tapItem={ id -> itemTap(id) };d.tapPlant={ type -> if(!ivy.editing && scene.plant(type)!=null) { gate.begin();cancelDecor("tap_elsewhere");panels=panels.tap(type,gate) } };d.tapElsewhere={ cancelDecor("tap_elsewhere") };d.shortcut={ cancelDecor("shortcut") }
        d.turnTap={ id,steps -> turnTap(id,steps) }
        d.turnPull={ id,notches -> allBars.firstOrNull { barTarget(it)==id }?.let { bar ->
            if(turnStart(bar)) { turnDrag(com.pico.spatial.core.math.Vector3(notches*bar.notch,0f,0f));turnRelease() } } }
        plantBars.forEach { (type,bar) -> d.rotateBars[type.name]=bar };d.rotateBars["Item"]=itemBar
    } }
    // A / X hides the selected item's controls, like it leaves an Ivy mode. The observer runs only while an item is selected.
    val editShortcut=remember { com.ivory.magicgardenspatial.content.roomgarden.EditShortcut() }
    val editingId=(decorMode as? DecorMode.Selected)?.id
    DisposableEffect(editingId!=null) {
        if(editingId!=null) editShortcut.start()
        onDispose { editShortcut.stop() }
    }
    // The HUD follows the item; it turns to the player's head when the edit starts and whenever the item moves.
    LaunchedEffect(editingId) {
        val id=editingId ?: return@LaunchedEffect
        var last:com.pico.spatial.core.math.Vector3?=null
        while(true) {
            delay(50)
            if(editShortcut.pressed()) { cancelDecor("shortcut");break }
            val now=scene.get(id)?.root?.transform()?.position
            if(now!=last) { last=now;layoutTick++ }
        }
    }
    /** v1.1 wall item: grabbed, it slides along the wall it hangs on, frozen as that wall is now. @return whether it is in the hand. */
    fun grabWallItem(item:com.ivory.magicgardenspatial.content.SpatialObjectInstance,target:com.pico.spatial.core.ecs.Entity?):Boolean {
        val head=scene.headPlace()?.let { h -> com.ivory.magicgardenspatial.domain.surface.SurfacePoint(h.x,h.y,h.z) }
        val at=item.root.transform().position.let { p -> com.ivory.magicgardenspatial.domain.surface.SurfacePoint(p.x,p.y,p.z) }
        val faces=wallFacesNow(head)
        val face=com.ivory.magicgardenspatial.domain.decor.WallMount.seat(faces,at)
        android.util.Log.i("MagicGardenDecor","WALL_DRAG id=${item.id} wall=${face?.id} walls=${faces.size}")
        if(face==null) return false
        // Round 7: every wall there is now (frozen), so the item can be taken from this wall onto any other.
        scene.beginWallDrag(item.id,face,faces)
        drag.start(target)
        if(drag.activeId==item.id) { planeSession.highlightWalls(true,head,face.id);return true }
        scene.endWallDrag();return false
    }
    SideEffect { com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.let { d ->
        // Round 7 tests: a release as the pointer's own release does it (with the snap to a surface), and where the star button is.
        d.releaseSnapped={ snapRelease.set(true);try { drag.release("ROOM_DRAG_END") } finally { snapRelease.set(false) } }
        d.menuPlace={ menuGrab.place };d.roomFrame={ roomFrame?.let { it.state.name to it.frame } }
        d.grabWall={ id -> scene.get(id)?.takeIf { it.type.wallMounted && DecorSelect.movable(decorMode) && currentDecor.state.value.editable }?.let { grabWallItem(it,it.root) }==true }
        d.hint=decorHint;d.walls={ wallFacesNow(scene.headPlace()?.let { h -> com.ivory.magicgardenspatial.domain.surface.SurfacePoint(h.x,h.y,h.z) }) };d.highlightedWalls={ planeSession.highlightedWalls() }
    } }
    /** A tap on a plant or an item, from the tap gesture or from a short press. One press counts once ([gate]). */
    fun objectTap(target:com.ivory.magicgardenspatial.content.SpatialObjectInstance) {
        if(target.type.decorative) {
            // A tap on an item shows its rotate bar and Take back button; a tap on it again hides them.
            if(gate.acceptTap()) itemTap(target.id)
        } else {
            cancelDecor("tap_elsewhere") // A tap elsewhere hides the item's controls; the plant's own tap still counts.
            panels=panels.tap(target.type,gate)
            android.util.Log.i("MagicGardenRoom","ROOM_PLANT_TAP type=${target.type} panels=$panels")
        }
    }
    LaunchedEffect(todoAvailable) {if(!todoAvailable) panels=panels.copy(todoExpanded=false)}
    // 5B guide: presentation only. A new step opens the Magic Tree panel once; a later collapse is respected.
    val guide=com.ivory.magicgardenspatial.ui.onboarding.rememberGardenGuide(services,com.ivory.magicgardenspatial.ui.onboarding.GuideSpace.Full,
        visibility.full,panels.todoExpanded,panels.timerExpanded,application.developerProfiles.debugBuild && services.isTest,roomGarden=!immersive)
    LaunchedEffect(services.epoch,guide.openKey) {if(guide.openKey!=null) panels=panels.copy(magicExpanded=true)}
    val motion=rememberPanelMotion(PanelMotionPolicy.desired(panels.timerExpanded,timer?.phase))
    var sceneReady by remember { mutableStateOf(false) }
    // Polish: one bounded head-height sample per Stage session, for default (unsaved) UI heights only.
    var comfortEye by remember { mutableStateOf<Float?>(null) }
    val comfortApplied=remember { booleanArrayOf(false,false) } // [toolbar, menu]
    LaunchedEffect(sceneReady) {
        if(!sceneReady) return@LaunchedEffect
        val sampled=com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.samplePose()
        val world=sampled?.first
        val head=world?.let(scene::stageLocal)
        val tip=sampled?.let { scene.stageLocal(it.first+it.second) }
        val local=head?.y
        // Round 7: on entering either garden the star button starts in front of the player (a place saved from an
        // earlier visit was relative to where they stood and looked then).
        // (Tests: the emulator's head does not move; FullHead.testView stands in for it here as it does for the following.)
        val entryView=FullHead.testView?.let { FullHead.viewIn(scene.sessionRoot()) }
            ?: if(head!=null && tip!=null) com.ivory.magicgardenspatial.domain.model.PotVector(head.x,head.y,head.z) to com.ivory.magicgardenspatial.domain.model.PotVector(tip.x-head.x,0f,tip.z-head.z) else null
        if(entryView!=null) {
            val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
            val default=com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.fullDefault(defaults.fullMenuBottom(entryView.first.y.takeIf(defaults::measured)))
            // Round 8: inside the visible range, as when it is called by the thumbstick.
            val front=com.ivory.magicgardenspatial.domain.model.ViewFollow.place(entryView.first,entryView.second,
                com.ivory.magicgardenspatial.domain.model.ViewFollow.limit(com.ivory.magicgardenspatial.domain.model.ViewFollow.Offset(default.x,default.y-entryView.first.y,-default.z)))
            if(menuGrab.bring(front)) comfortApplied[1]=true
        }
        playerFrame.complete(if(head!=null && tip!=null) com.ivory.magicgardenspatial.domain.surface.PlayerFrame(
            com.ivory.magicgardenspatial.domain.surface.SurfacePoint(head.x,head.y,head.z),
            com.ivory.magicgardenspatial.domain.surface.SurfacePoint(tip.x-head.x,tip.y-head.y,tip.z-head.z))
            else com.ivory.magicgardenspatial.domain.surface.PlayerFrame(com.ivory.magicgardenspatial.domain.surface.SurfacePoint(
                0f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.NominalEyeHeight,0f)))
        val valid=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.measured(local)
        android.util.Log.i("MagicGardenRoom","FULL_UI_HEIGHT world=$world stageLocalY=$local source=${if(valid) "measured" else "nominal"} " +
            "eye=${com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.eyeHeight(local)} " +
            "menuBottom=${com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullMenuBottom(local)} " +
            "toolbarBottom=${com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullToolbarBottom(local)}")
        if(valid) comfortEye=local
    }
    // Headset QA P0-2: in Plant/Erase mode the walls are ray targets, so a toolbar behind a real wall cannot
    // be pointed at. On entering either mode the toolbar is pulled in front of the detected walls and stays
    // there for this Stage session. The toolbar pose is not saved; no plant and no saved panel moves.
    var toolbarReach by remember { mutableStateOf(application.panelLayout.toolbar?.let { com.pico.spatial.core.math.Vector3(it.x,it.y,it.z) }) }
    LaunchedEffect(ivyState.editing,sceneReady,layoutTick) {
        if(!ivyState.editing || !sceneReady) return@LaunchedEffect
        // Round 8: the tool panel now opens in front of the view and follows it (the follow loop keeps it in front of walls).
        if(com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS_FOLLOW) return@LaunchedEffect
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        // v1.1: a toolbar the player moved is the starting point (it is still pulled in front of a wall).
        val base=toolbarMoved[0] ?: toolbarReach ?: com.pico.spatial.core.math.Vector3(-0.8f,defaults.fullToolbarBottom(comfortEye),-1.65f)
        suspend fun place(head:com.ivory.magicgardenspatial.domain.surface.SurfacePoint,source:String) {
            val centre=com.ivory.magicgardenspatial.domain.surface.SurfacePoint(base.x,base.y+0.07f,base.z)
            val reach=com.ivory.magicgardenspatial.domain.ivy.FullUiReach.reachable(head,centre,surfaces.wallGeometry().values,halfWidth=0.32f)
            val moved=reach!=centre
            android.util.Log.i("MagicGardenRoom","IVY_TOOLBAR_REACH source=$source head=$head from=$centre to=$reach moved=$moved walls=${surfaces.wallGeometry().size}")
            if(moved) toolbarReach=com.pico.spatial.core.math.Vector3(reach.x,reach.y-0.07f,reach.z)
        }
        // First with the entry head position (immediate), then with a fresh sample (the player may have moved).
        withTimeoutOrNull(100) { playerFrame.await() }?.let { place(it.head,"entry") }
        com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.sample()?.let(scene::stageLocal)?.let {
            place(com.ivory.magicgardenspatial.domain.surface.SurfacePoint(it.x,it.y,it.z),"sampled")
        }
    }
    val toolbarApplied=remember { arrayOfNulls<com.pico.spatial.core.math.Vector3>(1) }
    // Headset round: a tool bar place kept from earlier in this app run is used only while the player can reach it.
    LaunchedEffect(sceneReady) {
        if(!sceneReady) return@LaunchedEffect
        val kept=panelLayout.toolbar ?: return@LaunchedEffect
        val def=toolbarDefault()
        if(com.ivory.magicgardenspatial.domain.model.PanelReach.lost(kept,scene.headPlace(),com.ivory.magicgardenspatial.domain.model.PotVector(def.x,def.y,def.z))) {
            panelLayout.toolbar=null;toolbarMoved[0]=null;toolbarReach=null
            com.ivory.magicgardenspatial.content.PanelDragDiagnostics.recoveries.incrementAndGet()
            android.util.Log.w("MagicGardenRoom","PANEL_RECOVERED space=Full type=Toolbar reason=out_of_reach place=$kept head=${scene.headPlace()}")
        }
    }
    val hudApplied=remember { booleanArrayOf(false) }
    // Reward popup (Full): about 1 m in front of the player at eye height, from one bounded head sample taken
    // while the seed celebration plays. Fallback: straight ahead of the entry pose at the comfort eye height.
    // Chosen once per popup; the popup never follows the head.
    val waitingReward=deliveryState.notices.firstOrNull()?.id
    LaunchedEffect(waitingReward,sceneReady,visibility.full) {
        popupPosition=null
        if(waitingReward==null || !sceneReady || !visibility.full) return@LaunchedEffect
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        // v1.1: in front of where the player is looking (head position and looking direction), turned to face them.
        val sampled=com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.samplePose()
        val head=sampled?.first?.let(scene::stageLocal)?.takeIf {defaults.measured(it.y) && it.x.isFinite() && it.z.isFinite()}
        val tip=sampled?.let { scene.stageLocal(it.first+it.second) }
        val looking=if(head!=null && tip!=null) com.ivory.magicgardenspatial.domain.model.PotVector(tip.x-head.x,tip.y-head.y,tip.z-head.z) else null
        val popup=com.ivory.magicgardenspatial.content.RewardPopupScene
        popupPosition=com.ivory.magicgardenspatial.domain.model.PopupPlacement.inFront(
            if(head!=null) com.ivory.magicgardenspatial.domain.model.PotVector(head.x,head.y,head.z)
            else com.ivory.magicgardenspatial.domain.model.PotVector(0f,defaults.eyeHeight(comfortEye),0f),looking,popup.FullDistance,popup.FullBelowEye)
        android.util.Log.i("MagicGardenRoom","REWARD_POPUP_POSE source=${if(head!=null) "measured" else "fallback"} head=$head looking=$looking pose=$popupPosition")
    }
    var loaded by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    // Saved items appear after the plants have grown in, at full size, where they were left.
    LaunchedEffect(scene,loaded,arriving.isEmpty(),decorState,decorSeeds,visibility.full,grassReady,decorModelsReady,roomFrameShown) {
        if(!loaded || !decorState.loaded || arriving.isNotEmpty() || !visibility.full || !roomFrameShown) return@LaunchedEffect
        // A Grass Patch whose art is not loaded yet is not added now; this runs again when it is.
        scene.syncDecor(DecorRules.shown(decorSeeds,decorState.snapshot.records)
            .map { record ->
                var shown=inStage(record.transform)
                // 2026-12-06: a Flower Patch saved on an immersive table top before its height was corrected (display only).
                if(immersive && record.type==com.ivory.magicgardenspatial.domain.decor.DecorType.GrassPatch) {
                    val half=com.ivory.magicgardenspatial.content.GrassPatchTuning.HEIGHT/2
                    val p=shown.position
                    val seat=com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.reseated(p.x,p.z,p.y-half)
                    if(seat!=p.y-half) shown=shown.copy(position=p.copy(y=seat+half))
                }
                SpatialObjectSnapshot(record.id,record.type.objectType,shown)
            },emptySet())
    }
    // Round 7: the thumbstick click brings the star button and its menu in front of the player; the open Inventory
    // tray and the open menu lazily follow the view (ViewFollow). Display only: nothing here is saved.
    val summon=remember { com.ivory.magicgardenspatial.content.roomgarden.SummonShortcut() }
    val summonAllowed=menu.fullHost && sceneReady && !ivyState.editing && (decorMode as? DecorMode.Selected)==null
    LaunchedEffect(sceneReady) { if(sceneReady) com.ivory.magicgardenspatial.content.InputProbe.support() }
    DisposableEffect(summonAllowed) {
        if(summonAllowed) summon.start()
        onDispose { summon.stop() }
    }
    val followState by rememberUpdatedState(Triple(menu.fullHost && sceneReady,inventoryOpen && inventoryPose!=null && !ivyState.editing,summonAllowed))
    val toolsFollowed by rememberUpdatedState(menu.fullHost && sceneReady && ivyState.editing && barShown && !doorPrompt)
    LaunchedEffect(scene) {
        val trayFollow=com.ivory.magicgardenspatial.domain.model.ViewFollow.Follower()
        val menuFollow=com.ivory.magicgardenspatial.domain.model.ViewFollow.Follower()
        // Round 8: the Ivy tool panel appears straight in front of the view when painting starts, then follows it.
        val toolsFollow=com.ivory.magicgardenspatial.domain.model.ViewFollow.Follower()
        var toolsWere=false
        fun putTools(tools:com.pico.spatial.core.ecs.Entity,wanted:com.ivory.magicgardenspatial.domain.model.PotVector,head:com.ivory.magicgardenspatial.domain.model.PotVector) {
            // Never behind a wall the player paints on (as before: pulled in front of it along the line from the head).
            val centre=com.ivory.magicgardenspatial.domain.surface.SurfacePoint(wanted.x,wanted.y+0.07f,wanted.z)
            val reach=runCatching { com.ivory.magicgardenspatial.domain.ivy.FullUiReach.reachable(com.ivory.magicgardenspatial.domain.surface.SurfacePoint(head.x,head.y,head.z),centre,surfaces.wallGeometry().values,halfWidth=0.32f) }.getOrDefault(centre)
            val next=com.pico.spatial.core.math.Vector3(reach.x,reach.y-0.07f,reach.z)
            if(!next.x.isFinite() || !next.y.isFinite() || !next.z.isFinite()) return
            val facing=toolsFacing.update(next,true,FullHead.inFrameOf(tools.getParent(),headFallback[0]))
            tools.transform().setPosition(next).setQuaternion(facing.quat())
            toolbarBar.place(null,next+facing.rotation.turn(com.pico.spatial.core.math.Vector3(0f,-com.ivory.magicgardenspatial.content.PanelGrabBar.DROP,com.ivory.magicgardenspatial.content.PanelGrabBar.FRONT)),true,facing.quat())
            toolbarMoved[0]=next
        }
        var last=0L
        while(true) {
            val now=withFrameNanos { it }/1_000_000L
            val dt=(now-last).coerceIn(0L,100L);last=now
            val (shown,trayOpen,mayCall)=followState
            val view=if(shown) FullHead.viewIn(scene.sessionRoot()) else null
            if(view==null || !trayOpen || !inventoryPanel.shown || inventoryDrag.dragging) trayFollow.reset()
            else inventoryPanel.currentPlace()?.let { at -> trayFollow.step(at,view.first,view.second,now,dt)?.let(inventoryPanel::moveTo) }
            if(view==null || !menuOpen || menuGrab.dragging) menuFollow.reset()
            else menuGrab.place?.let { at -> menuFollow.step(at,view.first,view.second,now,dt)?.let(menuGrab::follow) }
            val tools=toolbarEntity[0]
            if(!com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS_FOLLOW || view==null || !toolsFollowed || tools==null) { toolsFollow.reset();toolsWere=false }
            else if(toolbarDrag.dragging) toolsFollow.reset()
            else if(!toolsWere) {
                toolsWere=true;toolsFollow.reset()
                val front=com.ivory.magicgardenspatial.domain.model.ViewFollow.place(view.first,view.second,com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS)
                putTools(tools,front,view.first)
                android.util.Log.i("MagicGardenRoom","IVY_TOOLBAR_IN_VIEW position=${tools.transform().position} head=${view.first} looking=${view.second}")
            } else tools.transform().position.let { at -> toolsFollow.step(com.ivory.magicgardenspatial.domain.model.PotVector(at.x,at.y,at.z),view.first,view.second,now,dt)?.let { putTools(tools,it,view.first) } }
            com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.following=trayFollow.moving || menuFollow.moving || toolsFollow.moving
            // (The view is read again at the click itself: where the player looks at that moment.)
            val called=if(mayCall && summon.pressed()) FullHead.viewIn(scene.sessionRoot()) else null
            if(called!=null) {
                @Suppress("NAME_SHADOWING") val view=called
                val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
                val default=com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.fullDefault(defaults.fullMenuBottom(view.first.y.takeIf(defaults::measured) ?: comfortEye))
                // Round 8: inside the visible range (the usual menu place is a little further than a following panel may be).
                val front=com.ivory.magicgardenspatial.domain.model.ViewFollow.place(view.first,view.second,
                    com.ivory.magicgardenspatial.domain.model.ViewFollow.limit(com.ivory.magicgardenspatial.domain.model.ViewFollow.Offset(default.x,default.y-view.first.y,-default.z)))
                val brought=menuGrab.bring(front)
                if(brought) { menuFollow.reset();menuGrab.open("thumbstick") }
                com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.summons++
                android.util.Log.i("MagicGardenInput","MENU_SUMMONED brought=$brought position=$front head=${view.first} looking=${view.second}")
            }
        }
    }
    // The Inventory opens in front of where the player is looking, like the reward popup. Chosen once per opening.
    LaunchedEffect(inventoryOpen,sceneReady,visibility.full,inventoryReset) {
        if(!inventoryOpen || !sceneReady || !visibility.full) return@LaunchedEffect
        inventoryPose=null;inventoryKey++
        // Where the player dragged it earlier in this app run; else in front of where they look now.
        // A kept place has no direction: the tray turns to the head from there (never the turn it had when it was dragged).
        panelLayout.inventory?.let { kept ->
            // Headset round: a kept place the player can no longer reach (they walked away) is forgotten.
            if(com.ivory.magicgardenspatial.domain.model.PanelReach.lost(kept,scene.headPlace(),null)) {
                panelLayout.inventory=null;com.ivory.magicgardenspatial.content.PanelDragDiagnostics.recoveries.incrementAndGet()
                android.util.Log.w("MagicGardenDecor","PANEL_RECOVERED space=Full type=Inventory reason=out_of_reach place=$kept head=${scene.headPlace()}")
            } else { inventoryPose=kept;android.util.Log.i("MagicGardenDecor","INVENTORY_POSE source=kept place=$kept");return@LaunchedEffect }
        }
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        val sampled=com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.samplePose(800)
        val head=sampled?.first?.let(scene::stageLocal)?.takeIf {defaults.measured(it.y) && it.x.isFinite() && it.z.isFinite()}
        val tip=sampled?.let { scene.stageLocal(it.first+it.second) }
        val looking=if(head!=null && tip!=null) com.ivory.magicgardenspatial.domain.model.PotVector(tip.x-head.x,tip.y-head.y,tip.z-head.z) else null
        inventoryPose=com.ivory.magicgardenspatial.domain.model.PopupPlacement.inFront(
            if(head!=null) com.ivory.magicgardenspatial.domain.model.PotVector(head.x,head.y,head.z)
            else com.ivory.magicgardenspatial.domain.model.PotVector(0f,defaults.eyeHeight(comfortEye),0f),looking,InventoryPanelScene.DISTANCE,InventoryPanelScene.BELOW_EYE)
            .let { com.ivory.magicgardenspatial.domain.model.PotVector(it.x,it.y,it.z) }
            .let { at ->
                // 2026-12-06: the tray opens inside the (halved) visible range, so it does not glide there after opening.
                val follow=com.ivory.magicgardenspatial.domain.model.ViewFollow
                val from=if(head!=null) com.ivory.magicgardenspatial.domain.model.PotVector(head.x,head.y,head.z) else com.ivory.magicgardenspatial.domain.model.PotVector(0f,defaults.eyeHeight(comfortEye),0f)
                follow.place(from,looking,follow.limit(follow.offset(from,looking,at)))
            }
        android.util.Log.i("MagicGardenDecor","INVENTORY_POSE source=${if(head!=null) "measured" else "fallback"} place=$inventoryPose")
    }
    // v1.1 guide attention cues: display only. A new step pulses the Magic Tree panel; the control a step
    // asks for gets the same gold border, and a plant to open gets a few floating stars.
    val guideTarget=guide.target(panels.magicExpanded)
    val guidePulse=com.ivory.magicgardenspatial.ui.onboarding.components.rememberGuidePulse("Full",services.epoch,guide.openKey,guide.card!=null && !panels.magicExpanded)
    val sparkleScene=remember(scene) {com.ivory.magicgardenspatial.content.GuideSparkleScene("Full",
        com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning.SPARKLE_FULL_SCALE)}
    val sparklePlant by rememberUpdatedState(guideTarget?.plant)
    // Hidden with the plant panels while an Ivy tool is active.
    val sparkleShown by rememberUpdatedState(menu.fullHost && loaded && !ivyState.editing && arriving.isEmpty())
    SideEffect {com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics.targets.let {if(guideTarget!=null) it["Full"]=guideTarget else it.remove("Full")}}
    LaunchedEffect(scene,sparkleScene) {while(true) {sparkleScene.sync(sparklePlant?.let(scene::plant),sparkleShown);delay(200)}}
    // v1.1 "Reset layout": default places for the garden's panels (plant panels, Ivy toolbar, popup, menu).
    // Panel positions only: no plant moves, and no task, timer, reward or Ivy data is read or written.
    val resetLayout:()->Unit={
        releasePanels();menuGrab.release()
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        panelLayout.reset(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full)
        scene.resetPanels() // Whatever the scene holds (a drag in progress, a place that was never saved) is dropped too.
        toolbarMoved[0]=null;toolbarReach=null;toolbarApplied[0]=null
        toolbarEntity[0]?.transform()?.setPosition(com.pico.spatial.core.math.Vector3(-0.8f,defaults.fullToolbarBottom(comfortEye),-1.65f))
        rewardPopup.resetDrag();inventoryPanel.resetDrag()
        inventoryReset++ // Its kept place is forgotten: an open tray is put in front of the player again.
        menuGrab.reset(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.fullDefault(defaults.fullMenuBottom(comfortEye)))
        layoutTick++
        com.ivory.magicgardenspatial.content.PanelDragDiagnostics.resetCount.incrementAndGet()
        android.util.Log.i("MagicGardenRoom","PANEL_LAYOUT_RESET space=Full")
    }
    SideEffect { com.ivory.magicgardenspatial.content.PanelDragDiagnostics.resets["Full"]=resetLayout }
    val density=LocalDensity.current
    val converter=LocalPhysicalLengthConverter.current
    val scale=com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_WIDTH_M / converter.dpToLength(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.WIDTH_DP.dp,LengthUnit.Meters)
    val buttonScale=com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.FULL_M / converter.dpToLength(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.CANVAS_DP.dp,LengthUnit.Meters)
    val view=LocalView.current
    DisposableEffect(view,ivy) {
        val remove=IvyAndroidInputObserver.install(view.context,ivy)
        onDispose { remove() }
    }
    val loadingJob=remember { java.util.concurrent.atomic.AtomicReference<Job?>() }
    // Performance B2: plant loading (success or failure) has settled for this Stage session.
    val plantsSettled=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // Performance B2: the Full menu (Back to Workspace) has become actionable once in this session.
    val entrySettled=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    remember(ivy,planeSession) {
        ivy.admitRestore={plantsSettled.get()}
        // Leaf clone/native init (~1 s Main slots each on the emulator) waits for plants, and also for
        // the entry menu unless a restored stroke is bound (then foliage is on the restore critical path).
        ivy.leafGate={plantsSettled.get() && (entrySettled.get() || ivy.restoreBound())}
        // Hidden plane meshes wait for plants, the entry menu and restored Ivy; required targets
        // (debug/placement/Plant/Erase) still build on demand.
        planeSession.deferOptionalNative={!plantsSettled.get() || !entrySettled.get() || ivy.restorePending()}
        Unit
    }
    // v1.1: the wait before the plants. The entry portal is open in front of the player from the moment the scene
    // is shown until the first plant starts to grow (it replaced the star swirl), and a hint in the menu when the
    // wait lasts. Display only.
    // v1.1: the garden music plays only while the garden is shown. Feedback only.
    DisposableEffect(visibility.full) {
        com.ivory.magicgardenspatial.domain.audio.GardenAudio.music.setInGarden(visibility.full)
        onDispose { com.ivory.magicgardenspatial.domain.audio.GardenAudio.music.setInGarden(false) }
    }
    val portal=remember(scene) { com.ivory.magicgardenspatial.content.GardenPortalScene("Full") }
    val portalTextures=remember(scene) { arrayOfNulls<com.ivory.magicgardenspatial.content.assets.PortalAssets.Textures>(1) }
    LaunchedEffect(scene) {
        try {
            portalTextures[0]=com.ivory.magicgardenspatial.content.assets.PortalAssets.acquire(context)
            // v1.1 Magic Door light: it uses the portal's textures and, behind the window, the preloaded sky.
            com.ivory.magicgardenspatial.content.MagicDoorLight.sky={ com.ivory.magicgardenspatial.content.roomgarden.ImmersiveSky.readyBase() }
            com.ivory.magicgardenspatial.content.MagicDoorLight.textures(portalTextures[0])
        }
        catch(e:kotlinx.coroutines.CancellationException) { throw e }
        catch(e:Exception) { android.util.Log.w("MagicGardenPortal","PORTAL_TEXTURES_FAILED",e) }
    }
    var leaving by remember { mutableStateOf(false) }
    // v1.1 switch inside the Full Space: where this leave goes. null = the Workspace; else the other garden.
    val leaveTo=remember { arrayOfNulls<Boolean>(1) }
    var waitHint by remember { mutableStateOf(false) }
    val leavePlace=remember { arrayOfNulls<com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan.Place>(1) }
    LaunchedEffect(leaving) {
        if(!leaving) return@LaunchedEffect
        try {
            portal.leave(portalTextures[0],leavePlace[0] ?: com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan.place(scene.headPlace(),null),scene::attachEffect) {
                com.ivory.magicgardenspatial.ui.roomgarden.GardenSpaceCues.leaving() }
            leaveGarden(leaveTo[0])
            // The button works again if the garden did not close.
            withTimeoutOrNull(3_000) { while(menu.fullHost) delay(100) }
        } finally { leaving=false }
    }
    LaunchedEffect(scene,portal) {
        var since=0L
        // One entry portal each time the garden is shown.
        var shownAt=0L;var entered=false
        while(true) {
            val now=android.os.SystemClock.uptimeMillis()
            val shown=sceneReady && menu.fullHost
            if(!shown) { shownAt=0L;entered=false }
            else {
                if(shownAt==0L) shownAt=now
                val textures=portalTextures[0]
                if(!entered && !leaving && (textures!=null || now-shownAt>=com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalTuning.TEXTURE_WAIT_MS)) {
                    entered=true
                    // In front of the player, straight ahead of where they stand when the garden appears.
                    val made=textures!=null && !ivyState.editing && !arrival.begun && loadError==null &&
                        portal.enter(textures,com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan.place(scene.headPlace(),null),scene::attachEffect)
                    // The plants grow in when the portal has opened: a bounded hold, never longer than ENTER_GATE_MS.
                    if(made) arrival.holdUntil=now+com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalTuning.ENTER_GATE_MS
                    else com.ivory.magicgardenspatial.content.GardenPortalDiagnostics.skipped.incrementAndGet()
                    com.ivory.magicgardenspatial.ui.roomgarden.GardenSpaceCues.entered()
                }
            }
            portal.sync(shown && !leaving && !ivyState.editing,arrival.begun || plantsSettled.get() || loadError!=null)
            val waiting=GardenArrivalPlan.waiting(sceneReady,menu.fullHost,ivyState.editing,loadError!=null,arrival.begun,
                plantsSettled.get(),if(since==0L) 0L else now-since)
            if(waiting && since==0L) since=now
            // v1.1: "Growing your garden…" also stays while the Immersive Garden's yard is still being built.
            val building=shown && garden!=null && !garden.settled && loadError==null
            val hint=GardenArrivalPlan.hint(waiting,if(since==0L) 0L else now-since) ||
                (building && now-shownAt>=GardenArrivalTuning.WAIT_HINT_AFTER_MS)
            if(hint!=waitHint) {
                waitHint=hint
                if(hint) com.ivory.magicgardenspatial.content.GardenArrivalDiagnostics.hints.incrementAndGet()
                android.util.Log.i("MagicGardenArrival","GARDEN_WAIT_HINT shown=$hint waitedMs=${now-since}")
            }
            delay(50)
        }
    }
    /**
     * Leaves this garden through the leave portal: to the Workspace ([switchTo] null) or to the other garden. The
     * portal appears where the player is looking: at [toward] (the button or the door they pressed).
     */
    fun beginLeave(switchTo:Boolean?,toward:com.ivory.magicgardenspatial.domain.model.PotVector?) {
        if(menuGrab.dragging || leaving || !menu.interactive) return
        leaveTo[0]=switchTo
        leavePlace[0]=com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalPlan.place(scene.headPlace(),toward)
        menuGrab.release();menuGrab.close(if(switchTo==null) "exit" else "switch");treeGrab.release();releasePanels()
        ivy.exit()
        cancelDecor("exit");inventoryOpen=false
        loadingJob.getAndSet(null)?.cancel()
        gate.cancel();drag.release("ROOM_EXIT")
        android.util.Log.i("MagicGardenRoom","GARDEN_LEAVE_BEGIN from=${if(immersive) "immersive" else "room"} switchTo=$switchTo")
        // v1.1 portal: it closes in front of the player (about 1 s), then the space switches.
        leaving=true
    }
    /** A tap on the Immersive Garden's house door: shows its "Back to room" button, or hides it again. */
    fun doorTap() {
        if(ivy.editing || garden==null) return
        val show=!doorPrompt
        cancelDecor("door")
        doorPrompt=show
        android.util.Log.i("MagicGardenDecor","DOOR_PROMPT shown=$show")
    }
    val doorPour=remember(scene) { arrayOf<kotlinx.coroutines.Job?>(null) }
    fun throughDoor(key:String,go:() -> Unit) {
        if(doorPour[0]?.isActive==true) return
        val light=com.ivory.magicgardenspatial.content.MagicDoorLight
        if(!light.has(key)) { go();return }
        light.pour(key)
        doorPour[0]=decorScope.launch { kotlinx.coroutines.delay(com.ivory.magicgardenspatial.content.MagicDoorLightPlan.POUR_MS);go() }
    }
    // v1.1 Magic Door: the button that goes through a door. In the room garden it belongs to the selected Magic
    // Door ("Enter"); in the Immersive Garden to the house door ("Back to room").
    val selectedDoor=(decorMode as? DecorMode.Selected)?.takeIf { it.type==DecorType.MagicDoor && !immersive }
    val doorAction=when {
        // Light pours out of the door for a moment (MagicDoorLight), then the portal.
        selectedDoor!=null -> com.ivory.magicgardenspatial.ui.roomgarden.components.DoorAction(InventoryCopy.DOOR_ENTER,InventoryCopy.DOOR_ENTER_DESCRIPTION) {
            val toward=scene.get(selectedDoor.id)?.root?.transform()?.position?.let { com.ivory.magicgardenspatial.domain.model.PotVector(it.x,it.y,it.z) }
            throughDoor(selectedDoor.id) { beginLeave(true,toward) } }
        doorPrompt && immersive -> com.ivory.magicgardenspatial.ui.roomgarden.components.DoorAction(InventoryCopy.DOOR_BACK,InventoryCopy.DOOR_BACK_DESCRIPTION) {
            throughDoor(com.ivory.magicgardenspatial.content.roomgarden.HOUSE_DOOR_LIGHT) {
                beginLeave(false,com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.let { com.ivory.magicgardenspatial.domain.model.PotVector(it.DOOR_X,1.2f,it.HOUSE_Z) }) } }
        else -> null
    }
    SideEffect { com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.let { d ->
        d.tapDoor={ doorTap() };d.doorPrompt=doorPrompt;d.pressDoor=doorAction?.onPress;d.switchGarden={ beginLeave(!immersive,menuGrab.place) }
    } }
    LaunchedEffect(ivyState.editing,garden) { garden?.doorTarget(!ivyState.editing) }
    // Fallback: never hold optional Ivy/plane work on an attachment that does not compose.
    LaunchedEffect(sceneReady) { if(sceneReady) { delay(12_000); entrySettled.set(true) } }
    LaunchedEffect(layoutStore) { layoutStore.initialize() }
    LaunchedEffect(services.tasks) {services.tasks.initialize()}
    LaunchedEffect(sceneReady,layoutState.layout?.clock?.id,visibility.full) {
        if(!sceneReady || layoutState.layout==null || !visibility.full) return@LaunchedEffect
        // A prior Stage may have queued its final release during lifecycle disposal.
        layoutStore.flush()
        // Round 7: the room's reference first (2.5 s at most), so that every saved pose is shown where it is in the room.
        if(roomFrame!=null && !roomFrameReady.isCompleted) { roomFrame.open();roomFrameReady.complete(Unit) }
        roomFrameShown=true
        // MVP B2: plants without a surface receipt get their pose before the models load. With spatial data
        // allowed, wait briefly for the first support planes; otherwise the comfort pose is used (B1).
        if(settler.pending()) {
            val frame=withTimeoutOrNull(2_500) { playerFrame.await() }
            if(frame!=null) {
                val supports=if(spatialAccess) withTimeoutOrNull(3_500) { stableSupports(supportsNow) } else null
                settler.run(frame,supports.orEmpty(),null)
            }
        }
        val layout=layoutStore.state.value.layout?.let { it.copy(clock=it.clock.copy(transform=inStage(it.clock.transform)),tree=it.tree.copy(transform=inStage(it.tree.transform))) } ?: return@LaunchedEffect
        val job=currentCoroutineContext().job
        loadingJob.set(job)
        try {
            com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_WAIT_SHARED_IMPORTS_BEGIN")
            com.ivory.magicgardenspatial.platform.SharedStartupLoads.lifetime.cancelAndJoin()
            com.ivory.magicgardenspatial.platform.SharedStartupLoads.lifetime.run {
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_WAIT_SHARED_IMPORTS_END")
                coroutineScope {
                // Performance B1: templates already imported in Shared are reused (no import);
                // missing ones import in parallel. Serial admission below is unchanged.
                val templates=AssetModelLoader(context)
                for(asset in listOf(com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog.PomodoroPlant,
                    com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog.TodoTree,
                    com.ivory.magicgardenspatial.domain.model.MagicTreeModel.asset)) launch { templates.prefetchQuietly(asset) }
                withFrameNanos { }
                // Performance A: log-only Full load phase markers.
                // v1.1: the Magic Tree is admitted first, so it is the first plant to grow in (where the waiting
                // swirl is). Admission stays serial; the other two plants follow as before.
                magicStore.initialize()
                if(magicStore.state.value.writable) try {
                    val savedPose=magicStore.state.value.transform?.let(::inStage)
                    // Immersive Garden: the default spot, turn and size unless the player has moved or turned the tree at
                    // today's size (a pose saved by an earlier build is replaced by the default).
                    val pose=if(immersive) com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.magicTree(savedPose,com.ivory.magicgardenspatial.domain.model.MagicTreeModel.fullInitial) else savedPose ?: com.ivory.magicgardenspatial.domain.model.MagicTreeModel.fullInitial
                    val magicBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
                    scene.loadMagicTree(AssetModelLoader(context),pose)
                    com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_MAGIC_TREE_LOADED","durationMs=${com.ivory.magicgardenspatial.platform.StartupTrace.now()-magicBegin}")
                    if(savedPose!=pose) magicStore.save(inRoom(pose))
                    magicLoaded=true
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {android.util.Log.e("MagicGardenRoom","MAGIC_TREE_LOAD_FAILED",e);loadError=Str.MAGIC_TREE_LOAD_FAILED.text()}
                val plantsBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_LOAD_BEGIN")
                scene.loadPlants(AssetModelLoader(context),layout)
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_LOADED","durationMs=${com.ivory.magicgardenspatial.platform.StartupTrace.now()-plantsBegin}")
                loaded=true
                plantsSettled.set(true)
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_SETTLED")
                }
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            android.util.Log.e("MagicGardenRoom","ROOM_MODEL_LOAD_FAILED",e)
            plantsSettled.set(true)
            loadError=Str.PLANTS_LOAD_FAILED.text()
        } finally { loadingJob.compareAndSet(job,null) }
    }
    LaunchedEffect(loaded,panels,pomodoroUnlocked) {
        if(loaded) { repeat(3) { withFrameNanos { } }; delay(300); scene.diagnoseRays() }
    }
    // Performance B2: data-only plane tracking starts with the Full scene. Optional native plane
    // meshes are deferred (deferOptionalNative) so they do not compete with plants or restored Ivy.
    LaunchedEffect(sceneReady) { if(sceneReady) startSurfaces() }
    // MVP B1: ask once per app start on Full entry; Plant Ivy asks again. Tracking restarts when access arrives.
    LaunchedEffect(sceneReady,visibility.full) {
        if(!sceneReady || !visibility.full || immersive) return@LaunchedEffect
        val access=com.ivory.magicgardenspatial.platform.SpatialDataAccess
        if(!access.granted(context) && access.asked.compareAndSet(false,true)) access.request(context)
        while(true) {
            val now=access.granted(context)
            if(now!=spatialAccess) {
                android.util.Log.i("MagicGardenRoom","SPATIAL_ACCESS granted=$now")
                spatialAccess=now
                if(now) { planeSession.stop(); startSurfaces() }
            }
            if(now) break
            delay(500)
        }
    }
    // MVP B2: support planes can arrive after the plants (permission dialog, slow tracking). Place once then.
    LaunchedEffect(loaded,magicLoaded,spatialAccess,visibility.full,settler) {
        if(!loaded || !visibility.full) return@LaunchedEffect
        val frame=playerFrame.await()
        repeat(40) {
            if(!settler.pending()) return@LaunchedEffect
            val supports=withTimeoutOrNull(4_000) { stableSupports(supportsNow) }
            // A growing plant has small bounds; placement waits for its full footprint.
            if(supports!=null && !ivyState.editing && arrival.arriving.isEmpty()) settler.run(frame,supports,drag.activeId)
            delay(1_000)
        }
    }
    // Rune VFX Phase C: visual-only ring progress on the admitted Full Magic Tree. It waits for the
    // B2 Main-busy gate (plants settled, entry menu actionable, restored Ivy; bounded) and one frame.
    LaunchedEffect(scene,magicLoaded,services.epoch,services.rewards) {
        if(!magicLoaded) return@LaunchedEffect
        val tree=scene.magicTree() ?: return@LaunchedEffect
        val gateBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
        while(!plantsSettled.get() || !entrySettled.get() || SpatialObjectType.MAGIC_TREE in arrival.arriving ||
            (ivy.restorePending() && com.ivory.magicgardenspatial.platform.StartupTrace.now()-gateBegin<15_000)) delay(100)
        withFrameNanos { }
        val previewAllowed=application.developerProfiles.debugBuild && (services.isTest || modeOwner.qaHooksAllowed)
        com.ivory.magicgardenspatial.content.runMagicTreeRuneVfx(context,"Full",tree,services.rewards,
            snapshotFlow {visibility.full && magicLoaded},previewAllowed,services.epoch,
            admit={scene.ownsMagicTree(tree)},onAttached=scene::runeVfxAttached)
    }
    // v1.1 Magic Meadow (restored 2026-12-04, as first built in ba10660 / 995e6a5): grass on the floor around the
    // Magic Tree, one step larger per claim (first gift included), with its grow animation. In both gardens. Display
    // only: it reads the gift receipt and the claimed-stage count and writes nothing. It loads after the plants have
    // arrived, so it is not part of the garden entry wait, and is compared a few times per second (not per frame).
    val meadow=remember(scene) { com.ivory.magicgardenspatial.content.MagicMeadowScene(if(immersive) "Immersive" else "Full") }
    val meadowPreview by MagicMeadowPreview.steps.collectAsState()
    DisposableEffect(services.epoch) { onDispose { MagicMeadowPreview.clear() } }
    LaunchedEffect(scene,meadow,drag,magicLoaded) {
        if(!magicLoaded) return@LaunchedEffect
        while(!plantsSettled.get() || !entrySettled.get() || arrival.arriving.isNotEmpty()) delay(100)
        withFrameNanos { }
        meadow.load(context,AssetModelLoader(context),scene::attachEffect)
        // A tree that is still to be set on a surface once (MVP B2) moves shortly after it arrives: the meadow
        // waits for that, bounded, so it grows once at the tree's final place.
        val placedBy=android.os.SystemClock.uptimeMillis()+15_000
        while(spatialAccess && android.os.SystemClock.uptimeMillis()<placedBy && currentSettler.pending()) delay(500)
        var lastBase:com.ivory.magicgardenspatial.domain.surface.SurfacePoint?=null
        var lastReason:String?=null
        while(meadow.ready) {
            val tree=scene.magicTree()
            val base=tree?.let { t ->
                val parent=t.root.getParent()
                (t.anchors["Tree_Base_Center"] ?: t.root)
                    .convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,parent)
                    .let { com.ivory.magicgardenspatial.domain.surface.SurfacePoint(it.x,it.y,it.z) }
            }
            // One step for the delivered first gift (the To-Do Tree) and one per claimed reward stage.
            val own=MagicMeadowPlan.steps(giftDelivered=!giftPending,claimedStages=progressionState.claimedStageIds.size)
            val steps=meadowPreview ?: own
            // The tree must rest: the same base on two looks in a row (it is still set on a surface after arriving).
            val steady=base!=null && lastBase?.let { !MagicMeadowPlan.moved(it,base) }==true
            if(base!=null && lastBase!=null && !steady) android.util.Log.i("MagicGardenMeadow","MEADOW_TREE_MOVING from=$lastBase to=$base")
            lastBase=base
            val treeReady=steady && tree!=null && tree.root.enabled && SpatialObjectType.MAGIC_TREE !in arrival.arriving
            val held=tree!=null && drag.activeId==tree.id
            val supports=if(spatialAccess) supportsNow() else emptyList()
            // "Room meadow: Off" (settings) hides it in the room garden only; its growth goes on unseen.
            val meadowOn=com.ivory.magicgardenspatial.platform.RoomMeadow.shownIn(immersive)
            com.ivory.magicgardenspatial.content.MagicMeadowDiagnostics.settingOn=meadowOn
            meadow.sync(MagicMeadowPlan.target(shown=menu.fullHost && spatialAccess && meadowOn,treeReady=treeReady,dragging=held,base=base,
                supports=supports,eyeY=comfortEye,steps=steps))
            // Log only: why the meadow is or is not there, once per change.
            val reason=MagicMeadowPlan.reason(menu.fullHost,spatialAccess,treeReady,held,base,supports,comfortEye)
            if(reason!=lastReason) {
                lastReason=reason
                android.util.Log.i("MagicGardenMeadow","MEADOW_STATE reason=$reason steps=$steps base=$base eye=$comfortEye " +
                    "supports=${supports.map { it.label+"@"+"%.2f".format(it.vertices.map { v -> v.y }.average()) }}")
            }
            delay(MagicMeadowTuning.SYNC_MS)
        }
    }
    // v1.1 final decoration models. An item of a type that has one is added only after they are loaded (decorModelsReady).
    LaunchedEffect(scene) {
        if(com.ivory.magicgardenspatial.content.DecorModels.entries().isEmpty()) return@LaunchedEffect
        scene.decorModels=com.ivory.magicgardenspatial.content.DecorModels.load(AssetModelLoader(context))
        decorModelsReady=true
    }
    // v1.1 wall items: an item whose world anchor is resolved hangs where the anchor says (display only; the saved
    // Stage pose is not rewritten). Never while it is in the hand.
    LaunchedEffect(scene,sceneReady,services.epoch) {
        if(!sceneReady || wallAnchors==null) return@LaunchedEffect
        wallAnchors.start()
        var seen=-1L
        while(true) {
            delay(500)
            // Round 7: with the room's reference found, every item is already where it belongs in the room.
            if(roomFrame?.loaded==true) continue
            val revision=wallAnchors.revision
            if(revision==seen && scene.decorIds().size==seenItems[0]) continue
            seen=revision;seenItems[0]=scene.decorIds().size
            for(id in scene.decorIds()) {
                val item=scene.get(id)?.takeIf { it.type.wallMounted && drag.activeId!=id } ?: continue
                val pose=wallAnchors.pose(id) ?: continue
                val p=item.root.transform().position
                if(kotlin.math.abs(p.x-pose.position.x)+kotlin.math.abs(p.y-pose.position.y)+kotlin.math.abs(p.z-pose.position.z)<0.005f) continue
                if(runCatching { com.ivory.magicgardenspatial.domain.model.LayoutValidation.validate(listOf(com.ivory.magicgardenspatial.domain.model.FlowerpotData(id,pose))) }.isFailure) continue
                scene.place(SpatialObjectSnapshot(id,item.type,pose))
                // Round 7: what is shown is what is saved, so that the room's reference keeps it there next time.
                if(roomFrame!=null) currentDecor.move(id,roomFrame.frame.toRoom(pose))
                com.ivory.magicgardenspatial.content.roomgarden.WallAnchorDiagnostics.applied.incrementAndGet()
                android.util.Log.i("MagicGardenDecor","WALL_ANCHOR_APPLIED decor=$id position=${pose.position}")
            }
        }
    }
    // v1.1 Grass Patch (in place of the automatic meadow ring, which is no longer shown): the ground texture and the
    // tufts template are loaded once per scene, after the plants have arrived, so they are not part of the garden
    // entry wait. The scene owns them from then on and releases them when it closes.
    LaunchedEffect(scene,magicLoaded) {
        if(!magicLoaded) return@LaunchedEffect
        // Once per scene: a scene that has its art keeps it, whatever makes this run again.
        if(scene.grassReady) { grassReady=true;return@LaunchedEffect }
        while(!plantsSettled.get() || !entrySettled.get() || arrival.arriving.isNotEmpty()) delay(100)
        withFrameNanos { }
        val kit=com.ivory.magicgardenspatial.content.GrassPatchKit.load(context,AssetModelLoader(context)) ?: return@LaunchedEffect
        // A kit this scene does not take (it has one, or it has closed) is released by the scene.
        scene.setGrassKit(kit)
        grassReady=scene.grassReady
        android.util.Log.i("MagicGardenGrass","GRASS_READY ready=$grassReady granted=$grassGranted")
    }
    DisposableEffect(scene,navigation) {
        onDispose {
            meadow.close() // Its anchor is a child of the scene root: release it before the scene closes.
            sparkleScene.close() // The guide stars are children of a plant: release them before the scene closes.
            arrival.close() // Same for the arrival stars; every plant is left at full size.
            portal.close()
            releasePanels()
            com.ivory.magicgardenspatial.content.PanelDragDiagnostics.resets.remove("Full")
            scene.unregisterPanel(toolbarBar.entity());toolbarBar.close()
            scene.unregisterPanel(rewardPopup.bar.entity());scene.unregisterPanel(inventoryPanel.bar.entity())
            turnRelease();editShortcut.stop()
            allBars.forEach { scene.unregisterPanel(it.entity());it.close() }
            com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.clear(inventoryPanel)
            developerHost?.destroy();rewardPopup.destroy();inventoryPanel.destroy();menuGrab.destroy();treeGrab.close()
            gate.cancel(); drag.release("ROOM_SCENE_DISPOSED")
            // Before the scene and the portal textures go: every door light ends its tweens.
            com.ivory.magicgardenspatial.content.MagicDoorLight.textures(null)
            scene.close()
            // After the scene, and with it every portal quad, is gone: this scene's reference to the portal textures.
            portalTextures[0]?.let(com.ivory.magicgardenspatial.content.assets.PortalAssets::release);portalTextures[0]=null
        }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            ivy.diagnosticLifecycle("activity_$event")
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                ivy.exit()
                cancelDecor("lifecycle_$event")
                gate.cancel(); drag.release("ROOM_LIFECYCLE_CANCEL event=$event")
                menuGrab.release();treeGrab.release();releasePanels();turnRelease();press.cancel()
                planeSession.stop()
            }
            if(event==Lifecycle.Event.ON_RESUME && sceneReady) startSurfaces()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    SpatialView(modifier=Modifier.fillMaxSize()
        .pointerInput(scene) {
            try { awaitPointerEventScope {
                while(true) {
                    val event=awaitPointerEvent(PointerEventPass.Initial)
                    if(ivy.editing && event.changes.any { it.pressed!=it.previousPressed }) {
                        ivy.diagnosticCompose(event.type.toString(),event.changes.joinToString { "${it.id.value}:${it.previousPressed}->${it.pressed}:${it.type}" })
                    }
                    if(event.changes.any { it.pressed && !it.previousPressed }) {
                        if(!ivy.editing && event.changes.count { it.pressed }==1) gate.begin() else gate.cancel()
                    }
                }
            } } finally { ivy.diagnosticLifecycle("pressObserverScopeFinished") }
        }
        .pointerInput(scene) {
            try {
                detectSpatialPointerEvent(context,targetedToEntity=TargetEntity.any()) { events ->
                    // Round 7: a press with a hand (eyes and pinch, pinch at the object, finger touch) counts like the controller's.
                    for(e in events) if(e.isDownEvent()) com.ivory.magicgardenspatial.content.InputProbe.seen(e.kind,"Full",e.targetedEntity?.getName())
                    if(!ivy.editing && events.any {com.ivory.magicgardenspatial.content.InputProbe.press(it.kind) && it.isDownEvent()}) gate.begin()
                    if(!ivy.editing) false else {
                        for(info in events) if(info.kind==InteractionKind.RayBasedPinch) {
                            if(ivy.erasing) ivy.eraseEvent(info.pointerId.value,surfaces.wallId(info.targetedEntity),
                                scene.tapPoint(info.position3D)?.let(ivy::scenePointToStage),info.pressed,info.isDownEvent(),info.uptimeMillis,info.isUpEvent())
                            else ivy.nativeEvent(info.pointerId.value,surfaces.wallId(info.targetedEntity),
                                scene.tapPoint(info.position3D)?.let(ivy::scenePointToStage),info.pressed,info.isDownEvent(),info.uptimeMillis,info.isUpEvent(),
                                targetMissing=info.targetedEntity==null)
                        }
                        // Observe the native stream. Do not alter SDK pointer consumption/capture state.
                        false
                    }
                }
            } finally {
                ivy.diagnosticLifecycle("spatialPointerScopeFinished")
                if(ivy.editing) ivy.exit()
            }
        }
        .pointerInput(scene) {
            detectSpatialTapGesture(context,targetedToEntity=TargetEntity.any {
                !ivy.editing && (menuGrab.isHit(it) || scene.resolve(it)!=null || allBars.any { b -> b.isHit(it) } || garden?.isDoor(it)==true ||
                    ((placement.state.value.plant!=null || decorMode is DecorMode.Selected) && planeSession.hitId(it)!=null))
            }) { value ->
                val plane=planeSession.hitId(value.targetEntity)
                val bar=allBars.firstOrNull { b -> b.isHit(value.targetEntity) }
                if(bar!=null) barTarget(bar)?.let { id -> turnTap(id,bar.endSteps(value.targetEntity)) }
                else if(menuGrab.isHit(value.targetEntity)) menuGrab.tap("native")
                else if(garden?.isDoor(value.targetEntity)==true) { if(gate.acceptTap()) doorTap() }
                else if(plane!=null && placement.state.value.plant!=null && gate.acceptTap()) {
                    scene.tapPoint(value.position)?.let { placement.previewAt(plane,it) }
                } else if(plane!=null) {
                    // A tap on a detected surface is a tap elsewhere: it hides the item's controls.
                    if(decorMode is DecorMode.Selected && gate.acceptTap()) cancelDecor("tap_elsewhere")
                } else scene.resolve(value.targetEntity)?.let(::objectTap)
            }
        }
        .pointerInput(scene) {
            try {
                detectSpatialDragGesture(context,targetedToEntity=TargetEntity.any {
                    // Panel bars are not ray targets for a drag while an Ivy tool is active: painting rays are untouched.
                    // Round 8: except the Ivy tool panel's own bar, so the panel can be moved while painting.
                    (ivy.editing && com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS_FOLLOW && toolbarDrag.isHit(it)) || !ivy.editing && (menuGrab.isHit(it) || treeGrab.isHit(it) || panelDrags.any { d -> d.isHit(it) } || allBars.any { b -> b.isHit(it) } || scene.resolve(it)!=null || garden?.isDoor(it)==true) },
                    onDragStart={ _,value ->
                        // v1.1: the press is only noted here. It starts to move its target once it is a drag (PressIntent).
                        menuGrab.release();treeGrab.release();releasePanels();turnRelease()
                        press.begin(android.os.SystemClock.uptimeMillis());pressTarget[0]=value.targetEntity
                    },
                    onDragEnd={
                        val tapped=press.end(android.os.SystemClock.uptimeMillis())
                        val target=pressTarget[0];pressTarget[0]=null
                        menuGrab.release();treeGrab.release();releasePanels();turnRelease()
                        snapRelease.set(true)
                        try { drag.release("ROOM_DRAG_END") } finally { snapRelease.set(false) }
                        // A short press that never moved its target is a tap on it.
                        if(tapped && !ivy.editing) {
                            val bar=allBars.firstOrNull { b -> b.isHit(target) }
                            if(bar!=null) barTarget(bar)?.let { id -> turnTap(id,bar.endSteps(target)) }
                            else if(menuGrab.isHit(target)) menuGrab.tap("press")
                            else if(garden?.isDoor(target)==true) { if(gate.acceptTap()) doorTap() }
                            else scene.resolve(target)?.let(::objectTap)
                        }
                    },
                    onDragCancel={ press.cancel();pressTarget[0]=null;gate.cancel();menuGrab.release();treeGrab.release();releasePanels();turnRelease(); drag.release("ROOM_DRAG_CANCEL") }) {
                    val moved=scene.parentDelta(com.pico.spatial.core.math.Vector3(it.dragAmount.x,it.dragAmount.y,it.dragAmount.z))
                    // Headset round: one report that would move a panel or the star button by more than a hand can
                    // (the ray met another surface) is dropped; the drag goes on with the next report.
                    if(moved!=null && (panelDrags.any { d -> d.dragging } || menuGrab.dragging) && !com.ivory.magicgardenspatial.domain.model.PanelReach.step(moved.x,moved.y,moved.z)) {
                        com.ivory.magicgardenspatial.content.PanelDragDiagnostics.jumps.incrementAndGet()
                        android.util.Log.w("MagicGardenInput","PANEL_DRAG_JUMP_IGNORED space=Full delta=$moved")
                        return@detectSpatialDragGesture
                    }
                    if(press.active && !press.dragging) {
                        if(!press.travel(moved?.x ?: 0f,moved?.y ?: 0f,moved?.z ?: 0f,android.os.SystemClock.uptimeMillis())) return@detectSpatialDragGesture
                        // The press has become a drag: its target starts to move now.
                        val target=pressTarget[0]
                        placement.cancel();gate.dragRecognized()
                        val panelDrag=panelDrags.firstOrNull { d -> d.isHit(target) }
                        val bar=allBars.firstOrNull { b -> b.isHit(target) }
                        when {
                            bar!=null -> {drag.release("ROOM_ROTATE_GRAB");if(bar.handleHit(target)) turnStart(bar)}
                            panelDrag!=null -> {drag.release("ROOM_PANEL_GRAB");panelDrag.start(target)}
                            menuGrab.isHit(target) -> {drag.release("ROOM_MENU_GRAB");menuGrab.start(target)}
                            treeGrab.isHit(target) -> {drag.release("ROOM_TREE_GRAB");treeGrab.start(target)}
                            garden?.isDoor(target)==true -> Unit // The house door is part of the wall: it never moves.
                            else -> {
                                // Headset round: an item is grabbed and moved directly, like a core plant.
                                val item=scene.resolve(target)?.takeIf { o -> o.type.decorative }
                                // Another item's controls are hidden; the grabbed item's own controls stay and follow it.
                                if(item!=null && (decorMode as? DecorMode.Selected)?.id!=item.id) cancelDecor("grab_other")
                                if(item!=null && item.type.wallMounted) {
                                    // v1.1 wall item: it slides along the wall it hangs on, as that wall is now (a frozen
                                    // copy). No wall known there: it does not move.
                                    if(DecorSelect.movable(decorMode) && currentDecor.state.value.editable) grabWallItem(item,target)
                                } else
                                if(item==null || (DecorSelect.movable(decorMode) && currentDecor.state.value.editable)) {
                                    arrival.finishAll("drag") // A plant in the hand has its full size and bounds.
                                    drag.start(target)
                                    // QA2 P1-C: show every surface the plant can be dropped on.
                                    if(drag.activeId!=null) planeSession.highlightSupports(true)
                                }
                            }
                        }
                    }
                    val held=panelDrags.firstOrNull { d -> d.dragging }
                    when {turning() -> turnDrag(moved)
                        held!=null -> held.drag(moved)
                        menuGrab.dragging -> menuGrab.drag(it.dragAmount)
                        treeGrab.dragging -> treeGrab.drag(it.dragAmount)
                        else -> drag.drag(it.dragAmount,it.targetEntity)}
                }
            } finally { press.cancel();gate.cancel();menuGrab.release();treeGrab.release();releasePanels();turnRelease(); drag.release("ROOM_INPUT_SCOPE_CANCELLED") }
        },attachments={
        for(host in com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.all) {
            AttachmentPanel(attachmentSession.id(host.id(true)),size=with(density) {IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx())},
                alignment=AttachmentPanelComponent.Alignment.CENTER) {
                com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Magic") {
                    Box(Modifier.fillMaxSize().semantics {contentDescription="Full Space Magic Tree UI"}) {
                        com.ivory.magicgardenspatial.ui.magictree.MagicTreePanelBinding(services.rewards,host.expanded,
                            menu.fullHost && magicLoaded && !ivyState.editing && host.expanded==panels.magicExpanded,
                            onExpand={panels=panels.copy(magicExpanded=true)},onCollapse={panels=panels.copy(magicExpanded=false)},guide=guide,
                            pulse=guidePulse,guideTarget=guideTarget)
                    }
                }
            }
        }
        AttachmentPanel(attachmentSession.id("room-ivy-tools-760x160"),
            size=with(density) { IntSize(760.dp.roundToPx(),160.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Toolbar") {
                // v1.1: the tool bar exists only inside a mode; the Ivy toolbar is its in-mode view, with the same calls.
                GardenToolbar(ivyState,decorMode,menu.fullHost && loaded && !developerState.busy,barShown,
                    accessHint=com.ivory.magicgardenspatial.platform.SpatialDataAccess.HINT.takeIf { sceneReady && !spatialAccess },
                    plantUnlocked=ivyRevealed && com.ivory.magicgardenspatial.domain.ivy.IvyCapacityPolicy.canPlant(progressionState),
                    onTakeBack=takeBackEdit,door=doorAction,
                    onEnter=enterDraw,onExit={ivy.exit(); gate.cancel()},onErase=enterErase)
            }
        }
        AttachmentPanel(attachmentSession.id(InventoryPanelScene.ID),
            size=with(density) { IntSize(InventoryPanelScene.WIDTH_DP.dp.roundToPx(),InventoryPanelScene.HEIGHT_DP.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.CENTER) {
            com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Inventory") {
                if(menu.fullHost && inventoryOpen && inventoryPose!=null && !ivyState.editing) InventoryPanel(
                    InventoryPresentation.cards(progressionState,ivyRevealed,ivyStrokes,decorState,application.rewardTablePlants,
                        menu.fullHost && loaded && !developerState.busy,decorMode !is DecorMode.Spawning && (decorMode as? DecorMode.Selected)?.busy!=true,
                        grass=grassGranted,grassReady=grassReady,doors=doors,ivyHeld=ivyState.paths).also { cards ->
                            com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.ivyCount=cards.filterIsInstance<com.ivory.magicgardenspatial.ui.inventory.InventoryCard.Ivy>().firstOrNull()?.let { it.placed to it.capacity } },
                    deliveryState.fresh,inventoryKey,InventoryPresentation.blocked(decorState) ?: decorHint,
                    com.ivory.magicgardenspatial.platform.SpatialDataAccess.HINT.takeIf { sceneReady && !spatialAccess },onClose={ inventoryOpen=false },
                    onDraw={ inventoryOpen=false;enterDraw() },onErase={ inventoryOpen=false;enterErase() },
                    onPlace=beginPlace,newDecor=deliveryState.newDecor,onSlotOpened={ delivery.slotOpened(it) })
                else Box(Modifier.fillMaxSize())
            }
        }
        if(developerHost!=null) {
            AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Access),size=with(density) {IntSize(220.dp.roundToPx(),80.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                // v1.1: the DEV entry is a button of the system menu; this canvas stays empty and hidden.
                PicoTheme {Box(Modifier.fillMaxSize())}
            }
            AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Panel),size=with(density) {IntSize(760.dp.roundToPx(),900.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                PicoTheme {if(menu.fullHost) DeveloperPanel(developer,"Full Space",confirmationInPanel=true) {
                    Column {
                        Text("Collision / placement / plane diagnostics",color=GardenPalette.MagicGold)
                        Box(Modifier.fillMaxWidth().height(400.dp)) {
                            SurfacePlacementPanel(surfaceState,loaded,
                    onPotato={
                        if(ivy.editing) ivy.exit()
                        drag.release("PLACEMENT_BEGIN"); gate.cancel(); panels=RoomPlantPanels()
                        scene.plant(SpatialObjectType.TOMATO_CLOCK)?.let { plant ->
                            scene.footprint(plant.id)?.let { placement.begin(plant.snapshotObject(),it) }
                        }
                    },onTree={
                        if(ivy.editing) ivy.exit()
                        drag.release("PLACEMENT_BEGIN"); gate.cancel(); panels=RoomPlantPanels()
                        scene.plant(SpatialObjectType.TODO_TREE)?.let { plant ->
                            scene.footprint(plant.id)?.let { placement.begin(plant.snapshotObject(),it) }
                        }
                    },onConfirm={
                        gate.cancel(); drag.release("PLACEMENT_CONFIRM")
                        placement.confirm()?.let {
                            scene.place(it.objectPose); layoutStore.enqueue(inRoom(it.objectPose))
                            android.util.Log.i("MagicGardenSurface","PLACEMENT_CONFIRMED plane=${it.detectedPlaneId} pose=${it.objectPose}")
                        }
                    },onCancel={placement.cancel()},onDebug={placement.debug()},
                    onRetry={planeSession.stop(); startSurfaces()})
                        }
                        Text("Ivy painting: ${ivyState.status}; paths=${ivyState.paths}; mode=${if(ivyState.erasing) "Erase" else if(ivyState.planting) "Plant" else "Idle"}",color=GardenPalette.Parchment)
                        var trace by remember {mutableStateOf(ivy.captureLockedTrace)}
                        Button(onClick={trace=!trace;ivy.captureLockedTrace=trace}) {Text(if(trace) "Stop Ivy trace" else "Capture Ivy trace")}
                        Text("Existing MagicGardenIvy diagnostics stay active. Exit painting/erasing before changing profiles or resetting.",color=GardenPalette.SageGreen)
                        // v1.1 Grass Patch: read-only (the count follows the claims; nothing is stored).
                        Text("Grass patches: $grassGranted owned (${GrassPatches.PER_STAGE} per claim, first gift included), " +
                            "${DecorRules.placed(decorState.snapshot.records,DecorType.GrassPatch)} placed, at most ${GrassPatches.MAX_PLACED} placed",color=GardenPalette.Parchment)
                    }
                } else Box(Modifier.fillMaxSize())}
            }
        }
        AttachmentPanel(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_ID),
            size=with(density) { IntSize(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.WIDTH_DP.dp.roundToPx(),com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.HEIGHT_DP.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.CENTER) {
            PicoTheme {
                if(menu.fullHost && menuOpen) com.ivory.magicgardenspatial.ui.hud.SystemMenuPanel(
                    primaryLabel=menu.primaryLabel,ready=menu.interactive,error=state.error ?: loadError ?: layoutState.error,
                    status=GardenArrivalTuning.WAIT_HINT_LABEL.takeIf { waitHint },
                    // Where the player is looking now: at the button they pressed. The leave portal appears there.
                    onPrimary={ beginLeave(null,menuGrab.place) },
                    // v1.1: the switch to the other garden (leave portal, the Stage opens again in the other style, enter portal).
                    secondLabel=if(immersive) com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.ROOM else com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.IMMERSIVE,
                    secondDescription=com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.SWITCH_DESCRIPTION,
                    onSecond={ beginLeave(!immersive,menuGrab.place) },secondEnabled=!leaving,
                    onResetLayout=resetLayout,
                    onInventory=if(inventoryAvailable) ({ inventoryOpen=true;menuGrab.close("inventory") }) else null,
                    inventoryEnabled=loaded && !developerState.busy && !ivyState.editing && decorMode==DecorMode.Idle,inventoryDot=deliveryState.dot,
                    devLabel=if(developerState.open) com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.DEV_CLOSE else com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy.DEV_OPEN,
                    onDev=if(developerHost!=null && !developerState.busy) ({ developer.toggle();menuGrab.close("dev") }) else null,
                    guideTarget=guideTarget)
                else Box(Modifier.fillMaxSize())
            }
        }
        AttachmentPanel(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.FULL_ID),
            size=with(density) { IntSize(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.CANVAS_DP.dp.roundToPx(),com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.CANVAS_DP.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.CENTER) {
            PicoTheme {
                if(menu.fullHost) com.ivory.magicgardenspatial.ui.hud.SystemButtonFace(menuOpen,deliveryState.dot,guideTarget.takeIf { !menuOpen }) { menuGrab.tap("panel") }
                else Box(Modifier.fillMaxSize())
                // Performance B2 (no UI change): the Full menu attachment has composed actionable AND has
                // since passed two of its own frames (laid out/drawn), so ~1 s native slots that wait on
                // this signal cannot hold back the menu's first presentation.
                val menuActionable=menu.fullHost && menu.interactive
                LaunchedEffect(menuActionable) {
                    if(menuActionable && !entrySettled.get()) {
                        withFrameNanos {}; withFrameNanos {}
                        if(!entrySettled.getAndSet(true))
                            com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_MENU_SETTLED")
                    }
                }
            }
        }
        for(host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
            val surface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
            AttachmentPanel(attachmentSession.id(roomAttachmentId(host.attachmentId)),
                size=with(density) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) },
                alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Timer") {
                    Box(Modifier.fillMaxSize().semantics { contentDescription="Room Pomodoro panel" }) {
                    TimerPanelBinding(application.pomodoro,host==GardenProjection.Expanded,
                        onCollapse={panels=panels.copy(timerExpanded=false)},motion=motion.progress,
                        interactive=menu.fullHost && pomodoroUnlocked && motion.interactive,
                        activeHost=menu.fullHost && pomodoroUnlocked && loaded && !ivyState.editing && motion.surface==surface,
                        onExpand={panels=panels.copy(timerExpanded=true)})
                    }
                }
            }
        }
        for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            AttachmentPanel(attachmentSession.id(roomAttachmentId(host.attachmentId)),
                size=with(density) { IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx()) },
                alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
                com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Todo") {
                    Box(Modifier.fillMaxSize().semantics { contentDescription="Room To-Do Tree panel" }) {
                    TodoPanelBinding(todoController,host==TodoProjection.Expanded,
                        activeHost=menu.fullHost && loaded && todoAvailable && !ivyState.editing &&
                            (host==TodoProjection.Expanded)==panels.todoExpanded,
                        onCollapse={panels=panels.copy(todoExpanded=false)},
                        onExpand={panels=panels.copy(todoExpanded=true)},hint=guide.todoHint,charmHint=guide.todoCharm,guideTarget=guideTarget)
                    }
                }
            }
        }
        AttachmentPanel(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID),
            size=with(density) { IntSize(com.ivory.magicgardenspatial.content.RewardPopupScene.WIDTH_DP.dp.roundToPx(),com.ivory.magicgardenspatial.content.RewardPopupScene.HEIGHT_DP.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.CENTER) {
            com.ivory.magicgardenspatial.ui.designsystem.HoverTheme("Full:Popup") {
                val notice=dueReward
                if(menu.fullHost && notice!=null && popupPosition!=null) com.ivory.magicgardenspatial.ui.reward.RewardPopupPanel(notice,{delivery.confirm(notice.id)})
                else Box(Modifier.fillMaxSize())
            }
        }
    },initial={content,attachments ->
        scene.create(content,checkNotNull(attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_ID))),scale)
        menuGrab.create(content,attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.FULL_ID)),attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_ID))) { scene.registerPanel(it) }
        if(developerHost!=null) {
            scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)));scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
            developerHost.create(content,attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
        }
        com.ivory.magicgardenspatial.content.TreePanelDiagnostics.fullMenuRoot=attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_ID))?.id.toString()
        attachments.entity(attachmentSession.id("room-tree-nourishment-440x280"))?.let {
            scene.registerPanel(it)
            it.setName("RoomTreeNourishmentPanel")
            com.ivory.magicgardenspatial.content.TreePanelDiagnostics.fullRoot=it.id.toString()
            it.components[com.pico.spatial.core.ecs.TransformComponent::class.java]?.apply {
                setPosition(com.pico.spatial.core.math.Vector3(0.65f,1.45f,-1.3f))
                val nourishmentScale=0.44f/converter.dpToLength(440.dp,LengthUnit.Meters)
                setScaleVector(com.pico.spatial.core.math.Vector3(nourishmentScale,nourishmentScale,nourishmentScale))
            }
            it.enabled=false
            android.util.Log.i("MagicGardenProgression","NOURISHMENT_PANEL attached=true enabled=${it.enabled} space=FullSpace sizeMeters=0.44x0.28 position=${it.transform().position}")
        }
        attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let {
            scene.registerPanel(it);toolbarEntity[0]=it
            scene.registerPanel(toolbarBar.entity()) // The bar becomes a child of the scene root, like the toolbar.
            it.components[com.pico.spatial.core.ecs.TransformComponent::class.java]?.apply {
                setPosition(com.pico.spatial.core.math.Vector3(-0.8f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullToolbarBottom(null),-1.65f))
                val toolbarScale=0.64f/converter.dpToLength(760.dp,LengthUnit.Meters)
                setScaleVector(com.pico.spatial.core.math.Vector3(toolbarScale,toolbarScale,toolbarScale))
            }
            it.enabled=true
        }
        (listOf(GardenProjection.Expanded.attachmentId,GardenProjection.Compact.attachmentId)+
            listOf(TodoProjection.Expanded.attachmentId,TodoProjection.Compact.attachmentId)).forEach {
            scene.registerPanel(attachments.entity(attachmentSession.id(roomAttachmentId(it))))
        }
        scene.registerPanel(attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID)))
        rewardPopup.create(content,attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID)))
        scene.registerPanel(rewardPopup.bar.entity()) // Plant gestures skip it; the popup owner places it.
        scene.registerPanel(attachments.entity(attachmentSession.id(InventoryPanelScene.ID)))
        inventoryPanel.create(content,attachments.entity(attachmentSession.id(InventoryPanelScene.ID)))
        scene.registerPanel(inventoryPanel.bar.entity())
        allBars.forEach { scene.attachControl(it.entity()) } // Rotate bars: children of the scene root, skipped by plant gestures.
        sceneReady=true
    },update={_,attachments ->
        @Suppress("UNUSED_VARIABLE") val layoutRevision=layoutTick
        scene.setPanelOffsets({ panelOffsets[com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,it] },plantPanelDrags.firstOrNull { it.second.dragging }?.first)
        headFallback[0]=com.ivory.magicgardenspatial.domain.model.PotVector(0f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.eyeHeight(comfortEye),0f)
        scene.setHeadFallback(headFallback[0]);menuGrab.setHeadFallback(headFallback[0])
        rewardPopup.sync(converter.dpToLength(1.dp,LengthUnit.Meters),menu.fullHost && dueReward!=null && !ivyState.editing,
            attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID)),popupPosition,dueReward?.id,headFallback[0])
        inventoryPanel.sync(converter.dpToLength(1.dp,LengthUnit.Meters),menu.fullHost && inventoryOpen && !ivyState.editing,
            attachments.entity(attachmentSession.id(InventoryPanelScene.ID)),inventoryPose,inventoryKey,headFallback[0])
        // v1.1: the tool bar exists only inside a mode (Ivy, placing, taking back).
        attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let { tools -> if(tools.enabled!=barShown) tools.enabled=barShown }
        developerHost?.sync(.11f/converter.dpToLength(220.dp,LengthUnit.Meters),.60f/converter.dpToLength(760.dp,LengthUnit.Meters),menu.fullHost,developerState.open,
            attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
        toolbarReach?.let { reach ->
            if(toolbarApplied[0]!=reach) attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let {
                it.transform().setPosition(reach); toolbarApplied[0]=reach; comfortApplied[0]=true
            }
        }
        // v1.1: a toolbar the player moved stays where it was put (the wall reach above may still pull it forward).
        if(toolbarMoved[0]!=null) comfortApplied[0]=true
        comfortEye?.let { eye ->
            val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
            if(!comfortApplied[0]) attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let {
                it.transform().setPosition(com.pico.spatial.core.math.Vector3(-0.8f,defaults.fullToolbarBottom(eye),-1.65f)); comfortApplied[0]=true
            }
            // Only an unsaved, untouched menu follows the measured height; a saved or dragged menu never moves.
            if(!comfortApplied[1] && menuPose.loaded && menuGrab.placed) {
                if(menuPose.transform==null) menuGrab.moveDefault(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.fullDefault(defaults.fullMenuBottom(eye)))
                comfortApplied[1]=true
            }
        }
        // Headset round: the same canvas is the one Take back button above a selected item (exclusive with the Ivy modes).
        val editing=decorMode as? DecorMode.Selected
        attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let { tools ->
            val above=editing?.let { scene.topOf(it.id) }?.let { com.pico.spatial.core.math.Vector3(it.x,it.y+DecorSelect.BUTTON_LIFT_M,it.z) }
            // v1.1 Magic Door: its two buttons are in front of the door at hand height (its top is 2 m up); the house
            // door's one button is in front of the house door.
            val doorRoot=editing?.takeIf { it.type==DecorType.MagicDoor }?.let { scene.get(it.id)?.root?.transform()?.position }
            val top=when {
                // Round 7: just above the door's top (they were over its arch).
                doorRoot!=null -> com.ivory.magicgardenspatial.ui.inventory.DoorHud.aboveTop(com.ivory.magicgardenspatial.domain.model.PotVector(doorRoot.x,doorRoot.y,doorRoot.z))
                    .let { com.pico.spatial.core.math.Vector3(it.x,it.y,it.z) }
                above!=null -> above
                doorPrompt -> com.ivory.magicgardenspatial.ui.inventory.DoorHud.house.let { com.pico.spatial.core.math.Vector3(it.x,it.y,it.z) }
                else -> null
            }
            if(top!=null) {
                val width=when { doorRoot!=null -> com.ivory.magicgardenspatial.ui.inventory.DoorHud.TWO_BUTTONS_M;above==null -> com.ivory.magicgardenspatial.ui.inventory.DoorHud.HOUSE_BUTTON_M;else -> DecorSelect.BUTTON_WIDTH_M }
                val hudScale=width/converter.dpToLength(760.dp,LengthUnit.Meters)
                tools.transform().setPosition(top)
                    .setScaleVector(com.pico.spatial.core.math.Vector3(hudScale,hudScale,hudScale))
                hudApplied[0]=true
                com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.hudAt=com.ivory.magicgardenspatial.domain.model.PotVector(top.x,top.y,top.z)
            } else if(hudApplied[0]) {
                // Back to the tool bar's own place, size and direction.
                val toolbarScale=0.64f/converter.dpToLength(760.dp,LengthUnit.Meters)
                tools.transform().setPosition(toolbarMoved[0] ?: toolbarReach ?: com.pico.spatial.core.math.Vector3(-0.8f,com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullToolbarBottom(comfortEye),-1.65f))
                    .setScaleVector(com.pico.spatial.core.math.Vector3(toolbarScale,toolbarScale,toolbarScale))
                hudApplied[0]=false
                com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.hudAt=null
            }
            // The canvas (tool bar or HUD) turns to the head from where it is now; its direction is never kept from
            // an earlier place. The tool bar's grab bar sits under it, turned with it.
            val p=tools.transform().position
            val facing=toolsFacing.update(p,barShown,FullHead.inFrameOf(tools.getParent(),headFallback[0]))
            tools.transform().setQuaternion(facing.quat())
            com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.tools=tools
            if(!toolbarDrag.dragging) toolbarBar.place(null,p+facing.rotation.turn(com.pico.spatial.core.math.Vector3(0f,-com.ivory.magicgardenspatial.content.PanelGrabBar.DROP,com.ivory.magicgardenspatial.content.PanelGrabBar.FRONT)),
                menu.fullHost && loaded && !developerState.busy && (!ivyState.editing || com.ivory.magicgardenspatial.domain.model.ViewFollow.TOOLS_FOLLOW) && scene.presented() && barShown && decorMode !is DecorMode.Selected && !doorPrompt,facing.quat())
        }
        // v1.1 rotate bars: a core plant's while its panel is expanded and shown; the item's while it is edited.
        val barsAllowed=menu.fullHost && loaded && !ivyState.editing && scene.presented()
        for((type,bar) in plantBars) {
            val expanded=when(type) {
                SpatialObjectType.MAGIC_TREE -> magicLoaded && panels.magicExpanded
                SpatialObjectType.TODO_TREE -> todoAvailable && panels.todoExpanded
                else -> pomodoroUnlocked && panels.timerExpanded
            }
            val id=scene.plant(type)?.id
            // Immersive Garden: no rotate bar for the fixed Magic Tree.
            val at=if(barsAllowed && expanded && type !in arriving) id?.let { scene.rotateBarAt(it) } else null
            if(at!=null) bar.place(null,com.pico.spatial.core.math.Vector3(at.position.x,at.position.y,at.position.z),at.yaw,true) else { bar.hide();id?.let(scene::rotateBarHidden) }
        }
        val itemAt=if(barsAllowed && editing!=null && !editing.type.wall) scene.rotateBarAt(editing.id) else null
        if(itemAt!=null && editing!=null) bar@ run {
            val base=scene.get(editing.id)?.root?.transform()?.position
            itemBar.place(null,com.pico.spatial.core.math.Vector3(itemAt.position.x,itemAt.position.y,itemAt.position.z),itemAt.yaw,true,base?.let { com.pico.spatial.core.math.Vector3(it.x,it.y+0.003f,it.z) })
        } else itemBar.hide()
        if(menuPose.loaded) menuGrab.place(menuPose.transform,com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.fullDefault(com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.fullMenuBottom(comfortEye)))
        @Suppress("UNUSED_VARIABLE") val menuRevision=menuOpen
        menuGrab.sync(buttonScale,scale,menu.fullHost && scene.presented(),true,
            attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec.FULL_ID)),attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec.FULL_ID)))
        val magicProfile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(panels.magicExpanded)
        // A plant that is still growing in shows its panel when it has its size (the panel sits on its bounds).
        scene.bindMagicPanel(attachments.entity(attachmentSession.id(magicProfile.id(true))),menu.fullHost && magicLoaded && !ivyState.editing && SpatialObjectType.MAGIC_TREE !in arriving,
            magicProfile.widthMeters/converter.dpToLength(magicProfile.widthDp.dp,LengthUnit.Meters),panels.magicExpanded)
        scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)
        scene.setPainting(ivyState.editing) // QA2 P0-A: plants are not ray targets in Plant/Erase mode.
        planeSession.render(surfaceState)
        for(host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
            val surface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
            scene.bindPanel(SpatialObjectType.TOMATO_CLOCK,attachments.entity(attachmentSession.id(roomAttachmentId(host.attachmentId))),
                pomodoroUnlocked && loaded && !ivyState.editing && motion.surface==surface && SpatialObjectType.TOMATO_CLOCK !in arriving,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
        for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            scene.bindPanel(SpatialObjectType.TODO_TREE,attachments.entity(attachmentSession.id(roomAttachmentId(host.attachmentId))),
                loaded && todoAvailable && !ivyState.editing && SpatialObjectType.TODO_TREE !in arriving &&
                    (host==TodoProjection.Expanded)==panels.todoExpanded,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
    })
}
