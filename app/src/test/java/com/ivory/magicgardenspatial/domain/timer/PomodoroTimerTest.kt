package com.ivory.magicgardenspatial.domain.timer

import org.junit.Assert.*
import org.junit.Test

class PomodoroTimerTest {
    private class Clock(var now: Long = 1_000L) : MonotonicClock { override fun nowMillis() = now }
    private val config = PomodoroConfig.TenSecondTest
    @Test fun defaultsTo25MinutesAndSupportsTenSecondConfiguration() {
        val clock=Clock()
        assertEquals(TimerSnapshot(TimerPhase.Idle,1_500_000,1_500_000,null),PomodoroTimer(clock).snapshot())
        assertEquals(10_000L,PomodoroTimer(clock,config).snapshot().remainingMillis)
    }
    @Test fun startUsesElapsedMonotonicTimeWithoutTickCounting() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }
        t.start(); c.now+=3456
        assertEquals(TimerSnapshot(TimerPhase.Running,10_000,6544),t.snapshot())
    }
    @Test fun repeatedStartDoesNotRestartRunningTimer() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }; t.start(); c.now+=3000
        t.start(); c.now+=1000; assertEquals(6000L,t.snapshot().remainingMillis)
    }
    @Test fun pauseFreezesAndResumeUsesNewAnchor() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }; t.start(); c.now+=2000
        assertEquals(TimerPhase.Paused,t.pause().phase)
        c.now+=100_000; assertEquals(8000L,t.snapshot().remainingMillis)
        t.resume(); c.now+=3000; assertEquals(5000L,t.snapshot().remainingMillis)
    }
    @Test fun completionClampsAtZeroAndDoesNotAutoRestart() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }; t.start(); c.now+=10_000
        assertEquals(TimerSnapshot(TimerPhase.Completed,10_000,0),t.snapshot())
        c.now+=100_000; t.pause(); t.resume()
        assertEquals(TimerPhase.Completed,t.snapshot().phase)
    }
    @Test fun pauseAtDeadlineCompletesInsteadOfPausingZero() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }; t.start(); c.now+=20_000
        assertEquals(TimerPhase.Completed,t.pause().phase)
    }
    @Test fun resetFromEveryPhaseReturnsFullIdle() {
        val c=Clock(); val t=PomodoroTimer(c,config).apply { select(SessionType.Focus) }
        t.reset(); t.start(); c.now+=2000; t.reset()
        assertEquals(TimerSnapshot(TimerPhase.Idle,10_000,10_000),t.snapshot())
        t.start(); t.pause(); t.reset(); t.start(); c.now+=10_000
        assertEquals(TimerPhase.Completed,t.snapshot().phase)
        assertEquals(TimerPhase.Idle,t.reset().phase)
        assertEquals(TimerPhase.Running,t.start().phase)
    }
    @Test fun invalidCommandsDoNotChangeIdleOrPaused() {
        val t=PomodoroTimer(Clock(),config).apply { select(SessionType.Focus) }; val idle=t.snapshot()
        assertEquals(idle,t.pause()); assertEquals(idle,t.resume())
        t.start(); val paused=t.pause(); assertEquals(paused,t.pause()); assertEquals(TimerPhase.Running,t.start().phase)
    }
    /** QA round 2 (P1-B): an unfinished session does not survive a restart; no old anchor, no old remainder. */
    @Test fun runningRestartIsDiscardedToTheInitialIdleState() {
        val saved=TimerSnapshot(TimerPhase.Running,10_000,4321)
        val c=Clock(2); val t=PomodoroTimer(c,config,saved)
        assertEquals(initialTimerSnapshot(config),t.snapshot())
        c.now+=5_000_000; assertEquals(initialTimerSnapshot(config),t.snapshot())
        assertEquals(initialTimerSnapshot(config),t.resume())
    }
    @Test fun otherStatesAndSavedDurationRestoreExactly() {
        for (saved in listOf(TimerSnapshot(TimerPhase.Idle,20_000,20_000),
            TimerSnapshot(TimerPhase.Completed,20_000,0))) {
            assertEquals(saved,PomodoroTimer(Clock(),config,saved).snapshot())
        }
        assertEquals(initialTimerSnapshot(config),PomodoroTimer(Clock(),config,TimerSnapshot(TimerPhase.Paused,20_000,1234)).snapshot())
    }
    @Test fun invalidConfigurationAndInconsistentSnapshotsAreRejected() {
        for (duration in listOf(0L,-1L,Long.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { PomodoroConfig(duration) }
        }
        assertThrows(IllegalArgumentException::class.java) { TimerSnapshot(TimerPhase.Idle,10,9) }
        assertThrows(IllegalArgumentException::class.java) { TimerSnapshot(TimerPhase.Running,10,0) }
        assertThrows(IllegalArgumentException::class.java) { TimerSnapshot(TimerPhase.Completed,10,1) }
    }
}
