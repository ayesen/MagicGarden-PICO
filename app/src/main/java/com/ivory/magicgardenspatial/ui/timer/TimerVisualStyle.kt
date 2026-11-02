package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import com.ivory.magicgardenspatial.domain.timer.SessionType

enum class TimerAccent { Sage, Coral, Lilac, Gold }
data class TimerVisualStyle(val caption: String, val accent: TimerAccent, val compactCaption: String = caption) {
    companion object {
        fun forPhase(phase: TimerPhase?, type: SessionType? = SessionType.Focus): TimerVisualStyle {
            val resting = type == SessionType.ShortBreak || type == SessionType.LongBreak
            return when(phase) {
                TimerPhase.Idle -> TimerVisualStyle(if(resting) "Ready to Rest" else "Ready to Focus",TimerAccent.Sage)
                TimerPhase.Running -> TimerVisualStyle(if(resting) "Resting" else "Focusing",TimerAccent.Coral)
                TimerPhase.Paused -> TimerVisualStyle(if(resting) "Rest interrupted - ready to continue" else "Focus interrupted - ready to continue",TimerAccent.Lilac,
                    if(resting) "Interrupted Rest" else "Interrupted Focus")
                TimerPhase.Completed -> TimerVisualStyle(if(resting) "Rest complete" else "Focus complete",TimerAccent.Gold)
                null -> TimerVisualStyle("Loading timer",TimerAccent.Sage)
            }
        }
    }
}
