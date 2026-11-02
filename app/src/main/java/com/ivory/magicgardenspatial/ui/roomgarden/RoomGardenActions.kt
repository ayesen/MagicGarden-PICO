package com.ivory.magicgardenspatial.ui.roomgarden

import android.util.Log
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
            when(val result=navigator.openStage(RoomGardenSpec.StageId,style=StageStyle.Mixed)) {
                OpenStageResult.Allowed -> {
                    val minimized=navigator.minimizeWindowContainer(RoomGardenSpec.WorkspaceId)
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
            val restored=navigator.restoreWindowContainer(RoomGardenSpec.WorkspaceId)
            navigator.closeStage()
            Log.i("MagicGardenRoom","STAGE_CLOSE_RETURNED workspaceRestored=$restored")
        } catch(e: Exception) { Log.e("MagicGardenRoom","STAGE_EXIT_FAILED",e); throw e }
    }
}

@Composable
internal fun rememberEnterGarden(navigation: RoomGardenNavigation): ()->Unit {
    val navigator=LocalSpatialNavigator.current
    val scope=rememberCoroutineScope()
    return { scope.launch { enterRoomGarden(navigation,navigator) }; Unit }
}
