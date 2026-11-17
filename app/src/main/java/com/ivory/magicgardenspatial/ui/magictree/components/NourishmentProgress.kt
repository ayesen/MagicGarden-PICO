package com.ivory.magicgardenspatial.ui.magictree.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text

/** Stateless progression-only content. Host supplies the botanical surface; navigation has a separate root. */
@Composable
internal fun NourishmentProgress(state: NourishmentUiState,onClaim:(String)->Unit,
    claimsEnabled:Boolean,modifier:Modifier=Modifier,compact:Boolean=false,onCollapse:(()->Unit)?=null) {
    Column(modifier.semantics { contentDescription="Tree Nourishment progress panel" },
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(if(onCollapse!=null) 8.dp else 12.dp)) {
        if(compact && !state.exhausted) {
            Row(Modifier.fillMaxWidth().height(32.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text("Tree Nourishment",modifier=Modifier.weight(1f),color=GardenPalette.MagicGold,
                    fontSize=GardenType.Caption,maxLines=1)
                val caption=when(state.status) {
                    "Seed Ready" -> "${state.progress} · Seed Ready"
                    "Progress unavailable" -> "Unavailable"
                    "Claiming…" -> "Claiming…"
                    else -> state.progress
                }
                Text(caption,
                    color=GardenPalette.Parchment,fontSize=GardenType.Caption,maxLines=1)
            }
        } else {
            if(onCollapse==null) Text("Tree Nourishment",color=GardenPalette.MagicGold,style=PicoTheme.typography.titleMedium)
            else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text("Tree Nourishment",modifier=Modifier.weight(1f),color=GardenPalette.MagicGold,style=PicoTheme.typography.titleMedium)
                MagicButton("Close",onCollapse,compact=true,accessibilityLabel="Collapse Magic Tree")
            }
            if(!state.exhausted) Text(state.progress,color=GardenPalette.Parchment,fontSize=GardenType.CharmTime)
            Text(state.status,color=GardenPalette.SageGreen,fontSize=GardenType.Body,maxLines=1)
        }
        if(claimsEnabled && !state.exhausted) Row(Modifier.height(72.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
            verticalAlignment=Alignment.CenterVertically) {
            MagicButton("Claim Seed",{
                state.claimStageId?.let(onClaim)
            },enabled=state.canClaim,compact=compact,accessibilityLabel="Claim Seed")
        }
    }
}
