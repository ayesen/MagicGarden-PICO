package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import org.junit.Assert.*
import org.junit.Test

class IvyLockedWallTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(1f,-1f,0f),
        SurfacePoint(1f,1f,0f),SurfacePoint(-1f,1f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val lock=IvyLockedWall(wall.id,wall.pose)
    private fun ray(x:Float=0f,y:Float=0f)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
    @Test fun sharedTriangleSeamAndOuterBoundaryStaySupported() {
        for(p in listOf(0f to 0f,0.5f to 0.5f,1f to 0f,1.00002f to 0f)) {
            val hit=lock.sample(wall,ray(p.first,p.second))
            assertNotNull(hit.point); assertTrue(wall.contains(hit.point!!))
        }
        assertNull(lock.sample(wall,ray(1.0001f)).point)
    }
    @Test fun holesAreNotExpandedOrBridgedByTolerance() {
        val v=listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(-0.0002f,-1f,0f),SurfacePoint(-0.0002f,1f,0f),SurfacePoint(-1f,1f,0f),
            SurfacePoint(0.0002f,-1f,0f),SurfacePoint(1f,-1f,0f),SurfacePoint(1f,1f,0f),SurfacePoint(0.0002f,1f,0f))
        val hole=wall.copy(local=wall.local.copy(vertices=v,indices=listOf(0,1,2,0,2,3,4,5,6,4,6,7)))
        assertNull(lock.sample(hole,ray()).point)
        val a=lock.sample(hole,ray(-0.001f)).point!!; val b=lock.sample(hole,ray(0.001f)).point!!
        assertFalse(hole.covers(a,b))
    }
    @Test fun differentWallsInvalidGeometryAndPoseJumpsAreRejected() {
        assertEquals("different_wall",lock.sample(wall.copy(id="other"),ray()).reason)
        assertEquals("invalid_wall",lock.sample(wall.copy(local=wall.local.copy(label="DOOR")),ray()).reason)
        assertEquals("pose_jump",lock.sample(wall.copy(pose=IvyWallPose(SurfacePoint(0.02f,0f,-2f))),ray()).reason)
        val refinement=wall.copy(pose=IvyWallPose(SurfacePoint(0.002f,0f,-2f)))
        val p=lock.sample(refinement,ray()).point!!
        assertEquals(0f,refinement.pose.toStage(p).x,0.000001f)
    }
    @Test fun parallelBehindAndNonfiniteRaysAreRejected() {
        assertEquals("parallel_ray",lock.sample(wall,ray().copy(direction=SurfacePoint(1f,0f,0f))).reason)
        assertEquals("ray_range",lock.sample(wall,ray().copy(direction=SurfacePoint(0f,0f,1f))).reason)
        assertEquals("invalid_ray",lock.sample(wall,ray(Float.NaN)).reason)
    }
    @Test fun rotatedRawXzGeometryUsesLatestAnchorSpaceWithoutDoubleTransform() {
        val rotated=wall.copy(local=wall.local.copy(vertices=wall.local.vertices.map { SurfacePoint(it.x,0f,it.y) }),
            pose=IvyWallPose(SurfacePoint(0f,0.5f,-2f),PotRotation(x=0.70710677f,w=0.70710677f)))
        val p=IvyLockedWall(rotated.id,rotated.pose).sample(rotated,ray(0.2f,0.7f)).point!!
        val stage=rotated.pose.toStage(p)
        assertEquals(0.2f,stage.x,0.00001f); assertEquals(0.7f,stage.y,0.00001f); assertEquals(-2f,stage.z,0.00001f)
    }
    @Test fun fastLockedSamplesShortDropoutAndGenuineUpKeepExistingSafetyRules() {
        val d=IvyDrawing(); val walls=mapOf(wall.id to wall)
        d.enter(); d.freshPress(); d.frame(walls,ray(),true,0)
        val id=d.active!!.id
        fun frame(x:Float,time:Long) {
            val p=lock.sample(wall,ray(x)).point!!
            val validated=SurfaceRay(wall.pose.toStage(p+wall.normal*0.03f),wall.pose.directionToStage(wall.normal*(-1f)))
            d.frame(walls,validated,true,time,targetPlaneId=wall.id)
        }
        frame(0.2f,25); d.frame(walls,null,true,50); frame(0.3f,150)
        assertEquals(id,d.active!!.id)
        d.frame(walls,null,false,160); assertNull(d.active); assertEquals("release",d.lastEnd)
        assertEquals(3,d.paths.single().rawSamples.size)
    }
    @Test fun recordedDepthDriftShowsWhyLegacySyntheticRayFailsWithoutChangingTheControllerRay() {
        // Signed distances recorded by IVY_DIAG_HIT. These are controlled replay inputs, not invented SDK pose data.
        val depths=listOf(-0.03242215f,-0.032878015f,-0.04507028f,-0.030422071f,-0.042213928f,-0.04274207f,-0.030642107f,-0.031854227f)
        var legacy=0; var locked=0
        for(depth in depths) {
            val reported=SurfacePoint(0f,0f,depth)
            val oldRay=SurfaceRay(wall.pose.toStage(reported+wall.normal*0.03f),wall.pose.directionToStage(wall.normal*(-1f)))
            if(wall.hit(oldRay)!=null) legacy++
            if(lock.sample(wall,ray()).point!=null) locked++
        }
        assertEquals(0,legacy); assertEquals(8,locked)
    }
}
