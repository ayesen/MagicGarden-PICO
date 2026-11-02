package com.ivory.magicgardenspatial.ui.timer

import org.junit.Assert.*
import org.junit.Test

class PanelInputPolicyTest {
    @Test fun hiddenAndUnselectedHostsHaveNoInputBearingContent() {
        for(alpha in listOf(0f,0.5f,1f)) {
            assertFalse(PanelInputPolicy.exposeContent(false,true,alpha))
            assertFalse(PanelInputPolicy.exposeContent(true,false,alpha))
        }
    }
    @Test fun fullyTransparentSelectedHostHasNoInputBearingContent() {
        assertFalse(PanelInputPolicy.exposeContent(true,true,0f))
    }
    @Test fun selectedVisibleHostKeepsContentThroughoutBothFadeDirections() {
        for(alpha in listOf(0.01f,0.5f,1f))
            assertTrue(PanelInputPolicy.exposeContent(true,true,alpha))
    }
    @Test fun compactCanvasIsActionableOnlyAfterSettling() {
        for(phase in com.ivory.magicgardenspatial.domain.timer.TimerPhase.values()) {
            assertFalse(SessionNavigation.canExpandCompact(false,phase,false))
        }
    }
}
