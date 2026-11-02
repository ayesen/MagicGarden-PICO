package com.ivory.magicgardenspatial.domain.ivy

import org.junit.Assert.*
import org.junit.Test

class IvyInputDiagnosticsTest {
    private val lines=mutableListOf<String>()
    private val diag=IvyInputDiagnostics(lines::add)

    @Test fun timeoutWhileHeldRecordsNoInventedReleaseAndConsecutiveMissDuration() {
        diag.hardware(90,false,true,0f,1f); diag.begin(1,100,110,7)
        diag.availability(true,true,110)
        diag.availability(false,true,200,"triangleMiss")
        diag.availability(null,true,400) // No input is not a new hit or a renewed miss deadline.
        diag.end(1,550,560,"ray_gap_timeout",7,"freshRight=true")
        val end=lines.last()
        assertTrue(end.contains("nativeUps=0")); assertTrue(end.contains("owner=7"))
        assertTrue(end.contains("eventDurationMs=450")); assertTrue(end.contains("receiveDurationMs=450"))
        assertTrue(end.contains("consecutiveMissMs=360")); assertTrue(end.contains("freshRight=true"))
    }
    @Test fun upAndOwnerReleaseAreLoggedSeparatelyFromDelayedLogicalTriggerRelease() {
        diag.begin(2,100,100,8)
        diag.native(8,false,false,true,200,210,8,null,false,false,true,"Release","")
        diag.end(2,200,210,"release",null,"")
        diag.hardware(260,false,false,0f,0f)
        assertTrue(lines.any { it.contains("IVY_DIAG_OWNER") && it.contains("from=8 to=null") })
        assertTrue(lines.any { it.contains("IVY_DIAG_END") && it.contains("nativeUps=1") })
        assertTrue(lines.last().contains("IVY_DIAG_TRIGGER stroke=2"))
    }
    @Test fun hardwareEdgesBetweenRenderTicksRemainDistinctObservations() {
        diag.begin(3,0,0,9)
        diag.hardware(10,false,true,0f,1f)
        diag.hardware(11,false,false,0f,0f)
        assertEquals(2,lines.count { "IVY_DIAG_TRIGGER" in it })
        assertTrue(lines[1].contains("rightHeld=true")); assertTrue(lines[2].contains("rightHeld=false"))
    }
    @Test fun rawCancelIsRecordedWithoutReinterpretingItAsGenuineNativeUp() {
        diag.begin(4,100,100,9)
        diag.platform("CANCEL",120,121,8194,0,12,0)
        diag.lifecycle(122,"spatialPointerScopeFinished")
        diag.end(4,123,123,"exit",9,"")
        assertTrue(lines.any { "action=CANCEL" in it })
        assertTrue(lines.last().contains("nativeUps=0")); assertTrue(lines.last().contains("reason=exit"))
    }
    @Test fun wallHitRecoveryResetsConsecutiveDurationButRetainsMaximum() {
        diag.begin(5,0,0,9)
        diag.availability(false,true,100); diag.availability(true,true,250)
        diag.availability(false,true,300)
        diag.end(5,350,350,"release",null,"")
        assertTrue(lines.last().contains("consecutiveMissMs=50"))
        assertTrue(lines.last().contains("maxMissMs=150"))
    }
    @Test fun onlyMovesAreThrottledAndRawEdgesKeepExactTimestamps() {
        diag.begin(6,0,0,9)
        diag.platform("MOVE",100,100,0,1,1,0)
        diag.platform("MOVE",101,101,0,1,1,0)
        diag.platform("UP",102,102,0,0,1,0)
        assertEquals(1,lines.count { "action=MOVE" in it })
        assertTrue(lines.last().contains("action=UP")); assertTrue(lines.last().contains("eventMs=102"))
    }
    @Test fun trackingLossIsObservableIndependentlyOfHitAndOwnership() {
        diag.begin(7,0,0,9); diag.availability(true,true,0)
        diag.availability(null,false,100); diag.availability(null,false,200)
        diag.end(7,451,451,"tracking_gap_timeout",9,"")
        assertEquals(1,lines.count { "IVY_DIAG_TRACKING" in it && "running=false" in it })
        assertTrue(lines.last().contains("consecutiveMissMs=351"))
    }
}
