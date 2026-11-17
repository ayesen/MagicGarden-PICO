package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class MainHudDragPolicyTest {
    private val half=PotVector(.384f,.384f,.384f)
    private val pose=PotVector(.1f,.2f,.25f)

    @Test fun titleColliderIsInFrontAndDoesNotOverlapEnterButton() {
        assertTrue(MainHudGrab.FrontZ-MainHudGrab.Depth/2>0f)
        assertTrue(MainHudGrab.centerY-MainHudGrab.heightMeters/2>MainHudGrab.buttonTopY)
        assertTrue(MainHudGrab.widthMeters<MainHudPlacement.WIDTH)
        assertTrue(MainHudGrab.centerY+MainHudGrab.heightMeters/2<MainHudPlacement.HEIGHT/2)
        assertTrue(MainHudGrab.FrontZ+MainHudGrab.Depth/2<MainHudPlacement.DEPTH*1.5f)
    }
    @Test fun uiButtonOrMissingTargetCannotBeginOrMoveHud() {
        val drag=MainHudDragPolicy()
        assertFalse(drag.start(false))
        assertNull(drag.move(pose,PotVector(.01f,0f,0f),half))
        assertFalse(drag.release())
        assertFalse(drag.suppressEnter)
    }
    @Test fun titleGrabAppliesThreeDimensionalDeltaToHudPose() {
        val drag=MainHudDragPolicy()
        assertTrue(drag.start(true))
        val moved=drag.move(pose,PotVector(-.03f,-.04f,-.05f),half)!!
        assertEquals(.07f,moved.x,.00001f)
        assertEquals(.16f,moved.y,.00001f)
        assertEquals(.20f,moved.z,.00001f)
        assertTrue(drag.suppressEnter)
    }
    @Test fun releaseStaysPutAndRejectsLateCallbacksUntilFreshGrab() {
        val drag=MainHudDragPolicy()
        drag.start(true)
        assertFalse(drag.start(true))
        val end=drag.move(pose,PotVector(-.01f,0f,0f),half)!!
        assertTrue(drag.release())
        assertFalse(drag.release())
        assertNull(drag.move(end,PotVector(.1f,0f,0f),half))
        assertTrue(drag.suppressEnter)
        drag.beginPress()
        assertFalse(drag.suppressEnter)
        assertTrue(drag.start(true))
    }
    @Test fun dragStaysWithinVolumeAndInvalidDeltaCannotUpdateTransform() {
        val drag=MainHudDragPolicy(); drag.start(true)
        val end=drag.move(pose,PotVector(99f,-99f,99f),half)!!
        assertEquals(end,MainHudPlacement.constrain(end,half))
        assertNull(drag.move(pose,PotVector(Float.NaN,0f,0f),half))
        assertNull(drag.move(pose,PotVector(Float.POSITIVE_INFINITY,0f,0f),half))
    }
    @Test fun duplicatePressDuringGrabCannotReenableEnterOnRelease() {
        val drag=MainHudDragPolicy(); drag.start(true)
        drag.beginPress()
        assertTrue(drag.suppressEnter)
        drag.release()
        assertTrue(drag.suppressEnter)
        drag.beginPress()
        assertFalse(drag.suppressEnter)
    }
}
