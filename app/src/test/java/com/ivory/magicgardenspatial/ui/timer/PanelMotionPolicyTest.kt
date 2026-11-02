package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import org.junit.Assert.*
import org.junit.Test

class PanelMotionPolicyTest {
    @Test fun collapsedIdleIsHiddenAndSessionsStayCompact() {
        assertEquals(PanelSurface.Hidden,PanelMotionPolicy.desired(false,TimerPhase.Idle))
        assertEquals(PanelSurface.Hidden,PanelMotionPolicy.desired(false,null))
        for(phase in listOf(TimerPhase.Running,TimerPhase.Paused,TimerPhase.Completed))
            assertEquals(PanelSurface.Compact,PanelMotionPolicy.desired(false,phase))
    }
    @Test fun explicitExpansionIsIndependentOfSessionState() {
        for(phase in TimerPhase.entries) assertEquals(PanelSurface.Expanded,PanelMotionPolicy.desired(true,phase))
    }
    @Test fun expandedRevealFallsWithinRequestedDuration() {
        val hidden=PanelMotionPolicy.plan(PanelSurface.Hidden,PanelSurface.Expanded)
        val compact=PanelMotionPolicy.plan(PanelSurface.Compact,PanelSurface.Expanded)
        assertTrue(hidden.enterMillis in 200..280)
        assertTrue(compact.exitMillis+compact.enterMillis in 200..280)
    }
    @Test fun collapseFallsWithinRequestedDurationIncludingSurfaceHandoff() {
        for(target in listOf(PanelSurface.Compact,PanelSurface.Hidden)) {
            val plan=PanelMotionPolicy.plan(PanelSurface.Expanded,target)
            assertTrue(plan.exitMillis+plan.enterMillis in 150..220)
        }
    }
    @Test fun scaleIsBoundedMonotonicAndEndsAtFullSize() {
        val samples=(0..20).map { PanelMotionPolicy.scale(it/20f) }
        assertTrue(samples.zipWithNext().all { it.first<=it.second })
        assertEquals(0.92f,samples.first(),0.0001f); assertEquals(1f,samples.last(),0.0001f)
        assertEquals(0.92f,PanelMotionPolicy.scale(-1f),0.0001f)
        assertEquals(1f,PanelMotionPolicy.scale(2f),0.0001f)
    }
    @Test fun timerStateChangesDoNotSelectAnotherCompactCanvas() {
        val selected=TimerPhase.entries.filter { it!=TimerPhase.Idle }.map { PanelMotionPolicy.desired(false,it) }
        assertEquals(1,selected.distinct().size)
    }
}
