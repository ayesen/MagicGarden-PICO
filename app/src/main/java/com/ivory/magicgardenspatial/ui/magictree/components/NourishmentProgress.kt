package com.ivory.magicgardenspatial.ui.magictree.components

import com.ivory.magicgardenspatial.domain.text.Str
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

/** Permanent Magic Tree labels (5B): the plant's name and its role in one line. */
internal object MagicTreeCopy {
    val TITLE:String get()=Str.MAGIC_TREE.text()
    val ROLE:String get()=Str.MAGIC_TREE_ROLE.text()
}

/** Stateless progression-only content. Host supplies the botanical surface; navigation has a separate root. */
@Composable
internal fun NourishmentProgress(state: NourishmentUiState,onClaim:(String)->Unit,
    claimsEnabled:Boolean,modifier:Modifier=Modifier,compact:Boolean=false,onCollapse:(()->Unit)?=null) {
    Column(modifier.semantics { contentDescription="Tree Nourishment progress panel" },
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(if(onCollapse!=null) 8.dp else 12.dp)) {
        if(compact && !state.exhausted) {
            Row(Modifier.fillMaxWidth().height(32.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(Str.TREE_NOURISHMENT.text(),modifier=Modifier.weight(1f),color=GardenPalette.MagicGold,
                    fontSize=GardenType.Caption,maxLines=1)
                val caption=when(state.kind) {
                    com.ivory.magicgardenspatial.ui.magictree.NourishmentStatus.SeedReady -> "${state.progress} · ${Str.STATUS_SEED_READY.text()}"
                    com.ivory.magicgardenspatial.ui.magictree.NourishmentStatus.Unavailable -> Str.STATUS_UNAVAILABLE.text()
                    com.ivory.magicgardenspatial.ui.magictree.NourishmentStatus.Claiming -> Str.STATUS_CLAIMING.text()
                    else -> state.progress
                }
                Text(caption,
                    color=GardenPalette.Parchment,fontSize=GardenType.Caption,maxLines=1)
            }
        } else {
            if(onCollapse==null) Text(MagicTreeCopy.TITLE,color=GardenText.Title,fontSize=GardenType.Title,maxLines=1)
            else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(MagicTreeCopy.TITLE,modifier=Modifier.weight(1f),color=GardenText.Title,fontSize=GardenType.Title,maxLines=1)
                MagicButton(Str.CLOSE.text(),onCollapse,compact=true,accessibilityLabel="Collapse Magic Tree")
            }
            // Role line: what this plant is for, shown to every player.
            Text(MagicTreeCopy.ROLE,color=GardenText.Supporting,fontSize=GardenType.Minimum,maxLines=1)
            if(!state.exhausted) Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(state.progress,color=GardenPalette.Parchment,fontSize=GardenType.CharmTime,maxLines=1)
                Column {
                    Text(state.status,color=GardenPalette.SageGreen,fontSize=GardenType.Body,maxLines=1)
                    state.nextSeed?.let {Text(Str.NEXT_SEED.text(it),color=GardenText.Primary,fontSize=GardenType.Minimum,maxLines=1)}
                }
            } else Text(state.status,color=GardenPalette.SageGreen,fontSize=GardenType.Body,maxLines=1)
        }
        if(claimsEnabled && !state.exhausted) Row(Modifier.height(72.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
            verticalAlignment=Alignment.CenterVertically) {
            MagicButton(Str.CLAIM_SEED.text(),{
                state.claimStageId?.let(onClaim)
            },enabled=state.canClaim,compact=compact,accessibilityLabel="Claim Seed")
        }
    }
}
