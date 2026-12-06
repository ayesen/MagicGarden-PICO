package com.ivory.magicgardenspatial.ui.onboarding.components

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.onboarding.*
import com.pico.spatial.ui.design.Text

/**
 * Guide layout for the expanded Magic Tree canvas (440 x 280 dp): one title line, up to four body
 * lines, one action row. Stateless; [claim] supplies the existing Claim Seed button for the claim step.
 */
@Composable
internal fun GuideCardPanel(guide: GardenGuide, card: GuideCard, modifier: Modifier = Modifier,
    target: GuideTarget? = null, claim: @Composable () -> Unit) {
    Column(modifier.semantics { contentDescription = "Magic Garden guide: ${card.step.name}" },
        verticalArrangement = Arrangement.spacedBy(GardenSpace.Small)) {
        Text(if (guide.confirmingSkip) GuideCopy.SKIP_TITLE else card.title, color = GardenText.Title,
            style = TextStyle(fontSize = GardenType.Title, lineHeight = 34.sp), maxLines = 1)
        Text(if (guide.confirmingSkip) GuideCopy.SKIP_BODY else card.body, modifier = Modifier.fillMaxWidth().weight(1f),
            color = GardenText.Primary, style = TextStyle(fontSize = GardenType.Body, lineHeight = 36.sp), maxLines = 4)
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (guide.confirmingSkip) {
                MagicButton(Str.GUIDE_SKIP.text(), guide.onConfirmSkip, compact = true, style = MagicButtonStyle.Secondary, accessibilityLabel = "Confirm skip tour")
                MagicButton(Str.GUIDE_KEEP_GOING.text(), guide.onKeepGoing, compact = true, accessibilityLabel = "Keep going")
            } else {
                when (card.action) {
                    // v1.1: the Claim Seed button gets the soft gold border while the step waits (draw only).
                    GuideAction.Claim -> Box(Modifier.guideTargetGlow(target, GuideTarget.ClaimSeed)) { claim() }
                    GuideAction.None -> Unit
                    else -> MagicButton(card.actionLabel ?: Str.GUIDE_NEXT.text(), guide.onAction, compact = true,
                        accessibilityLabel = "Guide: ${card.actionLabel ?: Str.GUIDE_NEXT.text()}")
                }
                if (!guide.preview) MagicButton(Str.GUIDE_SKIP_TOUR.text(), guide.onSkip, compact = true, style = MagicButtonStyle.Quiet, accessibilityLabel = "Skip tour")
                if (card.pages > 1) Text("${card.page + 1} / ${card.pages}", color = GardenText.Supporting, fontSize = GardenType.Minimum, maxLines = 1)
                if (guide.preview) Text("Preview", color = GardenText.Supporting, fontSize = GardenType.Minimum, maxLines = 1)
            }
        }
    }
}
