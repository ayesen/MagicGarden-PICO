package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.*
import org.junit.Assert.*
import org.junit.Test

class TimerPresentationTest {
    @Test fun collapsedIdleHasNoUiAndExpandedIdleHasFullTime() {
        val timer=TimerSnapshot(TimerPhase.Idle,1_500_000,1_500_000)
        assertFalse(TimerPresentation.from(false,timer).visible)
        val expanded=TimerPresentation.from(true,timer)
        assertTrue(expanded.visible); assertTrue(expanded.expanded); assertEquals("25:00",expanded.time)
    }
    @Test fun collapsedRunningPausedAndCompletedHaveDistinctIndicators() {
        val running=TimerPresentation.from(false,TimerSnapshot(TimerPhase.Running,10_000,9001))
        assertTrue(running.visible); assertFalse(running.expanded); assertEquals("00:10",running.time)
        assertEquals("Running",running.status)
        val paused=TimerPresentation.from(false,TimerSnapshot(TimerPhase.Paused,10_000,9001))
        assertEquals("Paused II",paused.status); assertEquals(running.time,paused.time)
        val completed=TimerPresentation.from(false,TimerSnapshot(TimerPhase.Completed,10_000,0))
        assertTrue(completed.visible); assertEquals("Completed",completed.status); assertEquals("00:00",completed.time)
    }
    @Test fun formattingRoundsUpWithoutShowingZeroBeforeCompletion() {
        assertEquals("00:01",TimerPresentation.from(true,TimerSnapshot(TimerPhase.Running,10_000,1)).time)
        assertEquals("01:01",TimerPresentation.from(true,TimerSnapshot(TimerPhase.Paused,100_000,60_001)).time)
    }
    @Test fun togglingPresentationNeverChangesAnyCoreState() {
        var now=100L; val timer=PomodoroTimer(MonotonicClock { now },PomodoroConfig.TenSecondTest).apply { select(SessionType.Focus) }
        fun toggleAndCompare() {
            val before=timer.snapshot()
            repeat(4) { TimerPresentation.from(it%2==0,before) }
            assertEquals(before,timer.snapshot())
        }
        toggleAndCompare(); timer.start(); now+=1234; toggleAndCompare()
        timer.pause(); toggleAndCompare(); timer.resume(); now+=20_000; toggleAndCompare()
    }
    @Test fun loadingDoesNotCreateCollapsedUiOrPretendToBeRunning() {
        assertFalse(TimerPresentation.from(false,null).visible)
        assertEquals("Loading timer",TimerPresentation.from(true,null).status)
    }
    @Test fun clickTogglesOnceButNotBeforePress() {
        val gate=TomatoTapGate(); assertFalse(gate.acceptTap())
        gate.begin(); assertTrue(gate.acceptTap()); assertFalse(gate.acceptTap())
        gate.begin(); assertTrue(gate.acceptTap())
    }
    @Test fun recognizedDragNeverBecomesClickEvenAfterReleaseOrAtBounds() {
        val gate=TomatoTapGate(); gate.begin(); gate.dragRecognized()
        assertFalse(gate.acceptTap()); assertFalse(gate.acceptTap())
        // Only a new press rearms clicks, not release or a lack of applied movement.
        gate.begin(); assertTrue(gate.acceptTap())
    }
    @Test fun cancelAndFocusLossDoNotToggleAndNextPressRecovers() {
        val gate=TomatoTapGate(); gate.begin(); gate.cancel(); assertFalse(gate.acceptTap())
        gate.begin(); assertTrue(gate.acceptTap())
    }
}
