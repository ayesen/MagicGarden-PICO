package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class PanelPlacementTest {
    private val half=PanelPoint(0.384f,0.384f,0.384f)
    private val right=PanelPoint(1f,0f,0f)
    private val up=PanelPoint(0f,1f,0f)
    private fun fits(result: PanelFit) {
        assertTrue(result.scale>0f && result.scale<=1f)
        result.corners.forEach { p -> for(axis in 0..2) assertTrue(abs(p.axis(axis))<=0.3761f) }
    }
    @Test fun fullSizeFitsAboveSavedLowClockAndShiftsOnlyPanelOffSideEdge() {
        val anchor=PanelPoint(-0.2228f,0.0296f,0.244f)
        val result=PanelPlacement.fit(anchor,right,up,0.46f,0.46f*520/760,half)!!
        fits(result); assertEquals(1f,result.scale,0.0001f)
        assertEquals(anchor.y,result.anchor.y,0f); assertEquals(anchor.z,result.anchor.z,0f)
        assertTrue(result.anchor.x>anchor.x)
    }
    @Test fun nearCeilingShrinksRatherThanMovingClockOrClipping() {
        val anchor=PanelPoint(0f,0.288f,0f)
        val result=PanelPlacement.fit(anchor,right,up,0.46f,0.46f*520/760,half)!!
        fits(result); assertTrue(result.scale<0.3f); assertEquals(anchor,result.anchor)
    }
    @Test fun compactRemainsFullSizeAtHighestExistingClockPosition() {
        val result=PanelPlacement.fit(PanelPoint(0.27f,0.288f,0.30f),right,up,0.20f,0.20f*112/360,half)!!
        fits(result); assertEquals(1f,result.scale,0.0001f)
    }
    @Test fun yawedAndScaledRectanglesRespectEveryVolumePlane() {
        for(angle in listOf(0.0,0.4,1.0,1.57)) for(scale in listOf(0.7f,1f,1.8f)) {
            val r=PanelPoint(cos(angle).toFloat()*scale,0f,sin(angle).toFloat()*scale)
            val result=PanelPlacement.fit(PanelPoint(-0.28f,0.02f,0.29f),r,up*scale,0.46f,0.315f,half)!!
            fits(result)
        }
    }
    @Test fun tiltedRootKeepsAnchorSoPanelStaysAboveItsPlantInLocalSpace() {
        val tiltedUp=PanelPoint(0.6f,0.8f,0f)
        val tiltedRight=PanelPoint(0.8f,-0.6f,0f)
        val anchor=PanelPoint(-0.2f,0.20f,0f)
        val result=PanelPlacement.fit(anchor,tiltedRight,tiltedUp,0.46f,0.315f,half)!!
        fits(result); assertEquals(anchor,result.anchor)
    }
    @Test fun allTypicalDragBoundaryAnchorsHaveSafeSolutions() {
        for(x in listOf(-0.28f,0f,0.28f)) for(y in listOf(-0.05f,0.16f,0.288f)) for(z in listOf(-0.30f,0f,0.30f)) {
            fits(PanelPlacement.fit(PanelPoint(x,y,z),right,up,0.46f,0.315f,half)!!)
        }
    }
    @Test fun unavailableVerticalSpaceReturnsNoFit() {
        assertNull(PanelPlacement.fit(PanelPoint(0f,0.38f,0f),right,up,0.46f,0.315f,half))
        assertNull(PanelPlacement.fit(PanelPoint(0f,0f,0f),right,up,0.46f,0.315f,PanelPoint(0.001f,0.001f,0.001f)))
    }
    @Test fun invalidDimensionsAndNonfiniteTransformsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { PanelPlacement.fit(PanelPoint(0f,0f,0f),right,up,0f,1f,half) }
        assertThrows(IllegalArgumentException::class.java) { PanelPlacement.fit(PanelPoint(Float.NaN,0f,0f),right,up,1f,1f,half) }
    }
}
