package com.ivory.magicgardenspatial.ui.garden.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.ui.garden.GardenUiState
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

@Composable
internal fun GardenControls(state: GardenUiState,ready: Boolean,onAdd: ()->Unit,onRemove: ()->Unit,modifier: Modifier=Modifier,
    onEnterGarden: ()->Unit = {},roomBusy: Boolean=false,roomError: String?=null) {
    Column(modifier,horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            Button(onClick=onAdd,enabled=ready && !state.loading && !state.loadFailed) { Text("Add Pot") }
            Button(onClick=onRemove,enabled=ready && state.pots.any { it.id == state.selectedId } && !state.loadFailed) { Text("Remove Selected") }
            Button(onClick=onEnterGarden,enabled=ready && !roomBusy) { Text("Enter Garden") }
        }
        Text("${state.pots.size} pots ? "+(if (state.selectedId == state.tomatoClock?.id && state.selectedId != null) "Tomato clock selected" else state.selectedId?.let { "Selected ${it.take(8)}" } ?: "Select a pot to remove"),
            color=PicoTheme.colorScheme.labelPrimary,style=PicoTheme.typography.bodyMedium)
        Text(state.assetError ?: state.message,color=PicoTheme.colorScheme.labelPrimary,style=PicoTheme.typography.bodyMedium)
        roomError?.let { Text(it,color=PicoTheme.colorScheme.labelPrimary,style=PicoTheme.typography.bodyMedium) }
    }
}
