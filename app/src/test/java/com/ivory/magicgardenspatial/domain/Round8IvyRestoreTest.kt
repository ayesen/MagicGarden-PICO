package com.ivory.magicgardenspatial.domain

import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Round 8 (2026-12-05): a room Ivy stroke found again through its world anchor is compared with the wall as the
 * headset detects it in the new session. On the headset the exact rule (1 mm, 1.15 degrees) left every restored
 * stroke unresolved. The stroke must still lie on exactly one detected wall.
 */
class Round8IvyRestoreTest {
    private fun mesh(id:String,halfWidth:Float=2f,top:Float=3f)=DetectedSurface(id,listOf(SurfacePoint(-halfWidth,0f,0f),
        SurfacePoint(halfWidth,0f,0f),SurfacePoint(halfWidth,top,0f),SurfacePoint(-halfWidth,top,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
    private val drawnOn=IvyWall("plane",mesh("plane"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val path=IvyPath(1,"plane",(0..50).map {SurfacePoint(it*.006f,1f,0f)},listOf(IvyRawSample(100,SurfacePoint(0f,1f,0f))),SurfacePoint(0f,0f,1f))
    private val saved=IvySavedStroke(path,1,drawnOn,"then",anchorId="00000000-0000-0000-0000-000000000001",anchorPose=drawnOn.pose)
    private fun yaw(deg:Float)=Math.toRadians(deg.toDouble()).let {PotRotation(0f,sin(it/2).toFloat(),0f,cos(it/2).toFloat())}
    /** The same wall as the headset detects it now: another plane ID, pushed [off] metres along its normal, tilted. */
    private fun detected(off:Float=0f,tiltDeg:Float=0f,id:String="now",halfWidth:Float=2.3f)=
        IvyWall(id,mesh(id,halfWidth,2.8f),IvyWallPose(SurfacePoint(0f,0f,-2f+off),yaw(tiltDeg)))
    private fun bind(vararg walls:IvyWall,anchor:IvyWallPose?=drawnOn.pose)=
        IvySpatialBinding.bind(saved,walls.associateBy {it.id},"now",null,anchor)

    @Test fun aStrokeFoundThroughItsAnchorBindsToTheWallAsItIsDetectedNow() {
        assertEquals("world-anchor",checkNotNull(bind(detected())).reference)
        for((off,tilt) in listOf(0.02f to 0f,-0.03f to 0f,0f to 3f,0.02f to -2f,-0.015f to 2.5f))
            assertNotNull("off=$off tilt=$tilt",bind(detected(off,tilt)))
        // The stroke is shown where its anchor puts it, on its own saved mesh: nothing of the saved stroke changes.
        val bound=checkNotNull(bind(detected(0.02f,2f)))
        assertEquals(drawnOn.pose,bound.wall.pose);assertEquals(drawnOn.local.vertices,bound.wall.local.vertices);assertEquals(path.points,bound.path.points)
    }
    @Test fun tooFarTooTiltedOffTheWallOrOnTwoWallsStaysUnresolved() {
        assertNull("8 cm from the surface",bind(detected(0.08f)))
        assertNull("8 degrees",bind(detected(0f,8f)))
        assertNull("the wall is not detected that far yet",bind(detected(halfWidth=0.2f)))
        assertNull("two walls fit: ambiguous",bind(detected(0.01f,id="a"),detected(-0.02f,id="b")))
        assertNull("no wall",bind())
        assertNull("the anchor is not loaded and this is another session",bind(detected(),anchor=null))
        // A wall across the room, facing the same way, is not this stroke's wall.
        assertNull(bind(IvyWall("far",mesh("far"),IvyWallPose(SurfacePoint(0f,0f,2f)))))
    }
    @Test fun withoutAnAnchorTheRuleIsExactAsBefore() {
        val plain=IvySavedStroke(path,1,drawnOn,"then")
        assertNotNull(IvySpatialBinding.bind(plain,mapOf("plane" to drawnOn),"then",null,null))
        val shifted=drawnOn.copy(pose=IvyWallPose(SurfacePoint(0f,0f,-1.995f)))
        assertNull("5 mm, same session, no anchor",IvySpatialBinding.bind(plain,mapOf("plane" to shifted),"then",null,null))
    }
    @Test fun anUnresolvedStrokeSaysHowItFitsEachWall() {
        val fits=IvySpatialBinding.explain(saved,mapOf("now" to detected(0.08f,1f),"far" to IvyWall("far",mesh("far"),IvyWallPose(SurfacePoint(0f,0f,2f)))),drawnOn.pose)
        assertEquals("now",fits.first().wall);assertEquals(0.08f,fits.first().offPlaneM,0.01f);assertFalse(fits.first().ok)
        assertEquals(51,fits.first().points);assertEquals(51,fits.first().pointsOver)
        assertTrue(IvySpatialBinding.explain(saved,emptyMap(),null).isEmpty())
    }
}
