package com.ivory.magicgardenspatial.domain.timer

import org.junit.Assert.*
import org.junit.Test

class PomodoroSessionModesTest {
    private class Clock(var now: Long=100) : MonotonicClock { override fun nowMillis()=now }
    @Test fun freshSessionRequiresSelectionBeforeStart() {
        val timer=PomodoroTimer(Clock())
        val idle=timer.snapshot()
        assertNull(idle.sessionType)
        assertEquals(idle,timer.start())
    }
    @Test fun eachModeSelectsItsOwnFullDurationWithoutStarting() {
        for(type in SessionType.values()) {
            val timer=PomodoroTimer(Clock())
            assertEquals(TimerSnapshot(TimerPhase.Idle,type.durationMillis,type.durationMillis,type),timer.select(type))
        }
    }
    @Test fun idleSessionRequiresBackBeforeAnotherChoiceAndRunningChoiceIsRejected() {
        val timer=PomodoroTimer(Clock())
        timer.select(SessionType.Focus)
        assertEquals(SessionType.Focus,timer.select(SessionType.LongBreak).sessionType)
        timer.back()
        val choice=timer.select(SessionType.LongBreak)
        assertEquals(TimerSnapshot(TimerPhase.Idle,900000,900000,SessionType.LongBreak),choice)
        timer.start()
        assertEquals(SessionType.LongBreak,timer.select(SessionType.ShortBreak).sessionType)
    }
    @Test fun pausedAndCompletedChoicesCannotReplaceAnUnfinishedOrCompletedSession() {
        for(phase in listOf(TimerPhase.Paused,TimerPhase.Completed)) {
            val saved=TimerSnapshot(phase,1500000,if(phase==TimerPhase.Completed) 0L else 12345L,SessionType.Focus)
            val timer=PomodoroTimer(Clock(),restored=saved)
            assertEquals(saved,timer.select(SessionType.ShortBreak))
        }
    }
    @Test fun resetKeepsEveryModeAndRestoresFullDurationFromEveryPhase() {
        for(type in SessionType.values()) for(phase in TimerPhase.values()) {
            val remaining=if(phase==TimerPhase.Completed) 0L else if(phase==TimerPhase.Idle) type.durationMillis else 1234L
            val timer=PomodoroTimer(Clock(),restored=TimerSnapshot(phase,type.durationMillis,remaining,type))
            assertEquals(TimerSnapshot(TimerPhase.Idle,type.durationMillis,type.durationMillis,type),timer.reset())
        }
    }
    @Test fun backFromPausedDiscardsRemainingAndAllowsAnotherMode() {
        val clock=Clock(); val timer=PomodoroTimer(clock)
        timer.select(SessionType.ShortBreak); timer.start(); clock.now+=1234; timer.pause()
        val selected=timer.back()
        assertNull(selected.sessionType); assertEquals(TimerPhase.Idle,selected.phase)
        assertEquals(selected,timer.start())
        assertEquals(SessionType.LongBreak,timer.select(SessionType.LongBreak).sessionType)
        assertEquals(900_000L,timer.start().remainingMillis)
    }
    @Test fun idleBackDiscardsAndRunningRejectsBackAndAnotherMode() {
        val clock=Clock(); val timer=PomodoroTimer(clock)
        timer.select(SessionType.Focus)
        assertNull(timer.back().sessionType)
        timer.select(SessionType.Focus); timer.start(); clock.now+=4567
        val running=timer.snapshot()
        assertEquals(running,timer.back())
        assertEquals(running,timer.select(SessionType.ShortBreak))
    }
    @Test fun completedBackReturnsToSelectionWithoutAutoStarting() {
        val clock=Clock(); val timer=PomodoroTimer(clock,PomodoroConfig.TenSecondTest)
        timer.select(SessionType.Focus); timer.start(); clock.now+=10_000
        assertEquals(TimerPhase.Completed,timer.snapshot().phase)
        assertNull(timer.back().sessionType)
        assertEquals(TimerPhase.Idle,timer.snapshot().phase)
    }
    @Test fun restartPreservesModeDurationAndRemainingButDropsRunningAnchor() {
        for(type in SessionType.values()) {
            val saved=TimerSnapshot(TimerPhase.Running,type.durationMillis,12345,type)
            val clock=Clock(0); val timer=PomodoroTimer(clock,restored=saved)
            assertEquals(saved.copy(phase=TimerPhase.Paused),timer.snapshot())
            clock.now+=999999; assertEquals(12345L,timer.snapshot().remainingMillis)
            timer.resume(); clock.now+=345; assertEquals(12000L,timer.snapshot().remainingMillis)
        }
    }
    @Test fun unselectedSessionCannotBeRunningPausedOrCompleted() {
        for(phase in listOf(TimerPhase.Running,TimerPhase.Paused,TimerPhase.Completed))
            assertThrows(IllegalArgumentException::class.java) { TimerSnapshot(phase,10000,if(phase==TimerPhase.Completed) 0 else 1000,null) }
    }
}
