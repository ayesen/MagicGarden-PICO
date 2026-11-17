package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class IvyLeafGrowthTest {
    private fun source(id:Long=1,normal:SurfacePoint=SurfacePoint(0f,0f,1f),length:Float=1.5f)=
        IvyStemSource(IvyPath(id,"wall",(0..(length/0.01f).toInt()).map { SurfacePoint(it*0.01f,0f,0f) }),normal)
    private fun rotate(q:com.ivory.magicgardenspatial.domain.model.PotRotation,p:SurfacePoint):SurfacePoint {
        val v=SurfacePoint(q.x,q.y,q.z);return p+v.cross(p)*(2*q.w)+v.cross(v.cross(p))*2f
    }
    @Test fun deterministicDistributionPreservesAuthorshipAndAlternatesSides() {
        val s=source();val before=s.path.copy()
        val plan=IvyLeafPlan.create(s)
        assertTrue(plan.size>6);assertEquals(plan,IvyLeafPlan.create(s));assertNotEquals(plan,IvyLeafPlan.create(source(2)))
        assertEquals(before,s.path);assertEquals(IvyGrowthOrigin.PlayerAuthored,s.origin)
        assertEquals(plan.indices.map { if(it%2==0) 1 else -1 },plan.map { it.side })
        plan.zipWithNext().forEach { (a,b)->assertTrue(b.distance-a.distance in 0.17999f..0.24001f) }
        assertTrue(plan.all { it.height in 0.14f..0.18f && it.assetIndex in 0..3 })
    }
    @Test fun proportionsAreMostlyPinkWithBothShapesAcrossStableStrokeSeeds() {
        val all=(1L..1000L).flatMap { IvyLeafPlan.create(source(it)) }
        val variegated=all.count { it.assetIndex%2==1 }.toFloat()/all.size
        assertTrue(variegated in 0.12f..0.18f)
        assertEquals(setOf(0,1,2,3),all.map { it.assetIndex }.toSet())
    }
    @Test fun orientationsFaceOutwardAndKeepCurledAssetsClearOnEitherWallSide() {
        for(n in listOf(SurfacePoint(0f,0f,1f),SurfacePoint(0f,0f,-1f),SurfacePoint(0f,1f,0f))) {
            IvyLeafPlan.create(source(normal=n)).forEach { leaf ->
                val q=leaf.rotation;assertEquals(1f,q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w,0.00001f)
                val y=rotate(q,SurfacePoint(0f,1f,0f));val z=rotate(q,SurfacePoint(0f,0f,1f))
                assertEquals(0.5f,y.dot(n),0.00001f);assertTrue(z.dot(n)>0.86f)
                val min=if(leaf.assetIndex<2) IvyLeafTuning.LONG_MIN_NORMAL_METERS else IvyLeafTuning.ROUND_MIN_NORMAL_METERS
                assertTrue(leaf.point.dot(n)+min*leaf.scale>=IvyLeafTuning.WALL_CLEARANCE_METERS-0.000001f)
                assertTrue(abs(y.dot(z))<0.00001f)
            }
        }
    }
    @Test fun shortValidPathsHaveALeafButInvalidPathsAndLargeGapsCannotGrow() {
        assertEquals(1,IvyLeafPlan.create(source(length=0.09f)).size)
        val tiny=source().copy(path=IvyPath(100,"wall",listOf(SurfacePoint(0f,0f,0f),SurfacePoint(.006f,0f,0f))))
        val leaf=IvyLeafPlan.create(tiny).single()
        assertEquals(.003f,leaf.distance,0.000001f)
        val s=source();assertTrue(IvyLeafPlan.create(s.copy(path=s.path.copy(points=listOf(SurfacePoint(0f,0f,0f),SurfacePoint(1f,0f,0f))))).isEmpty())
        assertTrue(IvyLeafPlan.create(s.copy(path=s.path.copy(points=listOf(SurfacePoint(Float.NaN,0f,0f))))).isEmpty())
    }
    @Test fun leafStartsAtRevealNotAtStrokeCompletionAndGrowsIn600ms() {
        val g=IvyLeafGrowth()
        assertEquals(0f,g.advance(0,true,false),0f);assertFalse(g.started)
        assertEquals(0.08f,g.advance(100,true,true),0.00001f)
        assertEquals(0.54f,g.advance(400,true,true),0.00001f)
        assertEquals(1f,g.advance(700,true,true),0f)
    }
    @Test fun veryLongStrokeHasContinuousAttachmentSpacingThroughItsTailWithoutALeafCap() {
        val s=source(length=12f);val plan=IvyLeafPlan.create(s)
        assertTrue(plan.size>50)
        assertTrue(plan.last().distance>11.7f)
        assertTrue(12f-plan.last().distance<=IvyLeafTuning.MAX_SPACING_METERS+IvyLeafTuning.TIP_MARGIN_METERS)
        plan.zipWithNext().forEach { (a,b)->assertTrue(b.distance-a.distance in 0.17999f..0.24001f) }
        assertSame(s.path,s.copy().path)
    }
    @Test fun attachmentPositionAndOrientationFollowCurvedPathAndWallPose() {
        val s=source().copy(path=IvyPath(2,"curved",(0..100).map { SurfacePoint(it*0.01f,0.02f*kotlin.math.sin(it*0.05f),0f) }))
        val plan=IvyLeafPlan.create(s)
        val pose=IvyWallPose(SurfacePoint(3f,2f,-4f),com.ivory.magicgardenspatial.domain.model.PotRotation(y=0.70710677f,w=0.70710677f))
        plan.forEach {
            val restored=pose.toLocal(pose.toStage(it.point))
            assertEquals(it.point.x,restored.x,0.00001f);assertEquals(it.point.y,restored.y,0.00001f)
            assertEquals(it.point.z,restored.z,0.00001f)
            assertTrue(kotlin.math.abs(it.point.y-0.02f*kotlin.math.sin(it.point.x*5f))<0.0001f)
        }
    }
    @Test fun trackingLossPausesAnimationAndCleanupStopsClock() {
        val g=IvyLeafGrowth();g.advance(0,true,true)
        val p=g.advance(100,true,true)
        assertEquals(p,g.advance(200,false,true),0f);assertEquals(p,g.advance(2000,true,true),0f)
        val resumed=g.advance(2100,true,true);assertTrue(resumed>p)
        g.close();g.close();assertEquals(resumed,g.advance(9000,true,true),0f)
    }
}
