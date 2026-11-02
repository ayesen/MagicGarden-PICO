package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import org.junit.Assert.*
import org.junit.Test

class TimerVisualStyleTest {
    @Test fun sessionStatesHaveDistinctNamedVisualFeedback() {
        assertEquals(TimerAccent.Coral,TimerVisualStyle.forPhase(TimerPhase.Running).accent)
        assertEquals(TimerAccent.Lilac,TimerVisualStyle.forPhase(TimerPhase.Paused).accent)
        assertEquals(TimerAccent.Gold,TimerVisualStyle.forPhase(TimerPhase.Completed).accent)
        assertTrue(TimerVisualStyle.forPhase(TimerPhase.Paused).caption.contains("interrupted"))
        assertTrue(TimerVisualStyle.forPhase(TimerPhase.Completed).caption.contains("complete"))
    }
    @Test fun physicalTargetsAndMotionStayInsideRequestedDesignRanges() {
        assertTrue(GardenProjection.Expanded.widthMeters in 0.42f..0.50f)
        assertTrue(GardenProjection.Compact.widthMeters in 0.16f..0.22f)
        assertTrue(GardenProjection.RevealMillis in 150..280)
        assertTrue(GardenProjection.PlantGapMeters>0f)
    }
    @Test fun modeSelectionIsExclusiveAndIndependentOfTimerPhase() {
        assertEquals(GardenProjection.Expanded,GardenProjection.profile(true))
        assertEquals(GardenProjection.Compact,GardenProjection.profile(false))
        assertTrue(GardenProjection.Expanded.heightMeters>GardenProjection.Compact.heightMeters)
    }
    @Test fun changingCanvasDimensionsNeverReusesAnInitializedAttachment() {
        assertNotEquals(GardenProjection.Compact.attachmentId,GardenProjection.Expanded.attachmentId)
        assertEquals(GardenProjection.Expanded.attachmentId,
            GardenProjection.Expanded.copy(widthMeters=0.42f).attachmentId)
        assertNotEquals(GardenProjection.Expanded.attachmentId,
            GardenProjection.Expanded.copy(heightDp=400).attachmentId)
    }
}
