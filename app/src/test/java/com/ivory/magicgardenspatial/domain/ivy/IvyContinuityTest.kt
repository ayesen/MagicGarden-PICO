package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class IvyContinuityTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-2f,-2f,0f),SurfacePoint(2f,-2f,0f),
        SurfacePoint(2f,2f,0f),SurfacePoint(-2f,2f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val walls=mapOf(wall.id to wall)
    private fun ray(x:Float=0f,y:Float=0f)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
    private fun start(ends:MutableList<IvyStrokeEnd> = mutableListOf())=IvyDrawing { ends.add(it) }.apply {
        enter(); freshPress(); frame(walls,ray(),true,0)
    }
    @Test fun firstMissAfterQuietHoldGetsEntireRecoveryWindow() {
        val d=start(); val id=d.active!!.id
        d.advance(walls,3000)
        d.frame(walls,null,true,3000)
        assertNotNull(d.active) // Old code immediately expired 180 ms from sample time zero.
        d.frame(walls,ray(0.06f),true,3200)
        assertEquals(id,d.active!!.id); assertEquals(2,d.active!!.rawSamples.size)
        assertTrue(d.active!!.points.size>2)
    }
    @Test fun missGraceExpiresFromFirstMissAndCannotBeExtendedByRepeatedMisses() {
        val ends=mutableListOf<IvyStrokeEnd>(); val d=start(ends)
        d.frame(walls,null,true,3000); d.frame(walls,null,true,3300)
        assertNotNull(d.active); d.advance(walls,3351)
        assertNull(d.active); assertEquals(351L,ends.single().missDurationMs)
        assertEquals(IvyEndCategory.MissingWallHit,ends.single().category)
        d.frame(walls,ray(0.1f),true,3400); assertNull(d.active)
    }
    @Test fun sparseSamplesAtFourHundredMillisecondsInterpolateOnSameFiniteWall() {
        val d=start(); val id=d.active!!.id
        for(i in 1..4) { d.frame(walls,ray(i*0.2f),true,i*400L); assertEquals(id,d.active!!.id) }
        assertEquals(5,d.active!!.rawSamples.size)
        assertTrue(d.active!!.points.size>100)
        assertTrue(d.active!!.points.zipWithNext().all { (a,b) -> (b-a).length()<=0.00601f })
        assertEquals(4,d.interpolationRecoveries)
    }
    @Test fun fastSampleUsesBoundedTriangleCoveredInterpolationAndKeepsRawEvidence() {
        val d=start(); d.frame(walls,ray(0.2f),true,25)
        assertNotNull(d.active); assertEquals(1,d.interpolationRecoveries)
        assertEquals(listOf(0f,0.2f),d.active!!.rawSamples.map { it.point.x })
        assertTrue(d.active!!.points.last().x>0.15f)
        assertTrue(d.active!!.points.zipWithNext().all { (a,b) -> (b-a).length()<=0.00601f })
        d.frame(walls,ray(0.6f),true,50)
        assertEquals(IvyEndCategory.ExcessiveDistance,d.lastTermination!!.category)
    }
    @Test fun longUnobservedMotionAndLargeRecoveryDistancesStayDisconnected() {
        val d=start(); d.frame(walls,ray(0.08f),true,700)
        assertEquals(IvyEndCategory.InputGap,d.lastTermination!!.category)
        val other=start(); other.frame(walls,null,true,100)
        other.frame(walls,ray(0.3f),true,200)
        assertEquals("gap_too_large",other.lastEnd)
    }
    @Test fun trackingRecoveryKeepsSameHoldButKnownLongTrackingLossTerminates() {
        val d=start(); val id=d.active!!.id
        d.frame(emptyMap(),null,true,100,tracking=false)
        d.frame(walls,ray(0.1f),true,350)
        assertEquals(id,d.active!!.id)
        d.frame(emptyMap(),null,true,400,tracking=false); d.advance(emptyMap(),751,tracking=false)
        assertEquals(IvyEndCategory.TrackingTimeout,d.lastTermination!!.category)
    }
    @Test fun realUpEndsImmediatelyEvenDuringMissAndNewDownCreatesIndependentPath() {
        val ends=mutableListOf<IvyStrokeEnd>(); val d=start(ends)
        d.frame(walls,ray(0.08f),true,33); d.frame(walls,null,true,66)
        d.frame(emptyMap(),null,false,70,tracking=false)
        assertEquals(IvyEndCategory.TriggerRelease,ends.single().category)
        assertNull(d.active)
        d.freshPress(); d.frame(walls,ray(0.1f),true,80)
        assertNotEquals(ends.single().id,d.active!!.id)
    }
    @Test fun genuineUpSharingMoveTimestampIsAcceptedOnceButOlderOrForeignUpIsRejected() {
        val gate=IvyPointerGate(); gate.enter(100)
        assertEquals(IvyPointerDecision.Begin,gate.accept(7,true,true,101,true))
        assertEquals(IvyPointerDecision.Move,gate.accept(7,true,false,110,true))
        assertEquals(IvyPointerDecision.Ignore,gate.accept(9,false,false,110,false,up=true))
        assertEquals(IvyPointerDecision.Ignore,gate.accept(7,false,false,109,false,up=true))
        assertEquals(IvyPointerDecision.Release,gate.accept(7,false,false,110,false,up=true))
        assertNull(gate.owner)
        assertEquals(IvyPointerDecision.Ignore,gate.accept(7,false,false,110,false,up=true))
    }
    @Test fun differentWallCoordinateInvalidationAndModeExitEachEmitExactlyOneReason() {
        val ends=mutableListOf<IvyStrokeEnd>(); val d=start(ends)
        val other=wall.copy(id="other",local=wall.local.copy(id="other"),pose=IvyWallPose(SurfacePoint(3f,0f,-2f)))
        d.frame(walls+(other.id to other),ray(3f),true,33,targetPlaneId=other.id)
        assertEquals(IvyEndCategory.PlaneChanged,ends.last().category)
        assertEquals("other",ends.last().targetPlaneId)
        d.freshPress(); d.frame(walls,ray(),true,66)
        d.frame(walls,ray(Float.NaN),true,99)
        assertEquals(IvyEndCategory.GeometryInvalid,ends.last().category)
        d.freshPress(); d.frame(walls,ray(),true,132); d.exit(150); d.exit(160)
        assertEquals(3,ends.size); assertEquals(IvyEndCategory.ModeExit,ends.last().category)
        assertEquals(150L,ends.last().timeMs)
    }
    @Test fun observerCapturesFastAndSlowCadenceSeparatelyWithoutInventedRawSamples() {
        fun run(step:Float,dt:Long):IvyStrokeEnd {
            val ends=mutableListOf<IvyStrokeEnd>(); val d=start(ends)
            repeat(4) { i -> d.frame(walls,ray((i+1)*step),true,(i+1)*dt) }
            d.frame(walls,null,false,dt*5)
            return ends.single()
        }
        val slow=run(0.015f,33); val fast=run(0.2f,25)
        assertEquals(IvyEndCategory.TriggerRelease,slow.category); assertEquals(slow.category,fast.category)
        assertTrue(slow.maxSampleSpeed<0.5f); assertEquals(8f,fast.maxSampleSpeed,0.001f)
        assertEquals(5,fast.rawCount); assertEquals(5,slow.rawCount)
    }
}
