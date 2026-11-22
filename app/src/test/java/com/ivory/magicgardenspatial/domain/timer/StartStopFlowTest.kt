package com.ivory.magicgardenspatial.domain.timer
import org.junit.Assert.*
import org.junit.Test

class StartStopFlowTest {
    @Test fun stopAlwaysReturnsSelectedModeToFullReadyOnSamePage() {
        for(type in SessionType.values()) {
            var now=0L; val timer=PomodoroTimer(MonotonicClock { now })
            timer.select(type); timer.start(); now+=1234
            assertTrue(timer.snapshot().remainingMillis<type.durationMillis)
            assertEquals(TimerSnapshot(TimerPhase.Idle,type.durationMillis,type.durationMillis,type),timer.stop())
            now+=9999999; assertEquals(type.durationMillis,timer.snapshot().remainingMillis)
        }
    }
    @Test fun startAfterStopUsesFreshMonotonicAnchorAndNoSecondSession() {
        var now=100L; val timer=PomodoroTimer(MonotonicClock { now },PomodoroConfig.TenSecondTest)
        timer.select(SessionType.Focus); timer.start(); now+=3000; timer.stop()
        now+=100000; timer.start(); now+=1000
        assertEquals(9000L,timer.snapshot().remainingMillis)
        timer.start(); assertEquals(9000L,timer.snapshot().remainingMillis)
    }
    /** QA round 2 (P1-B): a recovered session is gone; the player chooses a mode again. */
    @Test fun recoveredSessionIsDiscardedAndStartNeedsANewChoice() {
        var now=0L
        val saved=TimerSnapshot(TimerPhase.Running,1500000,12345)
        val timer=PomodoroTimer(MonotonicClock { now },restored=saved)
        now+=999999; assertEquals(initialTimerSnapshot(),timer.snapshot())
        assertEquals(TimerPhase.Idle,timer.start().phase)
        timer.select(SessionType.Focus); assertEquals(1500000L,timer.start().remainingMillis)
        now+=1000; assertEquals(1499000L,timer.snapshot().remainingMillis)
    }
    @Test fun completionNeverRestartsWithoutAnExplicitAction() {
        var now=0L; val timer=PomodoroTimer(MonotonicClock { now },PomodoroConfig.TenSecondTest)
        timer.select(SessionType.Focus); timer.start(); now+=20000
        assertEquals(TimerPhase.Completed,timer.snapshot().phase)
        now+=10000; assertEquals(0L,timer.snapshot().remainingMillis)
        assertEquals(10000L,timer.start().remainingMillis)
        assertEquals(TimerPhase.Running,timer.snapshot().phase)
    }
    @Test fun backReturnsToPreviousSelectorAndRunningRejectsIt() {
        for(type in SessionType.values()) {
            val timer=PomodoroTimer(MonotonicClock { 0 }); timer.select(type); timer.start()
            assertEquals(TimerPhase.Running,timer.back().phase)
            timer.stop()
            val back=timer.back()
            assertNull(back.sessionType)
            assertEquals(if(type==SessionType.Focus) PomodoroPage.Selection else PomodoroPage.BreakOptions,back.page)
            assertEquals(PomodoroPage.Selection,timer.back().page)
        }
    }
    @Test fun stopWithoutSessionDoesNotChangePickerPage() {
        val timer=PomodoroTimer(MonotonicClock { 0 }); timer.showBreakOptions()
        val picker=timer.snapshot(); assertEquals(picker,timer.stop())
    }
}
