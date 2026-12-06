package com.ivory.magicgardenspatial.ui.timer.components

import com.ivory.magicgardenspatial.domain.text.Str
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
            MagicButton(Str.POMODORO_5_MIN.text(),{ onAction(TimerAction.ShortBreak) },enabled=enabled)
            MagicButton(Str.POMODORO_15_MIN.text(),{ onAction(TimerAction.LongBreak) },enabled=enabled,style=MagicButtonStyle.Secondary)
        } else {
            MagicButton(Str.POMODORO_FOCUS.text(),{ onAction(TimerAction.Focus) },enabled=enabled)
            MagicButton(Str.POMODORO_REST.text(),{ onAction(TimerAction.BreakOptions) },enabled=enabled,style=MagicButtonStyle.Secondary)
        }
    }
}
