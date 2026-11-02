package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.*

data class TimerPresentation(val visible: Boolean, val expanded: Boolean, val time: String,
    val status: String, val phase: TimerPhase?, val sessionType: SessionType? = SessionType.Focus,
    val page: PomodoroPage = if(sessionType==null) PomodoroPage.Selection else PomodoroPage.Timer) {
    companion object {
        fun from(expanded: Boolean, timer: TimerSnapshot?): TimerPresentation {
            val seconds = ((timer?.remainingMillis ?: 0L) + 999L) / 1000L
            val time = "%02d:%02d".format(java.util.Locale.ROOT, seconds / 60, seconds % 60)
            val status = when (timer?.phase) {
                TimerPhase.Idle -> "Ready"
                TimerPhase.Running -> "Running"
                TimerPhase.Paused -> "Paused II"
                TimerPhase.Completed -> "Completed"
                null -> "Loading timer"
            }
            return TimerPresentation(expanded || (timer != null && timer.phase != TimerPhase.Idle),
                expanded, time, status, timer?.phase, timer?.sessionType, timer?.page ?: PomodoroPage.Selection)
        }
    }
}

/** A recognized drag/cancel stays latched through release until the NEXT press. */
class TomatoTapGate {
    private var blocked = true
    private var handled = false
    fun begin() { blocked = false; handled = false }
    fun dragRecognized() { blocked = true }
    fun cancel() { blocked = true }
    fun acceptTap(): Boolean {
        if (blocked || handled) return false
        handled = true
        return true
    }
}

typealias SessionPage = PomodoroPage
object SessionNavigation {
    fun page(timer: TimerSnapshot?) = timer?.page ?: PomodoroPage.Selection
    fun canBack(phase: TimerPhase?) = phase != null && phase != TimerPhase.Running
    fun canExpandCompact(expanded: Boolean, phase: TimerPhase?, interactive: Boolean) =
        !expanded && interactive && phase != null && phase != TimerPhase.Idle
}
