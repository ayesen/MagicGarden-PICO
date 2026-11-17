package com.ivory.magicgardenspatial.ui.roomgarden

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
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
    val exitGarden:()->Unit={scope.launch {placements.room.flush();exitRoomGarden(navigation,navigator)};Unit}
    key(placements.directory.canonicalPath) {RoomGardenScreen(placements,exitGarden)}
}
