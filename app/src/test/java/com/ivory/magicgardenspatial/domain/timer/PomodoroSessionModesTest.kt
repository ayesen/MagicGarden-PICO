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
            // Reached through commands: a restored unfinished session is discarded (QA round 2, P1-B).
            val clock=Clock(); val timer=PomodoroTimer(clock)
            timer.select(SessionType.Focus); timer.start()
            clock.now+=if(phase==TimerPhase.Completed) 1500000L else 12345L
            val saved=if(phase==TimerPhase.Completed) timer.snapshot() else timer.pause()
            assertEquals(phase,saved.phase)
            assertEquals(saved,timer.select(SessionType.ShortBreak))
        }
    }
    @Test fun resetKeepsEveryModeAndRestoresFullDurationFromEveryPhase() {
        for(type in SessionType.values()) for(phase in TimerPhase.values()) {
            // Every phase is reached through commands: a restored unfinished session is discarded (P1-B).
            val clock=Clock(); val timer=PomodoroTimer(clock)
            if(type!=SessionType.Focus) timer.showBreakOptions()
            timer.select(type)
            if(phase!=TimerPhase.Idle) { timer.start(); clock.now+=1234 }
            if(phase==TimerPhase.Paused) timer.pause()
            if(phase==TimerPhase.Completed) clock.now+=type.durationMillis
            assertEquals(phase,timer.snapshot().phase)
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
    /** QA round 2 (P1-B): every mode's unfinished session is discarded by a restart. */
    @Test fun restartDiscardsAnUnfinishedSessionOfEveryMode() {
        for(type in SessionType.values()) for(phase in listOf(TimerPhase.Running,TimerPhase.Paused)) {
            val saved=TimerSnapshot(phase,type.durationMillis,12345,type)
            val clock=Clock(0); val timer=PomodoroTimer(clock,restored=saved)
            assertEquals(initialTimerSnapshot(),timer.snapshot())
            clock.now+=999999; assertEquals(initialTimerSnapshot(),timer.snapshot())
            assertNull(timer.resume().sessionType)
        }
    }
    @Test fun unselectedSessionCannotBeRunningPausedOrCompleted() {
        for(phase in listOf(TimerPhase.Running,TimerPhase.Paused,TimerPhase.Completed))
            assertThrows(IllegalArgumentException::class.java) { TimerSnapshot(phase,10000,if(phase==TimerPhase.Completed) 0 else 1000,null) }
    }
}
