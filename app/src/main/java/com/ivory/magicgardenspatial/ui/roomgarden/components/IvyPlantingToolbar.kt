package com.ivory.magicgardenspatial.ui.roomgarden.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.content.roomgarden.IvyPlantingUiState
import com.ivory.magicgardenspatial.ui.designsystem.EnchantedPanel
import com.pico.spatial.ui.design.*

/** Stage-owned AttachmentPanel tools; window-attached Augment/Toolbar requires a WindowContainer. */
@Composable
internal fun IvyPlantingToolbar(state:IvyPlantingUiState,ready:Boolean,onEnter:()->Unit,onExit:()->Unit) {
    EnchantedPanel(Modifier.fillMaxSize().semantics { contentDescription="Wall planting tools" }) {
        Column(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Button(onClick=onEnter,enabled=ready && !state.planting,
                    size=ButtonDefaults.buttonSize(width=220.dp,height=72.dp)) { Text("Plant Ivy") }
                if(state.planting) Button(onClick=onExit,
                    size=ButtonDefaults.buttonSize(width=220.dp,height=72.dp)) { Text("Exit Planting") }
                Button(onClick={},enabled=false,
                    size=ButtonDefaults.buttonSize(width=220.dp,height=72.dp)) { Text("Erase Ivy") }
            }
            Text("${state.paths} paths · ${state.status}",maxLines=1)
        }
    }
}
