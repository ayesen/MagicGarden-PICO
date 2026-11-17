package com.ivory.magicgardenspatial.domain.ivy

import org.junit.Assert.*
import org.junit.Test

class IvyRestoreGrowthTest {
    @Test fun restoreIsMatureWithoutAdvancingTimeOrVisibility() {
        val a=IvyStrokeAnimation(1500);a.restoreMature()
        assertEquals(IvyStrokePhase.MATURE,a.phase)
        assertEquals(1f,a.advance(0,false,false),0f)
        assertEquals(1f,a.advance(100,true,false),0f)
    }
    @Test fun restoredManualEraseStillUsesTheFullReverseClock() {
        val a=IvyStrokeAnimation(1500);a.restoreMature();assertTrue(a.retract(1f,0,true))
        assertFalse(a.retract(1f,0,true));assertEquals(1f,a.advance(0,true),0f)
        val half=a.advance(600,true);assertTrue(half in .1f.. .9f);assertFalse(a.finished)
        assertEquals(0f,a.advance(1200,true),0f);assertTrue(a.finished)
        assertTrue(runCatching {a.restoreMature()}.isFailure)
    }
    @Test fun ordinaryNewGrowthRemainsVisibilityPausedAndIncremental() {
        val a=IvyStrokeAnimation(1000)
        assertEquals(0f,a.advance(0,true),0f);assertEquals(.2f,a.advance(200,true),.0001f)
        assertEquals(.2f,a.advance(400,false),.0001f);assertEquals(.2f,a.advance(800,true),.0001f)
        assertEquals(.4f,a.advance(1000,true),.0001f);assertEquals(IvyStrokePhase.GROWING,a.phase)
    }
}
