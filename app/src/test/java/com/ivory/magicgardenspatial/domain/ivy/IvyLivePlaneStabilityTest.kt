package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

/**
 * MVP B5 (headset flicker): a detected wall keeps refining its mesh (about 2.5 updates per second) and can
 * swap its local axes. A committed stroke must stay visible without its leaves being removed and re-added.
 * The loop below is the stem renderer's per-tick decision with the worker recheck made explicit.
 */
class IvyLivePlaneStabilityTest {
    private val session="stage"
    private fun mesh(id:String,halfWidth:Float=2f,top:Float=3f)=DetectedSurface(id,listOf(SurfacePoint(-halfWidth,0f,0f),
        SurfacePoint(halfWidth,0f,0f),SurfacePoint(halfWidth,top,0f),SurfacePoint(-halfWidth,top,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
    private val commitWall=IvyWall("plane",mesh("plane"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val path=IvyPath(1,"plane",(0..50).map {SurfacePoint(it*.006f,1f,0f)},listOf(IvyRawSample(100,SurfacePoint(0f,1f,0f))),SurfacePoint(0f,0f,1f))
    private val saved=IvySavedStroke(path,1,commitWall,session)
    /** A live refinement: same physical wall, slightly different boundary. */
    private fun refined(step:Int)=commitWall.copy(local=mesh("plane",2f+.01f*(step%7),3f-.005f*(step%5)))
    /** The detected plane reports its local axes turned by 90 degrees; the pose compensates, the wall has not moved. */
    private fun swapped(wall:IvyWall):IvyWall {
        val h=0.70710677f
        return wall.copy(local=wall.local.copy(vertices=wall.local.vertices.map {SurfacePoint(-it.y,it.x,it.z)}),
            pose=IvyWallPose(wall.pose.position,PotRotation(0f,0f,-h,h)))
    }

    private class Stem(val geometry:IvyStemGeometry,wall:IvyWall) {
        val support=IvyStemSupport(geometry.source.path.planeId,wall.local)
        var shown=false;var leafAdds=0;var hides=0;var rechecks=0
        private var pending:Pair<DetectedSurface,IvyWall>?=null
        /** One render tick. [workerDone] delivers the recheck result of an earlier tick, as the coroutine does. */
        fun tick(walls:Map<String,IvyWall>,workerDone:Boolean=true) {
            if(workerDone) pending?.let {(mesh,wall) -> support.resolved(mesh,geometry.supportedBy(wall));pending=null}
            val wall=walls[support.wallId]
            support.changed(wall)?.let {mesh -> rechecks++;pending=mesh to checkNotNull(wall)}
            val visible=support.visible(true,wall)
            if(visible && !shown) leafAdds++
            if(!visible && shown) hides++
            shown=visible
        }
    }
    private fun stem()=Stem(checkNotNull(IvyStemGeometry.create(path,commitWall)),commitWall)
    private fun frames(live:IvyWall,stroke:IvySavedStroke=saved)=IvySpatialBinding.bind(stroke,mapOf(live.id to live),session,null,null)
        ?.let {mapOf(it.wall.id to it.wall)}.orEmpty()

    @Test fun committedStrokeStaysVisibleThroughLiveUpdatesAndAnAxisSwap() {
        val stem=stem()
        stem.tick(mapOf("plane" to commitWall))
        assertTrue(stem.shown);assertEquals(1,stem.leafAdds)
        // Commit: the saved record binds strictly, and the stem moves to that frozen frame without a recheck.
        val bound=checkNotNull(IvySpatialBinding.bind(saved,mapOf("plane" to commitWall),session,null,null))
        assertEquals("current-stage",bound.reference);assertEquals("ivy-restored-1",bound.wall.id)
        assertTrue(stem.support.rebind(bound.wall));assertTrue(stem.support.frozen)
        // 30 s of headset-like updates, then the axis swap that hid a stroke on the headset, then more updates.
        for(step in 1..200) {
            val live=when {step<80 -> refined(step);step<140 -> swapped(refined(step));else -> refined(step)}
            assertTrue(live.valid)
            stem.tick(mapOf(live.id to live)+frames(live),workerDone=step%3==0)
            assertTrue("hidden at update $step",stem.shown)
        }
        assertEquals(1,stem.leafAdds);assertEquals(0,stem.hides)
        assertEquals("a frozen frame is never rechecked against live geometry",0,stem.rechecks)
    }
    @Test fun newAndRestoredStrokesUseTheSameFrame() {
        // Restored: the path is already keyed to the frozen frame. New: rebound to the identical frame.
        val bound=checkNotNull(IvySpatialBinding.bind(saved,mapOf("plane" to commitWall),session,null,null))
        val restored=IvyStemSupport(bound.path.planeId,bound.wall.local)
        val fresh=IvyStemSupport(path.planeId,commitWall.local).also {assertTrue(it.rebind(bound.wall))}
        assertEquals(restored.wallId,fresh.wallId);assertEquals(restored.checked,fresh.checked)
        assertFalse(restored.frozen) // Nothing to rebind for a restored stem.
        // With a world anchor the frame pose comes from the anchor; the mesh is still the commit snapshot.
        val anchored=saved.copy(anchorId="00000000-0000-0000-0000-000000000001",anchorPose=commitWall.pose)
        val moved=IvyWallPose(SurfacePoint(0f,0f,-2f))
        val viaAnchor=checkNotNull(IvySpatialBinding.bind(anchored,mapOf("plane" to refined(3)),"another-stage",null,moved))
        assertEquals("world-anchor",viaAnchor.reference);assertEquals(bound.wall.local,viaAnchor.wall.local)
        assertTrue(fresh.rebind(viaAnchor.wall))
    }
    @Test fun strokeNotYetBoundKeepsItsVisibilityWhileRevalidating() {
        val stem=stem()
        stem.tick(mapOf("plane" to commitWall))
        for(step in 1..60) { // The worker result arrives only every third tick.
            stem.tick(mapOf("plane" to refined(step)),workerDone=step%3==0)
            assertTrue("hidden at update $step",stem.shown)
        }
        assertEquals(1,stem.leafAdds);assertEquals(0,stem.hides);assertTrue(stem.rechecks>20)
    }
    @Test fun validationStaysStrict() {
        // Live geometry that no longer supports an unbound stroke hides it once the recheck is done.
        val stem=stem()
        stem.tick(mapOf("plane" to commitWall))
        val shrunk=commitWall.copy(local=mesh("plane",halfWidth=0.1f))
        stem.tick(mapOf("plane" to shrunk),workerDone=false);assertTrue(stem.shown)
        stem.tick(mapOf("plane" to shrunk));assertFalse(stem.shown);assertEquals(1,stem.hides)
        // A swapped local frame does not support the old local points either: without the frozen frame it hides.
        val unbound=stem()
        unbound.tick(mapOf("plane" to commitWall))
        val turned=swapped(commitWall)
        unbound.tick(mapOf("plane" to turned),workerDone=false);unbound.tick(mapOf("plane" to turned))
        assertFalse(unbound.shown)
        // The saved record of a stroke the walls do not support is not bound: no frame is invented.
        assertNull(IvySpatialBinding.bind(saved,mapOf("plane" to shrunk),session,null,null))
        assertNull(IvySpatialBinding.bind(saved,emptyMap(),session,null,null))
        // A bound stroke whose wall disappears has no frame and is hidden; it returns with the wall.
        val bound=stem()
        bound.tick(mapOf("plane" to commitWall));assertTrue(bound.support.rebind(frames(commitWall).values.single()))
        bound.tick(emptyMap());assertFalse(bound.shown)
        bound.tick(mapOf("plane" to commitWall)+frames(commitWall));assertTrue(bound.shown)
        // A frame that is not the mesh the stroke was admitted on is refused.
        val other=frames(commitWall).values.single().let {it.copy(local=mesh(it.id,halfWidth=5f))}
        assertFalse(IvyStemSupport(path.planeId,commitWall.local).rebind(other))
        // Another wall's ID never satisfies the live check.
        assertFalse(checkNotNull(IvyStemGeometry.create(path,commitWall)).supportedBy(commitWall.copy(id="other",local=mesh("other"))))
    }
}
