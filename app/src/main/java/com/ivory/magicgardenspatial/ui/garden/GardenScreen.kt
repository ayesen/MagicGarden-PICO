package com.ivory.magicgardenspatial.ui.garden

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ivory.magicgardenspatial.content.GardenContent

@Composable
fun GardenScreen(enterGarden:()->Unit) {
    val context = LocalContext.current
    val app=context.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication
    val services by app.developerProfiles.services.collectAsStateWithLifecycle()
    val placements=app.plantPlacements(services)
    androidx.compose.runtime.key(placements.directory.canonicalPath) {
        val factory = remember(context,placements.directory) { GardenViewModelFactory(context,placements.directory) }
        val vm: GardenViewModel = viewModel(factory = factory)
        val state by vm.state.collectAsStateWithLifecycle()
        GardenContent(state, vm::onEvent,placements,enterGarden)
    }
}
