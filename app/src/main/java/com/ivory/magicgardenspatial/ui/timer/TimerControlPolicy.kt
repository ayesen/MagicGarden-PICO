package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.TimerPhase

data class TimerControls(val back: Boolean, val start: Boolean, val stop: Boolean)
object TimerControlPolicy {
    fun forScreen(page: SessionPage, phase: TimerPhase?, interactive: Boolean = true, error: Boolean = false): TimerControls {
        val usable=interactive && !error && phase!=null
        val timer=usable && page==SessionPage.Timer
        return TimerControls(
            back=usable && (page==SessionPage.BreakOptions || (page==SessionPage.Timer && SessionNavigation.canBack(phase))),
            start=timer && phase!=TimerPhase.Running,
            stop=timer && phase==TimerPhase.Running,
        )
    }
}
