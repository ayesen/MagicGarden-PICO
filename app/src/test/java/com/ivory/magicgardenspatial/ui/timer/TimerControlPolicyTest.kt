package com.ivory.magicgardenspatial.ui.timer
import com.ivory.magicgardenspatial.domain.timer.*
import org.junit.Assert.*
import org.junit.Test
class TimerControlPolicyTest {
    @Test fun singleActionFollowsRunningVersusReadyRecoveryCompleted() {
        assertEquals(TimerControls(true,true,false),TimerControlPolicy.forScreen(SessionPage.Timer,TimerPhase.Idle))
        assertEquals(TimerControls(false,false,true),TimerControlPolicy.forScreen(SessionPage.Timer,TimerPhase.Running))
        assertEquals(TimerControls(true,true,false),TimerControlPolicy.forScreen(SessionPage.Timer,TimerPhase.Paused))
        assertEquals(TimerControls(true,true,false),TimerControlPolicy.forScreen(SessionPage.Timer,TimerPhase.Completed))
    }
    @Test fun rootHasNoBackAndRestPickerHasBack() {
        assertEquals(TimerControls(false,false,false),TimerControlPolicy.forScreen(SessionPage.Selection,TimerPhase.Idle))
        assertEquals(TimerControls(true,false,false),TimerControlPolicy.forScreen(SessionPage.BreakOptions,TimerPhase.Idle))
    }
    @Test fun transitionsErrorsAndLoadingAreInert() {
        val none=TimerControls(false,false,false)
        for(page in SessionPage.values()) for(phase in TimerPhase.values()) {
            assertEquals(none,TimerControlPolicy.forScreen(page,phase,interactive=false))
            assertEquals(none,TimerControlPolicy.forScreen(page,phase,error=true))
        }
        assertEquals(none,TimerControlPolicy.forScreen(SessionPage.Timer,null))
    }
    @Test fun completedWaitsForExplicitStartToRestart() {
        val timer=PomodoroTimer(MonotonicClock { 0 },restored=TimerSnapshot(TimerPhase.Completed,1500000,0))
        assertEquals(TimerPhase.Completed,timer.snapshot().phase)
        assertEquals(TimerPhase.Running,timer.start().phase)
        assertEquals(1500000L,timer.snapshot().remainingMillis)
    }
}
