package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class IvyDrawingTest {
    private fun wall(id:String="wall",pose:IvyWallPose=IvyWallPose(SurfacePoint(0f,0f,-2f)))=IvyWall(id,
        DetectedSurface(id,listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(1f,-1f,0f),SurfacePoint(1f,1f,0f),SurfacePoint(-1f,1f,0f)),
            listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),pose)
    private val walls=mapOf("wall" to wall())
    private fun ray(x:Float=0f,y:Float=0f)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
    private fun start(d:IvyDrawing) { d.enter(); d.frame(walls,ray(),false,0); d.frame(walls,ray(),true,33) }

    @Test fun normalModeCannotDrawAndEntryRequiresFreshPress() {
        val d=IvyDrawing(); d.frame(walls,ray(),true,0)
        assertNull(d.cursor); assertNull(d.active)
        d.enter(); d.frame(walls,ray(),true,33); assertNull(d.active)
        d.frame(walls,ray(),false,66); d.frame(walls,ray(),true,99)
        assertNotNull(d.active); d.exit(); assertFalse(d.planting); assertNull(d.cursor)
    }
    @Test fun freshNativeDownCanArmAfterEntryWithoutPollingRelease() {
        val d=IvyDrawing(); d.enter(); d.freshPress(); d.frame(walls,ray(),true,0)
        assertNotNull(d.active)
    }
    @Test fun finiteTrianglesRejectOffWallAndNonWallSurfaces() {
        assertTrue(wall().valid)
        assertNull(wall().hit(ray(2f)))
        assertFalse(wall().copy(local=wall().local.copy(label="CABINET")).valid)
        assertFalse(wall().copy(local=wall().local.copy(orientation=SurfaceOrientation.Up)).valid)
        assertFalse(wall().copy(local=wall().local.copy(indices=listOf(0,0,0))).valid)
        val d=IvyDrawing(); d.enter(); d.frame(walls,ray(2f),false,0); assertNull(d.cursor)
    }
    @Test fun releaseCreatesIndependentImmutablePathsInWallLocalMeters() {
        val d=IvyDrawing(); start(d)
        d.frame(walls,ray(0.04f),true,66); d.frame(walls,ray(0.08f),true,99)
        d.frame(walls,ray(0.08f),false,132)
        val first=d.paths.single()
        assertEquals("wall",first.planeId); assertTrue(first.points.all { it.z==0f })
        d.frame(walls,ray(-0.2f),true,165); d.frame(walls,ray(-0.15f),true,198); d.frame(walls,ray(),false,231)
        assertEquals(2,d.paths.size); assertNotEquals(first.id,d.paths.last().id)
        assertEquals(first,d.paths.first())
    }
    @Test fun distanceTimeSamplingAndSmoothingSuppressJitter() {
        val d=IvyDrawing(); start(d)
        repeat(100) { d.frame(walls,ray(if(it%2==0) 0.001f else -0.001f),true,66L+it*33L) }
        assertEquals(1,d.active!!.points.size)
        d.frame(walls,ray(0.1f),true,3400)
        assertTrue(d.active!!.points.last().x<0.1f)
        val count=d.active!!.points.size
        d.frame(walls,ray(0.11f),true,3401); assertTrue(d.active!!.points.size<=count+1)
    }
    @Test fun sustainedWallExitStopsAndHeldTriggerCannotResumeUntilRelease() {
        val d=IvyDrawing(); start(d); d.frame(walls,ray(0.04f),true,66)
        d.frame(walls,ray(2f),true,99); assertNotNull(d.active)
        d.advance(walls,500); assertNull(d.active); assertEquals("ray_gap_timeout",d.lastEnd)
        d.frame(walls,ray(),true,330); assertNull(d.active)
        d.frame(walls,ray(),false,363); d.frame(walls,ray(),true,396); assertNotNull(d.active)
    }
    @Test fun trackingLossAndModeExitFinishWithoutDeletingPaths() {
        val d=IvyDrawing(); start(d); d.frame(walls,ray(0.04f),true,66)
        d.frame(walls,ray(),true,99,tracking=false)
        assertNotNull(d.active); d.advance(walls,500,tracking=false)
        assertEquals(1,d.paths.size); assertNull(d.active); assertNull(d.cursor)
        d.frame(walls,ray(),true,330); assertNull(d.active)
        d.exit(); d.enter(); assertEquals(1,d.paths.size)
    }
    @Test fun inputLossAndTeleportEndStroke() {
        val d=IvyDrawing(); start(d); d.frame(walls,null,true,66); assertNotNull(d.active)
        d.advance(walls,450); assertNull(d.active)
        d.frame(walls,ray(),false,280); d.frame(walls,ray(),true,313)
        d.frame(walls,ray(0.5f),true,346); assertEquals("input_jump",d.lastEnd); assertNull(d.active)
    }
    @Test fun crossingToAnotherWallOrRemovalStopsStroke() {
        val d=IvyDrawing(); start(d)
        val shifted=wall("other",IvyWallPose(SurfacePoint(3f,0f,-2f)))
        d.frame(walls+("other" to shifted),ray(3f),true,66)
        assertEquals("changed_wall",d.lastEnd); assertNull(d.active)
        d.frame(walls,ray(),false,99); d.frame(walls,ray(),true,132)
        d.frame(emptyMap(),ray(),true,165); assertNull(d.active)
    }
    @Test fun rotatedAnchorRoundTripAndRayHitUseCorrectAxes() {
        val pose=IvyWallPose(SurfacePoint(2f,0.7f,-3f),PotRotation(0.70710677f,0f,0f,0.70710677f))
        val local=DetectedSurface("xz",listOf(SurfacePoint(-1f,0f,-1f),SurfacePoint(1f,0f,-1f),
            SurfacePoint(1f,0f,1f),SurfacePoint(-1f,0f,1f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
        val w=IvyWall("xz",local,pose); assertTrue(w.valid)
        val p=SurfacePoint(0.2f,0f,0.3f)
        assertTrue((pose.toLocal(pose.toStage(p))-p).length()<1e-5f)
        val origin=pose.toStage(p+SurfacePoint(0f,2f,0f))
        val hit=w.hit(SurfaceRay(origin,pose.directionToStage(SurfacePoint(0f,-1f,0f))))!!
        assertTrue((p-hit.point).length()<1e-5f)
    }
    @Test fun exactCoverageRejectsEvenSubMillimeterHole() {
        val vertices=mutableListOf<SurfacePoint>(); val indices=mutableListOf<Int>()
        fun rect(a:Float,b:Float) {
            val n=vertices.size; vertices.addAll(listOf(SurfacePoint(a,-1f,0f),SurfacePoint(b,-1f,0f),SurfacePoint(b,1f,0f),SurfacePoint(a,1f,0f)))
            indices.addAll(listOf(n,n+1,n+2,n,n+2,n+3))
        }
        rect(-1f,-0.0002f); rect(0.0002f,1f)
        val w=IvyWall("hole",DetectedSurface("hole",vertices,indices,SurfaceOrientation.Vertical,"WALL"),wall().pose)
        assertTrue(w.contains(SurfacePoint(-0.01f,0f,0f)))
        assertFalse(w.covers(SurfacePoint(-0.01f,0f,0f),SurfacePoint(0.01f,0f,0f)))
    }
    @Test fun singlePointIsDiscardedAndStrokeCountIsBounded() {
        val d=IvyDrawing(); start(d); d.frame(walls,ray(),false,66); assertTrue(d.paths.isEmpty())
        var t=100L
        repeat(70) {
            d.frame(walls,ray(),true,t); d.frame(walls,ray(0.04f),true,t+33); d.frame(walls,ray(),false,t+66); t+=100
        }
        assertEquals(64,d.paths.size); assertNull(d.active)
    }
}
