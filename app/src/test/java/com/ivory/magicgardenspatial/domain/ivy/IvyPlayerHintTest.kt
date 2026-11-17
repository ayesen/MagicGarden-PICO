package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint.Input
import org.junit.Assert.*
import org.junit.Test

class IvyPlayerHintTest {
    private val ok=Input(planting=true,erasing=false,trackingRunning=true,trackingStatus="RUNNING",eligibleWalls=3,
        controllerSupported=true,sinceEnterMs=10_000)

    @Test fun nothingBlocksNormalPlantingOrIdle() {
        assertNull(IvyPlayerHint.resolve(ok))
        assertNull(IvyPlayerHint.resolve(ok.copy(controllerSupported=null))) // Unknown is not a failure.
        // Outside Plant/Erase the toolbar never nags, whatever the tracking state.
        assertNull(IvyPlayerHint.resolve(ok.copy(planting=false,trackingRunning=false,trackingStatus="Stopped",eligibleWalls=0)))
    }

    @Test fun noTrackedWallIsExplainedAfterAShortGrace() {
        val none=ok.copy(eligibleWalls=0)
        assertNull(IvyPlayerHint.resolve(none.copy(sinceEnterMs=IvyPlayerHint.WALL_GRACE_MS-1)))
        assertEquals(IvyPlayerHint.NoWall,IvyPlayerHint.resolve(none.copy(sinceEnterMs=IvyPlayerHint.WALL_GRACE_MS)))
        assertTrue(IvyPlayerHint.NoWall.text.contains("No wall detected"))
        assertTrue(IvyPlayerHint.NoWall.text.contains("room setup"))
    }

    @Test fun trackingFailuresAreClassifiedFromTheSessionStatus() {
        val off=ok.copy(trackingRunning=false)
        assertEquals(IvyPlayerHint.TrackingDenied,IvyPlayerHint.resolve(off.copy(trackingStatus="Plane tracking unavailable: SecurityException",sinceEnterMs=0)))
        assertEquals(IvyPlayerHint.TrackingUnavailable,IvyPlayerHint.resolve(off.copy(trackingStatus="Plane tracking unavailable: IllegalStateException",sinceEnterMs=0)))
        assertEquals(IvyPlayerHint.TrackingUnavailable,IvyPlayerHint.resolve(off.copy(trackingStatus="Plane tracking failed: RuntimeException",sinceEnterMs=0)))
        // A state that is merely not RUNNING yet (PAUSED, starting) gets a grace period first.
        assertNull(IvyPlayerHint.resolve(off.copy(trackingStatus="PAUSED",sinceEnterMs=IvyPlayerHint.TRACKING_GRACE_MS-1)))
        assertEquals(IvyPlayerHint.TrackingStarting,IvyPlayerHint.resolve(off.copy(trackingStatus="PAUSED",sinceEnterMs=IvyPlayerHint.TRACKING_GRACE_MS)))
    }

    @Test fun unsupportedControllerInputIsExplainedOnlyWhenWallsExist() {
        assertEquals(IvyPlayerHint.NoController,IvyPlayerHint.resolve(ok.copy(controllerSupported=false)))
        assertTrue(IvyPlayerHint.NoController.text.contains("Use a controller"))
        // The more fundamental problem wins.
        assertEquals(IvyPlayerHint.NoWall,IvyPlayerHint.resolve(ok.copy(controllerSupported=false,eligibleWalls=0)))
        assertEquals(IvyPlayerHint.TrackingUnavailable,IvyPlayerHint.resolve(ok.copy(controllerSupported=false,trackingRunning=false,
            trackingStatus="Plane tracking failed: X")))
    }

    @Test fun erasingNeedsTrackingButNotALiveWallOrController() {
        val erase=ok.copy(planting=false,erasing=true,eligibleWalls=0,controllerSupported=false)
        assertNull(IvyPlayerHint.resolve(erase))
        assertEquals(IvyPlayerHint.TrackingStarting,IvyPlayerHint.resolve(erase.copy(trackingRunning=false,trackingStatus="PAUSED")))
    }

    @Test fun everyHintFitsTheSingleToolbarLine() {
        // 760 dp toolbar, 20 sp text: keep hints short enough to show without ellipsis.
        for(hint in IvyPlayerHint.values()) assertTrue("${hint.name}: ${hint.text.length}",hint.text.length<=66)
    }
}
