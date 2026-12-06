package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import com.ivory.magicgardenspatial.domain.timer.SessionType

enum class TimerAccent { Sage, Coral, Lilac, Gold }
data class TimerVisualStyle(val caption: String, val accent: TimerAccent, val compactCaption: String = caption) {
    companion object {
        fun forPhase(phase: TimerPhase?, type: SessionType? = SessionType.Focus): TimerVisualStyle {
            val resting = type == SessionType.ShortBreak || type == SessionType.LongBreak
            return when(phase) {
                TimerPhase.Idle -> TimerVisualStyle((if(resting) Str.READY_TO_REST else Str.READY_TO_FOCUS).text(),TimerAccent.Sage)
                TimerPhase.Running -> TimerVisualStyle((if(resting) Str.RESTING else Str.FOCUSING).text(),TimerAccent.Coral)
                TimerPhase.Paused -> TimerVisualStyle((if(resting) Str.REST_INTERRUPTED else Str.FOCUS_INTERRUPTED).text(),TimerAccent.Lilac,
                    (if(resting) Str.INTERRUPTED_REST else Str.INTERRUPTED_FOCUS).text())
                TimerPhase.Completed -> TimerVisualStyle((if(resting) Str.REST_COMPLETE else Str.FOCUS_COMPLETE).text(),TimerAccent.Gold)
                null -> TimerVisualStyle(Str.TIMER_LOADING.text(),TimerAccent.Sage)
            }
        }
    }
}
