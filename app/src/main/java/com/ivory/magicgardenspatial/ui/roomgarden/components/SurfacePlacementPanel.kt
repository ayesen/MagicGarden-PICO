package com.ivory.magicgardenspatial.ui.roomgarden.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.domain.surface.SurfaceKind
import com.ivory.magicgardenspatial.domain.surface.SurfaceOrientation
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementState
import com.pico.spatial.ui.design.*

@Composable
internal fun SurfacePlacementPanel(state:SurfacePlacementState,loaded:Boolean,onPotato:()->Unit,onTree:()->Unit,
    onConfirm:()->Unit,onCancel:()->Unit,onDebug:()->Unit,onRetry:()->Unit) {
    val supports=state.surfaces.values.count { it.kind()==SurfaceKind.Support }
    val walls=state.surfaces.values.count { it.kind()==SurfaceKind.Wall }
    val vertical=state.surfaces.values.count { it.orientation==SurfaceOrientation.Vertical }
    EnchantedPanel(Modifier.fillMaxSize(),GardenPalette.SageGreen) {
        Column(Modifier.fillMaxSize().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("Surface placement",color=GardenPalette.MagicGold)
            Text("${state.status} · $supports supports · $vertical raw vertical planes · $walls wall candidates",color=GardenPalette.Parchment)
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Button(onClick=onPotato,enabled=loaded && state.tracking && supports>0) { Text("Place Potato") }
                Button(onClick=onTree,enabled=loaded && state.tracking && supports>0) { Text("Place Tree") }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Button(onClick=onConfirm,enabled=state.tracking && state.preview!=null) { Text("Confirm placement") }
                Button(onClick=onCancel,enabled=state.plant!=null) { Text("Cancel placement") }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Button(onClick=onDebug) { Text(if(state.debug) "Hide detected planes" else "Show detected planes") }
                Button(onClick=onRetry) { Text("Retry tracking") }
            }
            Text(if(supports==0) "No detected support surfaces. Free plant movement still works."
                else state.message,color=GardenPalette.Parchment)
        }
    }
}
