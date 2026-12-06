package com.ivory.magicgardenspatial.ui.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.platform.StartupTrace
import androidx.compose.runtime.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import kotlinx.coroutines.launch

/**
 * v1.1 portal: when the enter and leave sounds play. Each sound is still played from exactly one place (here),
 * once per entry and once per exit; only the moment moved, so that it matches the portal.
 * - Enter: when the garden shows its entry portal ([entered]); if the garden does not report within
 *   [ENTER_FALLBACK_MS] of the Stage opening, the sound plays then.
 * - Leave: when the leave portal starts to close ([leaving]); an exit without a portal (Home pressed, no
 *   textures) plays it when the Stage has closed, as before.
 * Feedback only.
 */
internal object GardenSpaceCues {
    const val ENTER_FALLBACK_MS = 2500L
    private val enterPending = java.util.concurrent.atomic.AtomicBoolean(false)
    private val leavePlayed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    /** The Stage was opened. */
    fun entering() {
        enterPending.set(true); leavePlayed.set(false)
        scope.launch { kotlinx.coroutines.delay(ENTER_FALLBACK_MS); entered("fallback") }
    }
    /** The garden is shown (its portal starts, or it goes on without one). Plays once per entry. */
    fun entered(source: String = "garden") {
        if (!enterPending.compareAndSet(true, false)) return
        Log.i("MagicGardenRoom", "GARDEN_ENTER_CUE source=$source")
        com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.enteredGarden()
    }
    /** The leave portal starts to close. Plays once per exit. */
    fun leaving(source: String = "portal") {
        if (!leavePlayed.compareAndSet(false, true)) return
        Log.i("MagicGardenRoom", "GARDEN_LEAVE_CUE source=$source")
        com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.leftGarden()
    }
    /** The Stage has closed: the sound plays now unless the portal played it; the next exit starts fresh. */
    fun left() { leaving("stage_closed"); leaveEnded() }
    fun leaveEnded() { leavePlayed.set(false); enterPending.set(false) }
}

/** Thin SDK adapter. Only the existing default window is minimized/restored, never recreated. */
internal suspend fun enterRoomGarden(navigation: RoomGardenNavigation, navigator: SpatialNavigator) {
    navigation.enter {
        try {
            // Performance A: log-only timing of the existing SDK calls.
            val openBegin=StartupTrace.now();StartupTrace.mark("NAV_OPEN_STAGE_BEGIN")
            // v1.1 Immersive Garden: the player's choice decides this entry (the style cannot change while the Stage is open). Room garden: Mixed, as before.
            val immersive=com.ivory.magicgardenspatial.platform.ImmersiveGarden.latch()
            // The second half of a switch: the Workspace window is shown (restored by the leave), so a Stage that does
            // not open leaves the player in the Workspace, as after any failed entry.
            val reopening=com.ivory.magicgardenspatial.platform.ImmersiveGarden.reopening
            com.ivory.magicgardenspatial.platform.ImmersiveGarden.reopening=false
            // A switch that fails shows the Workspace again (its content was hidden for the switch).
            fun recover(reason:String) { navigation.presentation.curtain(false);if(reopening) Log.w("MagicGardenRoom","GARDEN_SWITCH_FAILED reason=$reason") }
            val style=if(immersive) StageStyle.Full else StageStyle.Mixed
            when(val result=navigator.openStage(RoomGardenSpec.StageId,style=style)) {
                OpenStageResult.Allowed -> {
                    StartupTrace.mark("NAV_OPEN_STAGE_RETURNED","durationMs=${StartupTrace.now()-openBegin}")
                    val minimizeBegin=StartupTrace.now()
                    val minimized=navigator.minimizeWindowContainer(RoomGardenSpec.WorkspaceId)
                    StartupTrace.mark("NAV_MINIMIZE_RETURNED","durationMs=${StartupTrace.now()-minimizeBegin} success=$minimized")
                    Log.i("MagicGardenRoom","STAGE_OPEN_ALLOWED style=${if(immersive) "Full" else "Mixed"} workspaceMinimized=$minimized")
                    // The switch portal in the Shared Space goes when the Workspace window is away again.
                    navigation.presentation.curtain(false)
                    GardenSpaceCues.entering()
                    RoomGardenOpenResult.Allowed
                }
                OpenStageResult.NotAllowed -> {
                    com.ivory.magicgardenspatial.platform.ImmersiveGarden.openFailed();Log.w("MagicGardenRoom","STAGE_OPEN_NOT_ALLOWED");recover("not_allowed")
                    RoomGardenOpenResult.NotAllowed
                }
                is OpenStageResult.Error -> {
                    com.ivory.magicgardenspatial.platform.ImmersiveGarden.openFailed();Log.e("MagicGardenRoom","STAGE_OPEN_ERROR code=${result.code} reason=${result.reason}");recover("error")
                    error("Stage open failed")
                }
            }
        } catch(e: Exception) { navigation.presentation.curtain(false);Log.e("MagicGardenRoom","STAGE_ENTER_FAILED",e); throw e }
    }
}

/**
 * [switchTo] (v1.1): null = back to the Workspace, as before. Not null = a switch to the other garden.
 *
 * Headset P0 (2026-12-04): a switch used to close the Stage with the Workspace window still minimized, so for a
 * moment the app had no shown container at all; on the headset the garden then went away and did not come back
 * (no process death was recorded). A switch now leaves **exactly like "Back to Workspace"** (window restored,
 * then the Stage closed) and the Workspace then enters the other garden the way its own button does: the two
 * halves are the two paths that work on the headset.
 */
internal suspend fun exitRoomGarden(navigation: RoomGardenNavigation, navigator: SpatialNavigator, switchTo: Boolean? = null) {
    navigation.exit {
        try {
            com.ivory.magicgardenspatial.platform.ImmersiveGarden.switchTo=switchTo
            // One continuous portal: the Workspace's content is hidden BEFORE its window is restored (the window
            // must be open for Android to allow the next Stage); only the switch portal is shown in it.
            if(switchTo!=null) navigation.presentation.curtain(true)
            // restoreWindowContainer is a Full Space operation, so restore BEFORE closing Stage.
            val restoreBegin=StartupTrace.now();StartupTrace.mark("NAV_RESTORE_WINDOW_BEGIN")
            val restored=navigator.restoreWindowContainer(RoomGardenSpec.WorkspaceId)
            val closeBegin=StartupTrace.now()
            StartupTrace.mark("NAV_RESTORE_WINDOW_RETURNED","durationMs=${closeBegin-restoreBegin} success=$restored")
            navigator.closeStage()
            StartupTrace.mark("NAV_CLOSE_STAGE_RETURNED","durationMs=${StartupTrace.now()-closeBegin}")
            Log.i("MagicGardenRoom","STAGE_CLOSE_RETURNED workspaceRestored=$restored switchTo=$switchTo")
            GardenSpaceCues.left()
        } catch(e: Exception) {
            com.ivory.magicgardenspatial.platform.ImmersiveGarden.switchTo=null
            navigation.presentation.curtain(false)
            GardenSpaceCues.leaveEnded(); Log.e("MagicGardenRoom","STAGE_EXIT_FAILED",e); throw e
        }
    }
}

@Composable
internal fun rememberEnterGarden(navigation: RoomGardenNavigation): ()->Unit {
    val navigator=LocalSpatialNavigator.current
    val context=androidx.compose.ui.platform.LocalContext.current
    DisposableEffect(navigator,context) {
        val qa=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0 && context.applicationContext.filesDir.name.startsWith("ui-qa-")
        val restore:suspend ()->Unit={navigator.restoreWindowContainer(RoomGardenSpec.WorkspaceId);Unit}
        if(qa) com.ivory.magicgardenspatial.content.SpaceVisualDiagnostics.restoreWorkspace=restore
        onDispose {if(com.ivory.magicgardenspatial.content.SpaceVisualDiagnostics.restoreWorkspace===restore) com.ivory.magicgardenspatial.content.SpaceVisualDiagnostics.restoreWorkspace=null}
    }
    val scope=rememberCoroutineScope()
    return { scope.launch { enterRoomGarden(navigation,navigator) }; Unit }
}
