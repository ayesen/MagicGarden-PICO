package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.text.Str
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
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.onboarding.components.guidePulse
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

/** Presentation only. The existing binding owns all expanded claim actions and duplicate guards. */
@Composable
internal fun MagicTreePanelBinding(rewards:ProductivityRewards,expanded:Boolean,active:Boolean,
    onExpand:()->Unit,onCollapse:()->Unit,guide:com.ivory.magicgardenspatial.ui.onboarding.GardenGuide?=null,
    pulse:()->Float={0f},guideTarget:com.ivory.magicgardenspatial.ui.onboarding.GuideTarget?=null) {
    if(!active) {Box(Modifier.fillMaxSize());return}
    val card=guide?.card
    if(expanded) {
        // v1.1: a new guide step pulses the card softly, then settles (draw only, no input).
        EnchantedPanel(Modifier.fillMaxSize().guidePulse(pulse),GardenPalette.SageGreen) {
            // 5B: while a guide step is active the Magic Tree speaks; the claim step keeps the existing button.
            if(card!=null) com.ivory.magicgardenspatial.ui.onboarding.components.GuideCardPanel(guide,card,
                Modifier.fillMaxSize().padding(16.dp),guideTarget) {ClaimSeedButton(rewards)}
            else NourishmentBinding(rewards,modifier=Modifier.fillMaxSize().padding(16.dp),onCollapse=onCollapse)
        }
    } else {
        val view=rememberNourishmentUiState(rewards,busy=false)
        // v1.1: while collapsed, the compact summary carries the pulse instead.
        val target=Modifier.fillMaxSize().guidePulse(pulse).clip(RoundedCornerShape(GardenSpace.PanelRadius))
            .spatialHoverEffect().clickable(onClickLabel="Open Magic Tree",role=Role.Button,onClick=onExpand)
            .semantics {contentDescription="Magic Tree compact nourishment"}
        EnchantedPanel(target,GardenPalette.SageGreen) {
            // 5B: the summary names the plant. "Guide" marks a collapsed, waiting guide step.
            val caption=if(card!=null) Str.GUIDE_CAPTION.text() else com.ivory.magicgardenspatial.ui.magictree.components.MagicTreeCopy.TITLE
            if(view.exhausted) Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Text(caption,color=GardenText.Title,style=androidx.compose.ui.text.TextStyle(fontSize=GardenType.Caption,lineHeight=26.sp),maxLines=1)
                Text(view.progress,color=GardenPalette.Parchment,style=androidx.compose.ui.text.TextStyle(fontSize=32.sp,lineHeight=40.sp),maxLines=1)
            } else Row(Modifier.fillMaxSize().padding(horizontal=16.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.Center) {
                Text(caption,color=GardenText.Title,fontSize=GardenType.Caption,maxLines=1)
                Spacer(Modifier.width(12.dp))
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
