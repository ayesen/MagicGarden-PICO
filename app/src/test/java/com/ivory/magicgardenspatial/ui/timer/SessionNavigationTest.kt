package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.*
import org.junit.Assert.*
import org.junit.Test

class SessionNavigationTest {
    @Test fun pageComesOnlyFromDurableSessionIncludingSelectedIdleAndBreakOptions() {
        val timer=PomodoroTimer(MonotonicClock { 0 })
        assertEquals(SessionPage.Selection,SessionNavigation.page(timer.snapshot()))
        timer.showBreakOptions()
        assertEquals(SessionPage.BreakOptions,SessionNavigation.page(timer.snapshot()))
        timer.select(SessionType.ShortBreak)
        assertEquals(SessionPage.Timer,SessionNavigation.page(timer.snapshot()))
        timer.reset()
        assertEquals(SessionPage.Timer,SessionNavigation.page(timer.snapshot()))
        timer.back()
        assertEquals(SessionPage.BreakOptions,SessionNavigation.page(timer.snapshot()))
    }
    @Test fun backIsOfferedForIdlePausedCompletedAndNeverRunningOrLoading() {
        for(phase in TimerPhase.values())
            assertEquals(phase!=TimerPhase.Running,SessionNavigation.canBack(phase))
        assertFalse(SessionNavigation.canBack(null))
    }
    @Test fun compactExpansionIsAvailableOnlyForSettledVisibleCompactStates() {
        for(phase in TimerPhase.values()) {
            assertEquals(phase!=TimerPhase.Idle,SessionNavigation.canExpandCompact(false,phase,true))
            assertFalse(SessionNavigation.canExpandCompact(true,phase,true))
            assertFalse(SessionNavigation.canExpandCompact(false,phase,false))
        }
        assertFalse(SessionNavigation.canExpandCompact(false,null,true))
    }
    @Test fun repeatedTogglesPreserveEveryPageAndAllSnapshotFields() {
        val states=mutableListOf(TimerSnapshot(TimerPhase.Idle,1500000,1500000,null),
            TimerSnapshot(TimerPhase.Idle,1500000,1500000,null,PomodoroPage.BreakOptions))
        for(type in SessionType.values()) for(phase in TimerPhase.values())
            states+=TimerSnapshot(phase,type.durationMillis,
                if(phase==TimerPhase.Completed) 0L else if(phase==TimerPhase.Idle) type.durationMillis else 12345L,type)
        for(saved in states) {
            val timer=PomodoroTimer(MonotonicClock { 0 },restored=saved)
            val stable=timer.snapshot()
            repeat(6) { index ->
                val ui=TimerPresentation.from(index%2==0,timer.snapshot())
                assertEquals(stable.page,ui.page)
                assertEquals(stable.page,SessionNavigation.page(timer.snapshot()))
            }
            assertEquals(stable,timer.snapshot())
        }
    }
}
