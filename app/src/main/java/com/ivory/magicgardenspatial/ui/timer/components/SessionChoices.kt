package com.ivory.magicgardenspatial.ui.timer.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.timer.SessionPage
import com.pico.spatial.ui.design.Text

@Composable
internal fun SessionChoices(page: SessionPage, enabled: Boolean, onAction: (TimerAction) -> Unit) {
    Row(horizontalArrangement=Arrangement.spacedBy(GardenSpace.Medium),verticalAlignment=Alignment.CenterVertically) {
        if(page==SessionPage.BreakOptions) {
            MagicButton("5 Min",{ onAction(TimerAction.ShortBreak) },enabled=enabled)
            MagicButton("15 Min",{ onAction(TimerAction.LongBreak) },enabled=enabled,style=MagicButtonStyle.Secondary)
        } else {
            MagicButton("Focus",{ onAction(TimerAction.Focus) },enabled=enabled)
            MagicButton("Rest",{ onAction(TimerAction.BreakOptions) },enabled=enabled,style=MagicButtonStyle.Secondary)
        }
    }
}
