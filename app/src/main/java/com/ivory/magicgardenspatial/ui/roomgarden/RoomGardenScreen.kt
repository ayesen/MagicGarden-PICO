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

@Composable
internal fun RoomGardenScreen(placements:com.ivory.magicgardenspatial.platform.PlantPlacementStores,exitGarden:()->Unit) {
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
    var popupPosition by remember {mutableStateOf<com.pico.spatial.core.math.Vector3?>(null)}
    val developmentClaims=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0
    val navigation=application.roomGarden
    val magicStore=placements.fullMagic
    val magicPose by magicStore.state.collectAsState()
    var magicLoaded by remember {mutableStateOf(false)}
    LaunchedEffect(magicStore) {magicStore.initialize()}
    val layoutStore=placements.room
    val layoutState by layoutStore.state.collectAsState()
    val state by navigation.state.collectAsState()
    val menu by rememberUpdatedState(com.ivory.magicgardenspatial.ui.hud.MainMenuPresentation.from(state).copy(sharedHost=visibility.shared,fullHost=visibility.full))
    val placement=remember { SurfacePlacementController() }
    val surfaceState by placement.state.collectAsState()
    val planeSession=remember { RoomPlaneSession(placement,
        diagnosticsEnabled=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0) }
    val ivy=remember { RoomIvySession(planeSession,context.applicationContext) }
    val ivyState by ivy.state.collectAsState()
    LaunchedEffect(surfaceState.debug) { ivy.setGuideOverlay(surfaceState.debug) }
    val scene=remember { RoomGardenScene(listOf(planeSession,ivy),pomodoroUnlocked,modeOwner) }
    // MVP B1: spatial data access. A refusal is a normal state. The SDK-owned Stage activity gives the app no
    // permission callback, so the result is polled.
    var spatialAccess by remember { mutableStateOf(com.ivory.magicgardenspatial.platform.SpatialDataAccess.granted(context)) }
    // MVP B2: one-time surface placement of the core plants, from one head pose sampled at entry.
    // QA P2-6: the receipt belongs to the profile, so a reset isolated test profile is placed again.
    val settler=remember(scene,layoutStore,magicStore,services.epoch) { FullPlantSettler(scene,layoutStore,magicStore,services.fullSurface) }
    val currentSettler by rememberUpdatedState(settler)
    val playerFrame=remember { CompletableDeferred<com.ivory.magicgardenspatial.domain.surface.PlayerFrame>() }
    val menuPose by application.roomMenuPlacement.state.collectAsState()
    val treePose by application.roomTreePlacement.state.collectAsState()
    LaunchedEffect(application) {application.roomMenuPlacement.initialize();application.roomTreePlacement.initialize()}
    val menuGrab=remember {com.ivory.magicgardenspatial.content.roomgarden.RoomPanelGrab(
        "RoomMenuTitleGrab",.48f,.52f/640*(200-24-32),.52f/640*56,application.roomMenuPlacement::enqueue)}
    val treeGrab=remember {com.ivory.magicgardenspatial.content.roomgarden.RoomPanelGrab(
        "RoomTreeTitleGrab",.40f,.14f-.036f,.038f,application.roomTreePlacement::enqueue)}
    SideEffect {scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)}
    val snapRelease=remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val releaseScope=rememberCoroutineScope()
    val drag=remember(scene,layoutStore) { PotDragHandler(scene,select={},changed={ snapshot ->
        planeSession.highlightSupports(false) // QA2 P1-C: every release path ends the surface highlight.
        val supports=planeSession.supportGeometry()
        val snapped=if(snapRelease.get()) scene.footprint(snapshot.id)?.let { placement.snapReleased(snapshot,it,supports) } else null
        val pose=snapped?.objectPose ?: snapshot
        scene.place(pose)
        android.util.Log.i("MagicGardenRoom","FULL_PLANT_RELEASED type=${pose.type} snapped=${snapped!=null} surface=${snapped?.detectedPlaneId} " +
            "from=${snapshot.transform.position} position=${pose.transform.position} supports=${supports.map { it.label+"@"+"%.2f".format(it.vertices.map { v -> v.y }.average()) }}")
        // The player placed it with the room known: the one-time surface placement never moves this plant again.
        // A release while no surface is known (spatial access refused) is not a surface choice; the plant is
        // still set on a surface once when planes arrive (QA: plants dragged during refusal stayed floating).
        if(snapRelease.get() && supports.isNotEmpty()) releaseScope.launch { currentSettler.moved(pose.type) }
        if(pose.type==SpatialObjectType.MAGIC_TREE) magicStore.enqueue(pose.transform)
        else layoutStore.enqueue(pose)
    }) }
    val gate=remember { TomatoTapGate() }
    var panels by remember { mutableStateOf(RoomPlantPanels()) }
    val todoController=remember(services.tasks) { TodoPanelController(services.tasks) }
    val timer by services.timer.state.collectAsState()
    LaunchedEffect(services.epoch) {panels=RoomPlantPanels();gate.cancel()}
    LaunchedEffect(todoAvailable) {if(!todoAvailable) panels=panels.copy(todoExpanded=false)}
    // 5B guide: presentation only. A new step opens the Magic Tree panel once; a later collapse is respected.
    val guide=com.ivory.magicgardenspatial.ui.onboarding.rememberGardenGuide(services,com.ivory.magicgardenspatial.ui.onboarding.GuideSpace.Full,
        visibility.full,panels.todoExpanded,panels.timerExpanded,application.developerProfiles.debugBuild && services.isTest)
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
    var toolbarReach by remember { mutableStateOf<com.pico.spatial.core.math.Vector3?>(null) }
    LaunchedEffect(ivyState.editing,sceneReady) {
        if(!ivyState.editing || !sceneReady) return@LaunchedEffect
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        val base=toolbarReach ?: com.pico.spatial.core.math.Vector3(-0.8f,defaults.fullToolbarBottom(comfortEye),-1.65f)
        suspend fun place(head:com.ivory.magicgardenspatial.domain.surface.SurfacePoint,source:String) {
            val centre=com.ivory.magicgardenspatial.domain.surface.SurfacePoint(base.x,base.y+0.07f,base.z)
            val reach=com.ivory.magicgardenspatial.domain.ivy.FullUiReach.reachable(head,centre,planeSession.wallGeometry().values,halfWidth=0.32f)
            val moved=reach!=centre
            android.util.Log.i("MagicGardenRoom","IVY_TOOLBAR_REACH source=$source head=$head from=$centre to=$reach moved=$moved walls=${planeSession.wallGeometry().size}")
            if(moved) toolbarReach=com.pico.spatial.core.math.Vector3(reach.x,reach.y-0.07f,reach.z)
        }
        // First with the entry head position (immediate), then with a fresh sample (the player may have moved).
        withTimeoutOrNull(100) { playerFrame.await() }?.let { place(it.head,"entry") }
        com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.sample()?.let(scene::stageLocal)?.let {
            place(com.ivory.magicgardenspatial.domain.surface.SurfacePoint(it.x,it.y,it.z),"sampled")
        }
    }
    val toolbarApplied=remember { arrayOfNulls<com.pico.spatial.core.math.Vector3>(1) }
    // Reward popup (Full): about 1 m in front of the player at eye height, from one bounded head sample taken
    // while the seed celebration plays. Fallback: straight ahead of the entry pose at the comfort eye height.
    // Chosen once per popup; the popup never follows the head.
    val waitingReward=deliveryState.notices.firstOrNull()?.id
    LaunchedEffect(waitingReward,sceneReady,visibility.full) {
        popupPosition=null
        if(waitingReward==null || !sceneReady || !visibility.full) return@LaunchedEffect
        val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
        val head=com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight.sample()?.let(scene::stageLocal)?.takeIf {defaults.measured(it.y) && it.x.isFinite() && it.z.isFinite()}
        popupPosition=if(head!=null) com.pico.spatial.core.math.Vector3(head.x,head.y-com.ivory.magicgardenspatial.content.RewardPopupScene.FullBelowEye,head.z-com.ivory.magicgardenspatial.content.RewardPopupScene.FullDistance)
            else com.pico.spatial.core.math.Vector3(0f,defaults.eyeHeight(comfortEye)-com.ivory.magicgardenspatial.content.RewardPopupScene.FullBelowEye,-com.ivory.magicgardenspatial.content.RewardPopupScene.FullDistance)
        android.util.Log.i("MagicGardenRoom","REWARD_POPUP_POSE source=${if(head!=null) "measured" else "fallback"} position=$popupPosition")
    }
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
    // Fallback: never hold optional Ivy/plane work on an attachment that does not compose.
    LaunchedEffect(sceneReady) { if(sceneReady) { delay(12_000); entrySettled.set(true) } }
    LaunchedEffect(layoutStore) { layoutStore.initialize() }
    LaunchedEffect(services.tasks) {services.tasks.initialize()}
    LaunchedEffect(sceneReady,layoutState.layout?.clock?.id,visibility.full) {
        if(!sceneReady || layoutState.layout==null || !visibility.full) return@LaunchedEffect
        // A prior Stage may have queued its final release during lifecycle disposal.
        layoutStore.flush()
        // MVP B2: plants without a surface receipt get their pose before the models load. With spatial data
        // allowed, wait briefly for the first support planes; otherwise the comfort pose is used (B1).
        if(settler.pending()) {
            val frame=withTimeoutOrNull(2_500) { playerFrame.await() }
            if(frame!=null) {
                val supports=if(spatialAccess) withTimeoutOrNull(3_500) { stableSupports(planeSession::supportGeometry) } else null
                settler.run(frame,supports.orEmpty(),null)
            }
        }
        val layout=layoutStore.state.value.layout ?: return@LaunchedEffect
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
                val plantsBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_LOAD_BEGIN")
                scene.loadPlants(AssetModelLoader(context),layout)
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_LOADED","durationMs=${com.ivory.magicgardenspatial.platform.StartupTrace.now()-plantsBegin}")
                loaded=true
                magicStore.initialize()
                if(magicStore.state.value.writable) try {
                    val pose=magicStore.state.value.transform ?: com.ivory.magicgardenspatial.domain.model.MagicTreeModel.fullInitial
                    val magicBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
                    scene.loadMagicTree(AssetModelLoader(context),pose)
                    com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_MAGIC_TREE_LOADED","durationMs=${com.ivory.magicgardenspatial.platform.StartupTrace.now()-magicBegin}")
                    if(magicStore.state.value.transform==null) magicStore.save(pose)
                    magicLoaded=true
                } catch(e:CancellationException) {throw e}
                catch(e:Exception) {android.util.Log.e("MagicGardenRoom","MAGIC_TREE_LOAD_FAILED",e);loadError="Magic Tree could not load; saved placement preserved."}
                plantsSettled.set(true)
                com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_PLANTS_SETTLED")
                }
            }
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) {
            android.util.Log.e("MagicGardenRoom","ROOM_MODEL_LOAD_FAILED",e)
            plantsSettled.set(true)
            loadError="Plants could not load. Return to Workspace and enter again to retry."
        } finally { loadingJob.compareAndSet(job,null) }
    }
    LaunchedEffect(loaded,panels,pomodoroUnlocked) {
        if(loaded) { repeat(3) { withFrameNanos { } }; delay(300); scene.diagnoseRays() }
    }
    // Performance B2: data-only plane tracking starts with the Full scene. Optional native plane
    // meshes are deferred (deferOptionalNative) so they do not compete with plants or restored Ivy.
    LaunchedEffect(sceneReady) { if(sceneReady) planeSession.start() }
    // MVP B1: ask once per app start on Full entry; Plant Ivy asks again. Tracking restarts when access arrives.
    LaunchedEffect(sceneReady,visibility.full) {
        if(!sceneReady || !visibility.full) return@LaunchedEffect
        val access=com.ivory.magicgardenspatial.platform.SpatialDataAccess
        if(!access.granted(context) && access.asked.compareAndSet(false,true)) access.request(context)
        while(true) {
            val now=access.granted(context)
            if(now!=spatialAccess) {
                android.util.Log.i("MagicGardenRoom","SPATIAL_ACCESS granted=$now")
                spatialAccess=now
                if(now) { planeSession.stop(); planeSession.start() }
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
            val supports=withTimeoutOrNull(4_000) { stableSupports(planeSession::supportGeometry) }
            if(supports!=null && !ivyState.editing) settler.run(frame,supports,drag.activeId)
            delay(1_000)
        }
    }
    // Rune VFX Phase C: visual-only ring progress on the admitted Full Magic Tree. It waits for the
    // B2 Main-busy gate (plants settled, entry menu actionable, restored Ivy; bounded) and one frame.
    LaunchedEffect(scene,magicLoaded,services.epoch,services.rewards) {
        if(!magicLoaded) return@LaunchedEffect
        val tree=scene.magicTree() ?: return@LaunchedEffect
        val gateBegin=com.ivory.magicgardenspatial.platform.StartupTrace.now()
        while(!plantsSettled.get() || !entrySettled.get() ||
            (ivy.restorePending() && com.ivory.magicgardenspatial.platform.StartupTrace.now()-gateBegin<15_000)) delay(100)
        withFrameNanos { }
        val previewAllowed=application.developerProfiles.debugBuild && (services.isTest || modeOwner.qaHooksAllowed)
        com.ivory.magicgardenspatial.content.runMagicTreeRuneVfx(context,"Full",tree,services.rewards,
            snapshotFlow {visibility.full && magicLoaded},previewAllowed,services.epoch,
            admit={scene.ownsMagicTree(tree)},onAttached=scene::runeVfxAttached)
    }
    DisposableEffect(scene,navigation) {
        onDispose {
            developerHost?.destroy();rewardPopup.destroy();menuGrab.close();treeGrab.close()
            gate.cancel(); drag.release("ROOM_SCENE_DISPOSED")
            scene.close()
        }
    }
    DisposableEffect(view,scene) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val observer=LifecycleEventObserver { _,event ->
            ivy.diagnosticLifecycle("activity_$event")
            if(event==Lifecycle.Event.ON_PAUSE || event==Lifecycle.Event.ON_STOP) {
                ivy.exit()
                gate.cancel(); drag.release("ROOM_LIFECYCLE_CANCEL event=$event")
                menuGrab.release();treeGrab.release()
                planeSession.stop()
            }
            if(event==Lifecycle.Event.ON_RESUME && sceneReady) planeSession.start()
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
                    if(!ivy.editing && events.any {it.kind==InteractionKind.RayBasedPinch && it.isDownEvent()}) gate.begin()
                    if(!ivy.editing) false else {
                        for(info in events) if(info.kind==InteractionKind.RayBasedPinch) {
                            if(ivy.erasing) ivy.eraseEvent(info.pointerId.value,planeSession.wallId(info.targetedEntity),
                                scene.tapPoint(info.position3D)?.let(ivy::scenePointToStage),info.pressed,info.isDownEvent(),info.uptimeMillis,info.isUpEvent())
                            else ivy.nativeEvent(info.pointerId.value,planeSession.wallId(info.targetedEntity),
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
                !ivy.editing && (scene.resolve(it)!=null || (placement.state.value.plant!=null && planeSession.hitId(it)!=null))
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
                detectSpatialDragGesture(context,targetedToEntity=TargetEntity.any {
                    !ivy.editing && (menuGrab.isHit(it) || treeGrab.isHit(it) || scene.resolve(it)!=null) },
                    onDragStart={ _,value ->
                        placement.cancel();gate.dragRecognized();menuGrab.release();treeGrab.release()
                        when {
                            menuGrab.isHit(value.targetEntity) -> {drag.release("ROOM_MENU_GRAB");menuGrab.start(value.targetEntity)}
                            treeGrab.isHit(value.targetEntity) -> {drag.release("ROOM_TREE_GRAB");treeGrab.start(value.targetEntity)}
                            else -> {
                                drag.start(value.targetEntity)
                                // QA2 P1-C: show every surface the plant can be dropped on.
                                if(drag.activeId!=null) planeSession.highlightSupports(true)
                            }
                        }
                    },
                    onDragEnd={
                        menuGrab.release();treeGrab.release()
                        snapRelease.set(true)
                        try { drag.release("ROOM_DRAG_END") } finally { snapRelease.set(false) }
                    },
                    onDragCancel={ gate.cancel();menuGrab.release();treeGrab.release(); drag.release("ROOM_DRAG_CANCEL") }) {
                    when {menuGrab.dragging -> menuGrab.drag(it.dragAmount)
                        treeGrab.dragging -> treeGrab.drag(it.dragAmount)
                        else -> drag.drag(it.dragAmount,it.targetEntity)}
                }
            } finally { gate.cancel();menuGrab.release();treeGrab.release(); drag.release("ROOM_INPUT_SCOPE_CANCELLED") }
        },attachments={
        for(host in com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.all) {
            AttachmentPanel(attachmentSession.id(host.id(true)),size=with(density) {IntSize(host.widthDp.dp.roundToPx(),host.heightDp.dp.roundToPx())},
                alignment=AttachmentPanelComponent.Alignment.CENTER) {
                PicoTheme {
                    Box(Modifier.fillMaxSize().semantics {contentDescription="Full Space Magic Tree UI"}) {
                        com.ivory.magicgardenspatial.ui.magictree.MagicTreePanelBinding(services.rewards,host.expanded,
                            menu.fullHost && magicLoaded && !ivyState.editing && host.expanded==panels.magicExpanded,
                            onExpand={panels=panels.copy(magicExpanded=true)},onCollapse={panels=panels.copy(magicExpanded=false)},guide=guide)
                    }
                }
            }
        }
        AttachmentPanel(attachmentSession.id("room-ivy-tools-760x160"),
            size=with(density) { IntSize(760.dp.roundToPx(),160.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            PicoTheme {
                IvyPlantingToolbar(ivyState,menu.fullHost && loaded && !developerState.busy,
                    onEnter={
                        // B1: without spatial data there is no wall to draw on; ask again instead of entering.
                        if(!com.ivory.magicgardenspatial.platform.SpatialDataAccess.granted(context)) com.ivory.magicgardenspatial.platform.SpatialDataAccess.request(context)
                        else {gate.cancel(); drag.release("IVY_PLANTING_BEGIN"); placement.cancel(); ivy.enter()}
                    },
                    accessHint=com.ivory.magicgardenspatial.platform.SpatialDataAccess.HINT.takeIf { sceneReady && !spatialAccess },
                    onExit={ivy.exit(); gate.cancel()},
                    onErase={gate.cancel(); drag.release("IVY_ERASE_BEGIN"); placement.cancel(); ivy.enterErase()},
                    plantUnlocked=ivyRevealed && com.ivory.magicgardenspatial.domain.ivy.IvyCapacityPolicy.canPlant(progressionState))
            }
        }
        if(developerHost!=null) {
            AttachmentPanel(attachmentSession.id(DeveloperPanelScene.Access),size=with(density) {IntSize(220.dp.roundToPx(),80.dp.roundToPx())},alignment=AttachmentPanelComponent.Alignment.CENTER) {
                PicoTheme {if(menu.fullHost) DeveloperAccess(developer) else Box(Modifier.fillMaxSize())}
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
                            scene.place(it.objectPose); layoutStore.enqueue(it.objectPose)
                            android.util.Log.i("MagicGardenSurface","PLACEMENT_CONFIRMED plane=${it.detectedPlaneId} pose=${it.objectPose}")
                        }
                    },onCancel={placement.cancel()},onDebug={placement.debug()},
                    onRetry={planeSession.stop(); planeSession.start()})
                        }
                        Text("Ivy painting: ${ivyState.status}; paths=${ivyState.paths}; mode=${if(ivyState.erasing) "Erase" else if(ivyState.planting) "Plant" else "Idle"}",color=GardenPalette.Parchment)
                        var trace by remember {mutableStateOf(ivy.captureLockedTrace)}
                        Button(onClick={trace=!trace;ivy.captureLockedTrace=trace}) {Text(if(trace) "Stop Ivy trace" else "Capture Ivy trace")}
                        Text("Existing MagicGardenIvy diagnostics stay active. Exit painting/erasing before changing profiles or resetting.",color=GardenPalette.SageGreen)
                    }
                } else Box(Modifier.fillMaxSize())}
            }
        }
        AttachmentPanel(attachmentSession.id(RoomGardenSpec.ControlsId),
            size=with(density) { IntSize(640.dp.roundToPx(),200.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.BOTTOM_CENTER) {
            PicoTheme {
                if(menu.fullHost) com.ivory.magicgardenspatial.ui.hud.MainHudPanel(
                    ready=menu.interactive,error=state.error ?: loadError ?: layoutState.error,
                    onPress={},onEnter={
                        if(menuGrab.dragging) return@MainHudPanel
                        menuGrab.release();treeGrab.release()
                        ivy.exit()
                        loadingJob.getAndSet(null)?.cancel()
                        gate.cancel();drag.release("ROOM_EXIT")
                        exitGarden()
                    },primaryLabel=menu.primaryLabel,grabbable=true,recordSharedDiagnostics=false)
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
                PicoTheme {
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
                PicoTheme {
                    Box(Modifier.fillMaxSize().semantics { contentDescription="Room To-Do Tree panel" }) {
                    TodoPanelBinding(todoController,host==TodoProjection.Expanded,
                        activeHost=menu.fullHost && loaded && todoAvailable && !ivyState.editing &&
                            (host==TodoProjection.Expanded)==panels.todoExpanded,
                        onCollapse={panels=panels.copy(todoExpanded=false)},
                        onExpand={panels=panels.copy(todoExpanded=true)},hint=guide.todoHint,charmHint=guide.todoCharm)
                    }
                }
            }
        }
        AttachmentPanel(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID),
            size=with(density) { IntSize(com.ivory.magicgardenspatial.content.RewardPopupScene.WIDTH_DP.dp.roundToPx(),com.ivory.magicgardenspatial.content.RewardPopupScene.HEIGHT_DP.dp.roundToPx()) },
            alignment=AttachmentPanelComponent.Alignment.CENTER) {
            PicoTheme {
                val notice=dueReward
                if(menu.fullHost && notice!=null && popupPosition!=null) com.ivory.magicgardenspatial.ui.reward.RewardPopupPanel(notice,{delivery.confirm(notice.id)})
                else Box(Modifier.fillMaxSize())
            }
        }
    },initial={content,attachments ->
        scene.create(content,checkNotNull(attachments.entity(attachmentSession.id(RoomGardenSpec.ControlsId))),scale)
        if(developerHost!=null) {
            scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)));scene.registerPanel(attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
            developerHost.create(content,attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
        }
        com.ivory.magicgardenspatial.content.TreePanelDiagnostics.fullMenuRoot=attachments.entity(attachmentSession.id(RoomGardenSpec.ControlsId))?.id.toString()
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
            scene.registerPanel(it)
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
        sceneReady=true
    },update={_,attachments ->
        rewardPopup.sync(converter.dpToLength(1.dp,LengthUnit.Meters),menu.fullHost && dueReward!=null && !ivyState.editing,
            attachments.entity(attachmentSession.id(com.ivory.magicgardenspatial.content.RewardPopupScene.ID)),popupPosition)
        developerHost?.sync(.11f/converter.dpToLength(220.dp,LengthUnit.Meters),.60f/converter.dpToLength(760.dp,LengthUnit.Meters),menu.fullHost,developerState.open,
            attachments.entity(attachmentSession.id(DeveloperPanelScene.Access)),attachments.entity(attachmentSession.id(DeveloperPanelScene.Panel)))
        toolbarReach?.let { reach ->
            if(toolbarApplied[0]!=reach) attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let {
                it.transform().setPosition(reach); toolbarApplied[0]=reach; comfortApplied[0]=true
            }
        }
        comfortEye?.let { eye ->
            val defaults=com.ivory.magicgardenspatial.domain.model.UiComfortDefaults
            if(!comfortApplied[0]) attachments.entity(attachmentSession.id("room-ivy-tools-760x160"))?.let {
                it.transform().setPosition(com.pico.spatial.core.math.Vector3(-0.8f,defaults.fullToolbarBottom(eye),-1.65f)); comfortApplied[0]=true
            }
            // Only an unsaved, untouched menu follows the measured height; a saved or dragged menu never moves.
            if(!comfortApplied[1] && menuPose.loaded) {
                if(menuPose.transform==null && !menuGrab.dragging) attachments.entity(attachmentSession.id(RoomGardenSpec.ControlsId))
                    ?.transform()?.setPosition(com.pico.spatial.core.math.Vector3(0f,defaults.fullMenuBottom(eye),-1.65f))
                comfortApplied[1]=true
            }
        }
        menuGrab.sync(scene,attachments.entity(attachmentSession.id(RoomGardenSpec.ControlsId)),menuPose)
        val magicProfile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(panels.magicExpanded)
        scene.bindMagicPanel(attachments.entity(attachmentSession.id(magicProfile.id(true))),menu.fullHost && magicLoaded && !ivyState.editing,
            magicProfile.widthMeters/converter.dpToLength(magicProfile.widthDp.dp,LengthUnit.Meters),panels.magicExpanded)
        scene.setPomodoroAvailable(pomodoroUnlocked);scene.setTodoAvailable(todoAvailable)
        scene.setPainting(ivyState.editing) // QA2 P0-A: plants are not ray targets in Plant/Erase mode.
        planeSession.render(surfaceState)
        for(host in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
            val surface=if(host==GardenProjection.Expanded) PanelSurface.Expanded else PanelSurface.Compact
            scene.bindPanel(SpatialObjectType.TOMATO_CLOCK,attachments.entity(attachmentSession.id(roomAttachmentId(host.attachmentId))),
                pomodoroUnlocked && loaded && !ivyState.editing && motion.surface==surface,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
        for(host in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            scene.bindPanel(SpatialObjectType.TODO_TREE,attachments.entity(attachmentSession.id(roomAttachmentId(host.attachmentId))),
                loaded && todoAvailable && !ivyState.editing &&
                    (host==TodoProjection.Expanded)==panels.todoExpanded,
                host.widthMeters/converter.dpToLength(host.widthDp.dp,LengthUnit.Meters))
        }
    })
}
