package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class IvyRetractionTest {
    @Test fun matureStrokeRetractsMonotonicallyFromDisplayedTip() {
        val clock=IvyStrokeAnimation(500)
        clock.advance(0,true);assertEquals(1f,clock.advance(500,true),0f)
        assertEquals(IvyStrokePhase.MATURE,clock.phase)
        assertTrue(clock.retract(1f,500,true));assertFalse(clock.retract(1f,501,true))
        var last=1f
        for(t in 500L..1700L step 20) { val p=clock.advance(t,true);assertTrue(p<=last);last=p }
        assertEquals(0f,last,0f);assertTrue(clock.finished)
        assertEquals(IvyStrokePhase.RETRACTING,clock.phase) // Resource owner acknowledges cleanup.
        clock.close();clock.close();assertEquals(IvyStrokePhase.REMOVED,clock.phase)
    }
    @Test fun growingStrokeUsesUploadedPrefixWithoutJumpOrForwardGrowth() {
        val clock=IvyStrokeAnimation(1000)
        clock.advance(0,true);clock.advance(600,true)
        assertTrue(clock.retract(.35f,600,true))
        assertEquals(.35f,clock.advance(600,true),0f)
        assertTrue(clock.advance(1000,true)<.35f)
        assertEquals(0f,clock.advance(1800,true),0f)
    }
    @Test fun hiddenAndBackwardTimeCannotAdvanceRetraction() {
        val clock=IvyStrokeAnimation(500)
        clock.retract(.8f,100,true);clock.advance(300,true)
        val p=clock.advance(300,false)
        assertEquals(p,clock.advance(5000,false),0f)
        assertEquals(p,clock.advance(5001,true),0f)
        assertEquals(p,clock.advance(4000,true),0f)
        assertTrue(clock.advance(5201,true)<p)
    }
    @Test fun frozenLeavesShrinkInReverseOrderAndMeetTheStemFront() {
        val start=10f
        assertEquals(1f,IvyStrokeAnimation.leafFactor(10f,start,0f),0f)
        assertTrue(IvyStrokeAnimation.leafFactor(9f,start,.2f)<IvyStrokeAnimation.leafFactor(1f,start,.2f))
        for(i in 0..100) {
            val phase=i/100f
            val front=start*(1f-((phase-.15f)/.85f).coerceIn(0f,1f))
            for(d in listOf(.1f,2f,5f,9.9f)) {
                val factor=IvyStrokeAnimation.leafFactor(d,start,phase)
                assertTrue(factor in 0f..1f)
                if(front<d-.0001f) assertEquals(0f,factor,.0001f)
            }
        }
        assertEquals(0f,IvyStrokeAnimation.leafFactor(0f,start,1f),0f)
    }
    private fun wall(id:String="w",z:Float=-2f)=IvyWall(id,DetectedSurface(id,
        listOf(SurfacePoint(-3f,-3f,0f),SurfacePoint(3f,-3f,0f),SurfacePoint(3f,3f,0f),SurfacePoint(-3f,3f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,z)))
    private fun path(id:Long,y:Float=0f,w:String="w")=IvyPath(id,w,listOf(SurfacePoint(-1f,y,0f),SurfacePoint(1f,y,0f)))
    private fun ray(x:Float=0f,y:Float=0f)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
    @Test fun overlapSelectsNearestThenNewestDeterministically() {
        val walls=mapOf("w" to wall())
        val paths=listOf(IvyEraseCandidate(path(1),2f),IvyEraseCandidate(path(2),2f))
        assertEquals(2L,IvyErasePicker.pick(ray(),walls,paths)!!.id)
        assertEquals(2L,IvyErasePicker.pick(ray(),walls,paths.reversed())!!.id)
        assertEquals(1L,IvyErasePicker.pick(ray(),walls,listOf(paths[0],IvyEraseCandidate(path(2,.02f),2f)))!!.id)
    }
    @Test fun unrevealedTailMissesAndFartherWallCannotBeSelectedThroughNearWall() {
        assertNull(IvyErasePicker.pick(ray(.8f),mapOf("w" to wall()),listOf(IvyEraseCandidate(path(1),.5f))))
        val walls=mapOf("w" to wall(),"far" to wall("far",-3f))
        assertNull(IvyErasePicker.pick(ray(),walls,listOf(IvyEraseCandidate(path(3,w="far"),2f))))
        assertNull(IvyErasePicker.pick(ray(4f),walls,listOf(IvyEraseCandidate(path(1),2f))))
    }
    @Test fun curvedStrokeUsesEveryVisibleSegment() {
        val path=IvyPath(4,"w",listOf(SurfacePoint(-1f,0f,0f),SurfacePoint(0f,1f,0f),SurfacePoint(1f,0f,0f)))
        assertEquals(4L,IvyErasePicker.pick(ray(0f,1f),mapOf("w" to wall()),listOf(IvyEraseCandidate(path,3f)))!!.id)
        assertNull(IvyErasePicker.pick(ray(),mapOf("w" to wall()),listOf(IvyEraseCandidate(path,3f))))
    }
    @Test fun freshDownOnlyAndForeignOrDuplicateCallbacksCannotRepeatErasing() {
        val press=IvyErasePress();press.enter(100)
        assertFalse(press.press(1,true,true,false,99,100))
        assertFalse(press.press(1,true,false,false,101,101))
        assertTrue(press.press(1,true,true,false,102,102))
        assertFalse(press.press(1,true,true,false,103,103))
        assertFalse(press.press(2,false,false,true,104,104))
        assertFalse(press.press(1,false,false,false,105,105))
        assertFalse(press.press(1,true,true,false,106,106))
        press.press(1,false,false,true,106,106)
        assertTrue(press.press(1,true,true,false,107,107))
        press.exit();assertFalse(press.press(1,true,true,false,108,108))
    }
    @Test fun staleOrFuturePressCannotErase() {
        val press=IvyErasePress();press.enter(0)
        assertFalse(press.press(1,true,true,false,0,1000))
        assertFalse(press.press(1,true,true,false,1001,1000))
        assertTrue(press.press(1,true,true,false,1000,1000))
    }
    @Test fun releasingStrokeImmediatelyRefundsBudgetWithoutReorderingSurvivors() {
        val ledger=IvyStrokeLifecycle()
        (1L..10).forEach { ledger.accept(it) }
        assertTrue(ledger.release(1));assertFalse(ledger.release(1))
        assertNull(ledger.evictionCandidate)
        assertNull(ledger.accept(11).evicted)
        assertEquals((2L..11).toList(),ledger.ids)
    }
    @Test fun matureLifecycleWaitsForFoliageAndEraseFeedbackKeepsTheAuthoredWallSide() {
        val clock=IvyStrokeAnimation(100)
        clock.advance(0,true,false);clock.advance(100,true,false)
        assertEquals(IvyStrokePhase.GROWING,clock.phase)
        clock.advance(101,true,true);assertEquals(IvyStrokePhase.MATURE,clock.phase)
        val outward=SurfacePoint(0f,0f,-1f)
        val p=path(1).copy(outwardNormal=outward)
        assertEquals(outward,IvyErasePicker.pick(ray(),mapOf("w" to wall()),listOf(IvyEraseCandidate(p,2f)))!!.outward)
    }
    @Test fun threeWayNearTieIsIndependentOfPathIterationOrder() {
        val a=IvyEraseCandidate(path(1,0f),2f)
        val b=IvyEraseCandidate(path(2,.0008f),2f)
        val c=IvyEraseCandidate(path(3,.0016f),2f)
        for(order in listOf(listOf(a,b,c),listOf(c,b,a),listOf(b,c,a),listOf(c,a,b))) {
            assertEquals(2L,IvyErasePicker.pick(ray(),mapOf("w" to wall()),order)!!.id)
        }
    }
    @Test fun curvedSourceArcRetreatNeverCutsPastTheShrinkingLeafAttachment() {
        val arc=listOf(0f,.02f,.09f,.15f,.20f)
        assertEquals(4,IvyStrokeAnimation.visibleRetractionRings(arc,.75f))
        assertEquals(4,IvyStrokeAnimation.visibleRetractionRings(arc,.60f))
        assertEquals(3,IvyStrokeAnimation.visibleRetractionRings(arc,.25f))
        assertEquals(0,IvyStrokeAnimation.visibleRetractionRings(arc,0f))
        var previous=arc.size
        for(i in 100 downTo 1) {
            val progress=i/100f
            val rings=IvyStrokeAnimation.visibleRetractionRings(arc,progress)
            assertTrue(rings<=previous);assertTrue(arc[rings-1]+.00001f>=arc.last()*progress)
            previous=rings
        }
    }
}
