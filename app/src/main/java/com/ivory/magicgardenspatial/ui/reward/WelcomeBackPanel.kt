package com.ivory.magicgardenspatial.ui.reward

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.platform.WelcomeBack
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.Text

/**
 * 1.1.0: the "Welcome back" card and the "Start over" confirm step, drawn on the reward popup's canvas (the
 * Workspace shows one or the other, never both). Stateless: every button only reports the choice.
 */
@Composable
internal fun WelcomeBackPanel(state: WelcomeBack.State, onContinue: () -> Unit, onStartOver: () -> Unit, onConfirm: () -> Unit, onCancel: () -> Unit,
    modifier: Modifier = Modifier) {
    val confirm = state.stage != WelcomeBack.Stage.Ask
    val busy = state.stage == WelcomeBack.Stage.Working
    EnchantedPanel(modifier.fillMaxSize().semantics { contentDescription = if (confirm) "Start over confirmation" else "Welcome back card" }, GardenPalette.MagicGold) {
        Column(Modifier.fillMaxSize().padding(GardenSpace.Medium), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(GardenSpace.Medium, Alignment.CenterVertically)) {
            Text((if (confirm) Str.START_OVER else Str.WELCOME_BACK).text(), color = GardenText.Title, style = TextStyle(fontSize = 32.sp, lineHeight = 40.sp), maxLines = 1)
            if (confirm) Text((if (state.failed) Str.START_OVER_FAILED else Str.START_OVER_CONFIRM).text(), modifier = Modifier.fillMaxWidth(), color = GardenText.Primary,
                style = TextStyle(fontSize = GardenType.Body, lineHeight = 32.sp, textAlign = TextAlign.Center), maxLines = 3)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (confirm) {
                    MagicButton(Str.CANCEL.text(), onCancel, enabled = !busy, style = MagicButtonStyle.Secondary, accessibilityLabel = "Cancel start over")
                    MagicButton(Str.START_OVER.text(), onConfirm, enabled = !busy, accessibilityLabel = "Confirm start over")
                } else {
                    MagicButton(Str.START_OVER.text(), onStartOver, style = MagicButtonStyle.Secondary, accessibilityLabel = "Start over from card")
                    MagicButton(Str.WELCOME_CONTINUE.text(), onContinue, accessibilityLabel = "Continue garden")
                }
            }
        }
    }
}
