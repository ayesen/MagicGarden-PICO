package com.ivory.magicgardenspatial.ui.roomgarden

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import androidx.lifecycle.findViewTreeLifecycleOwner
import kotlinx.coroutines.launch

/** The SDK Stage owns navigation; replacing a QA data/placement scene is not a space exit. */
@Composable
internal fun RoomGardenHost() {
    val app=LocalContext.current.applicationContext as SpatialApplication
    val navigation=app.roomGarden
    DisposableEffect(navigation) {
        val token=navigation.sceneAttached()
        com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_STAGE_ATTACHED","token=$token") // Performance A
        onDispose {
            com.ivory.magicgardenspatial.platform.StartupTrace.mark("FULL_STAGE_DISPOSED","token=$token")
            navigation.sceneDisposed(token)
        }
    }
    val services by app.developerProfiles.services.collectAsState()
    val placements=app.plantPlacements(services)
    val navigator=LocalSpatialNavigator.current
    val scope=rememberCoroutineScope()
    // v1.1: null = back to the Workspace; not null = switch to that garden (true = the Immersive Garden).
    val leaveGarden:(Boolean?)->Unit={switchTo -> scope.launch {placements.flushRoom();exitRoomGarden(navigation,navigator,switchTo)};Unit}
    val exitGarden:()->Unit={leaveGarden(null)}
    // Headset QA P0-1: the Stage is a second system task of this app. Left open after Home, the system app
    // menu showed two "Magic Garden" entries (workspace window and an idle Stage). Leaving the app from the
    // garden therefore returns it to the workspace, so only the main window remains. A system dialog only
    // pauses the Stage (observed: permission request), and a sleeping headset is not a player exit.
    val view=androidx.compose.ui.platform.LocalView.current
    val context=LocalContext.current
    DisposableEffect(view,navigation) {
        val lifecycle=view.findViewTreeLifecycleOwner()?.lifecycle
        val power=context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
        val observer=androidx.lifecycle.LifecycleEventObserver { _,event ->
            if(event==androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                val phase=navigation.state.value.phase;val awake=power?.isInteractive!=false
                android.util.Log.i("MagicGardenRoom","STAGE_STOPPED phase=$phase awake=$awake closing=${phase==RoomGardenPhase.Garden && awake}")
                if(phase==RoomGardenPhase.Garden && awake) {
                    exitGarden()
                }
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    key(placements.directory.canonicalPath) {RoomGardenScreen(placements,leaveGarden)}
}
