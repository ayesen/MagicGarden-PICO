package com.ivory.magicgardenspatial.ui.garden

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ivory.magicgardenspatial.content.GardenContent

@Composable
fun GardenScreen() {
    val context = LocalContext.current
    val factory = remember(context) { GardenViewModelFactory(context) }
    val vm: GardenViewModel = viewModel(factory = factory)
    val state by vm.state.collectAsStateWithLifecycle()
    GardenContent(state, vm::onEvent)
}
