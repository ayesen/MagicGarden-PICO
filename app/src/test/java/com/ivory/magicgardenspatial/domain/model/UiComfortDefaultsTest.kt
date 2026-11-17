package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.*
import org.junit.Test

class UiComfortDefaultsTest {
    private val d=UiComfortDefaults

    @Test fun implausibleOrMissingHeadHeightsFallBackToNominal() {
        for(bad in listOf(null,0f,-0.4f,0.5f,2.6f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertFalse("$bad",d.measured(bad)); assertEquals(d.NominalEyeHeight,d.eyeHeight(bad),0f)
        }
        assertTrue(d.measured(1.20f)); assertEquals(1.20f,d.eyeHeight(1.20f),0f)
    }

    @Test fun fullDefaultsSitBelowTheEyesAndWellBelowTheOldHeights() {
        // Old fixed values: menu bottom 1.85 m, toolbar bottom 1.60 m.
        assertEquals(1.40f,d.fullMenuBottom(null),1e-6f); assertEquals(1.28f,d.fullToolbarBottom(null),1e-6f)
        for(eye in listOf(1.15f,1.45f,1.60f,1.75f,2.0f)) {
            val menuCentre=d.fullMenuBottom(eye)+0.1625f/2; val toolbarCentre=d.fullToolbarBottom(eye)+0.135f/2
            assertTrue("menu $eye",menuCentre<=eye+0.06f); assertTrue("toolbar $eye",toolbarCentre<=eye+0.12f)
            assertTrue(d.fullMenuBottom(eye)<=1.85f); assertTrue(d.fullToolbarBottom(eye)<=1.73f)
            // Never into the 1.05 m Magic Tree at its default pose.
            assertTrue(d.fullMenuBottom(eye)>=d.FullMinPanelBottom); assertTrue(d.fullToolbarBottom(eye)>=d.FullMinPanelBottom)
        }
        assertTrue(d.fullMenuBottom(1.75f)>d.fullMenuBottom(1.45f)) // Follows a taller player.
    }

    @Test fun sharedMenuDefaultIsNearMidHeightAndFitsWithoutChangingSavedPoses() {
        val half=PotVector(1.0f,0.96f,0.64f)
        val reference=d.sharedMenuReference(half)
        assertEquals(0.096f,reference.y,1e-5f) // Was +0.69 m (0.72 of the half-height).
        // Bottom edge stays above the expanded To-Do / Pomodoro panels (top about -0.23 m at the default poses).
        assertTrue(reference.y-MainHudPlacement.HEIGHT/2>-0.23f+0.20f)
        assertEquals(0.72f,reference.x,1e-6f); assertEquals(0.82f*0.64f,reference.z,1e-6f)
        assertEquals(reference,MainHudPlacement.initial(reference,half,emptyList()))
        // A saved pose, even the old high one, is only constrained to the volume, never re-defaulted.
        val savedHigh=PotVector(0.72f,0.69f,0.52f)
        assertEquals(savedHigh,MainHudPlacement.constrain(savedHigh,half))
    }

    @Test fun obstructedDefaultPrefersAnotherMidHeightSlotBeforeTheTop() {
        val half=PotVector(1.0f,0.96f,0.64f)
        val reference=d.sharedMenuReference(half)
        val block=HudBox(PotVector(reference.x-.2f,reference.y-.15f,reference.z-.1f),PotVector(reference.x+.2f,reference.y+.15f,reference.z+.1f))
        val placed=MainHudPlacement.initial(reference,half,listOf(block))!!
        assertFalse(MainHudPlacement.overlaps(placed,block))
        assertTrue("fallback stays below the old top slot: $placed",placed.y<half.y*0.5f)
    }
}
