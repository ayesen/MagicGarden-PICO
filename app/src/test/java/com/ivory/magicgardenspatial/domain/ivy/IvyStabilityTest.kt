package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class IvyStabilityTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-2f,-2f,0f),SurfacePoint(2f,-2f,0f),
        SurfacePoint(2f,2f,0f),SurfacePoint(-2f,2f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),
        IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val walls=mapOf(wall.id to wall)
    private fun ray(x:Float=0f,y:Float=0f)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
    private fun start()=IvyDrawing().apply { enter(); freshPress(); frame(walls,ray(),true,0) }

    @Test fun oneMissingFrameAndShortTrackingGapKeepSameHeldStroke() {
        val d=start(); val id=d.active!!.id
        d.frame(walls,ray(0.04f),true,33)
        d.frame(walls,null,true,66); assertNotNull(d.active); assertNull(d.cursor)
        d.frame(walls,ray(0.1f),true,99); assertEquals(id,d.active!!.id)
        d.frame(emptyMap(),null,true,120,tracking=false)
        d.frame(walls,ray(0.14f),true,160); assertEquals(id,d.active!!.id)
        assertEquals(4,d.active!!.rawSamples.size) // Misses/heartbeats are not raw points.
    }
    @Test fun largeGapDoesNotReconnectEvenWhenTriggerRemainsHeld() {
        val d=start(); d.frame(walls,ray(0.04f),true,33)
        d.frame(walls,null,true,66); d.advance(walls,450)
        assertNull(d.active)
        d.frame(walls,ray(0.08f),true,280); assertNull(d.active)
        d.frame(walls,null,false,300); d.freshPress(); d.frame(walls,ray(0.08f),true,330)
        assertNotNull(d.active)
    }
    @Test fun gapWithLargeSpatialJumpStopsImmediatelyOnReturn() {
        val d=start(); d.frame(walls,null,true,33)
        d.frame(walls,ray(0.3f),true,100)
        assertNull(d.active); assertEquals("gap_too_large",d.lastEnd)
    }
    @Test fun releaseDuringMissingHitFinishesImmediately() {
        val d=start(); d.frame(walls,ray(0.08f),true,33)
        d.frame(walls,null,true,66); d.frame(emptyMap(),null,false,67,tracking=false)
        assertNull(d.active); assertEquals("release",d.lastEnd); assertEquals(1,d.paths.size)
    }
    @Test fun fastContinuousMotionResamplesWithoutBreakingOrLongLag() {
        val d=start()
        for(i in 1..10) {
            // 16 cm per frame (~4.85 m/s): the old fixed 15 cm cutoff rejected frame one.
            d.frame(walls,ray(i*0.16f),true,i*33L)
            assertNotNull("Fast frame $i",d.active)
            if(i>3) assertTrue(i*0.16f-d.active!!.points.last().x<0.1f)
        }
        val p=d.active!!
        assertTrue(p.points.size>p.rawSamples.size)
        assertTrue(p.points.zipWithNext().all { (a,b) -> (b-a).length()<=IvyStabilization.RESAMPLE_SPACING_METERS+1e-5f })
    }
    @Test fun stationaryJitterKeepsRawEvidenceWithoutGrowingRibbon() {
        val d=start()
        repeat(200) { i -> d.frame(walls,ray(if(i%2==0) 0.001f else -0.001f),true,(i+1)*16L) }
        assertEquals(201,d.active!!.rawSamples.size)
        assertEquals(1,d.active!!.points.size)
        d.frame(walls,null,false,3300); assertTrue(d.paths.isEmpty())
    }
    @Test fun deliberateCornerIsKeptInsteadOfRoundedAway() {
        val d=start()
        d.frame(walls,ray(0.06f),true,33); d.frame(walls,ray(0.12f),true,66)
        d.frame(walls,ray(0.12f,0.06f),true,99)
        assertTrue(d.active!!.points.any { (it-SurfacePoint(0.12f,0f,0f)).length()<1e-5f })
    }
    @Test fun duplicateAndBackwardsPacketsDoNotChangeRawOrFilteredGeometry() {
        val d=start(); d.frame(walls,ray(0.06f),true,33); val before=d.active
        d.frame(walls,ray(0.1f),true,33); d.frame(walls,ray(0.12f),true,20)
        assertEquals(before,d.active)
        d.advance(walls,100); assertEquals(before,d.active)
    }
    @Test fun longSilentHoldCanResumeStationaryButCannotBridgeUnobservedMotion() {
        val d=start(); d.frame(walls,ray(0.03f),true,33); d.advance(walls,1000)
        assertNotNull(d.active)
        d.frame(walls,ray(0.035f),true,1100); assertNotNull(d.active)
        d.frame(walls,ray(0.15f),true,2000); assertNull(d.active); assertEquals("input_gap",d.lastEnd)
    }
    @Test fun largePlanePoseChangeCannotConnectThroughRefinement() {
        val d=start(); val changed=wall.copy(pose=wall.pose.copy(position=SurfacePoint(0.1f,0f,-2f)))
        d.frame(mapOf(wall.id to changed),ray(0.1f),true,33)
        assertNull(d.active); assertEquals("plane_pose_jump",d.lastEnd)
    }
    @Test fun reverseFacesPreserveExactlyTheSameFiniteTriangles() {
        assertEquals(wall.local.indices.size,wall.reverseTriangleIndices.size)
        wall.local.indices.chunked(3).zip(wall.reverseTriangleIndices.chunked(3)).forEach { (a,b) ->
            assertEquals(a.toSet(),b.toSet()); assertEquals(listOf(a[0],a[2],a[1]),b)
        }
    }
    @Test fun pointerOwnershipRejectsForeignHoverStalePacketsAndLateModeEvents() {
        val gate=IvyPointerGate(); gate.enter(100)
        assertEquals(IvyPointerDecision.Ignore,gate.accept(1,true,true,99,true))
        assertEquals(IvyPointerDecision.Begin,gate.accept(1,true,true,101,true))
        assertEquals(IvyPointerDecision.Ignore,gate.accept(2,false,false,105,true))
        assertEquals(1L,gate.owner)
        assertEquals(IvyPointerDecision.Miss,gate.accept(1,false,false,106,false,up=false))
        assertEquals(1L,gate.owner)
        assertEquals(IvyPointerDecision.Move,gate.accept(1,true,false,110,true))
        assertEquals(IvyPointerDecision.Ignore,gate.accept(1,true,false,110,true))
        assertEquals(IvyPointerDecision.Release,gate.accept(1,false,false,111,false)); assertNull(gate.owner)
        gate.exit(); gate.enter(200)
        assertEquals(IvyPointerDecision.Ignore,gate.accept(1,true,true,150,true))
    }
    @Test fun aBriefMissCannotBridgeAnActualTriangleHole() {
        val vertices=listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(-0.001f,-1f,0f),SurfacePoint(-0.001f,1f,0f),SurfacePoint(-1f,1f,0f),
            SurfacePoint(0.001f,-1f,0f),SurfacePoint(1f,-1f,0f),SurfacePoint(1f,1f,0f),SurfacePoint(0.001f,1f,0f))
        val hole=wall.copy(local=wall.local.copy(vertices=vertices,indices=listOf(0,1,2,0,2,3,4,5,6,4,6,7)))
        val map=mapOf(hole.id to hole)
        val d=IvyDrawing(); d.enter(); d.freshPress(); d.frame(map,ray(-0.05f),true,0)
        d.frame(map,null,true,33); d.frame(map,ray(0.05f),true,66)
        assertNull(d.active); assertEquals("surface_gap",d.lastEnd)
    }
}
