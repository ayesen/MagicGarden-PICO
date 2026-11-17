package com.ivory.magicgardenspatial.ui.magictree

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

/** Presentation only. The existing binding owns all expanded claim actions and duplicate guards. */
@Composable
internal fun MagicTreePanelBinding(rewards:ProductivityRewards,expanded:Boolean,active:Boolean,
    onExpand:()->Unit,onCollapse:()->Unit) {
    if(!active) {Box(Modifier.fillMaxSize());return}
    if(expanded) {
        EnchantedPanel(Modifier.fillMaxSize(),GardenPalette.SageGreen) {
            NourishmentBinding(rewards,modifier=Modifier.fillMaxSize().padding(16.dp),onCollapse=onCollapse)
        }
    } else {
        val state by rewards.state.collectAsState()
        val error by rewards.storageError.collectAsState()
        val view=NourishmentUiState.from(state,error)
        val target=Modifier.fillMaxSize().clip(RoundedCornerShape(GardenSpace.PanelRadius))
            .spatialHoverEffect().clickable(onClickLabel="Open Magic Tree",role=Role.Button,onClick=onExpand)
            .semantics {contentDescription="Magic Tree compact nourishment"}
        EnchantedPanel(target,GardenPalette.SageGreen) {
            Row(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.Center) {
                Text(view.progress,color=GardenPalette.Parchment,fontSize=GardenType.CharmTime,maxLines=1)
                if(view.showReadyDot(false)) {
                    Spacer(Modifier.width(10.dp))
                    // domain_visual: user-requested, non-interactive seed-ready notification.
                    Box(Modifier.size(10.dp).background(GardenPalette.SeedReadyRed,CircleShape)
                        .semantics {contentDescription="Seed ready notification"})
                }
            }
        }
    }
}
