package com.ivory.magicgardenspatial.ui.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.platform.StartupTrace
import androidx.compose.runtime.*
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.OpenStageResult
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import kotlinx.coroutines.launch

/** Thin SDK adapter. Only the existing default window is minimized/restored, never recreated. */
internal suspend fun enterRoomGarden(navigation: RoomGardenNavigation, navigator: SpatialNavigator) {
    navigation.enter {
        try {
            // Performance A: log-only timing of the existing SDK calls.
            val openBegin=StartupTrace.now();StartupTrace.mark("NAV_OPEN_STAGE_BEGIN")
            when(val result=navigator.openStage(RoomGardenSpec.StageId,style=StageStyle.Mixed)) {
                OpenStageResult.Allowed -> {
                    StartupTrace.mark("NAV_OPEN_STAGE_RETURNED","durationMs=${StartupTrace.now()-openBegin}")
                    val minimizeBegin=StartupTrace.now()
                    val minimized=navigator.minimizeWindowContainer(RoomGardenSpec.WorkspaceId)
                    StartupTrace.mark("NAV_MINIMIZE_RETURNED","durationMs=${StartupTrace.now()-minimizeBegin} success=$minimized")
                    Log.i("MagicGardenRoom","STAGE_OPEN_ALLOWED style=Mixed workspaceMinimized=$minimized")
                    RoomGardenOpenResult.Allowed
                }
                OpenStageResult.NotAllowed -> {
                    Log.w("MagicGardenRoom","STAGE_OPEN_NOT_ALLOWED")
                    RoomGardenOpenResult.NotAllowed
                }
                is OpenStageResult.Error -> {
                    Log.e("MagicGardenRoom","STAGE_OPEN_ERROR code=${result.code} reason=${result.reason}")
                    error("Stage open failed")
                }
            }
        } catch(e: Exception) { Log.e("MagicGardenRoom","STAGE_ENTER_FAILED",e); throw e }
    }
}

internal suspend fun exitRoomGarden(navigation: RoomGardenNavigation, navigator: SpatialNavigator) {
    navigation.exit {
        try {
            // restoreWindowContainer is a Full Space operation, so restore BEFORE closing Stage.
            val restoreBegin=StartupTrace.now();StartupTrace.mark("NAV_RESTORE_WINDOW_BEGIN")
            val restored=navigator.restoreWindowContainer(RoomGardenSpec.WorkspaceId)
            val closeBegin=StartupTrace.now()
            StartupTrace.mark("NAV_RESTORE_WINDOW_RETURNED","durationMs=${closeBegin-restoreBegin} success=$restored")
            navigator.closeStage()
            StartupTrace.mark("NAV_CLOSE_STAGE_RETURNED","durationMs=${StartupTrace.now()-closeBegin}")
            Log.i("MagicGardenRoom","STAGE_CLOSE_RETURNED workspaceRestored=$restored")
        } catch(e: Exception) { Log.e("MagicGardenRoom","STAGE_EXIT_FAILED",e); throw e }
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
