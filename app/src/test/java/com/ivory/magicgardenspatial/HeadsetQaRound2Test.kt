package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import org.junit.Assert.*
import org.junit.Test

/** Fixes from the headset QA round 2 of 2026-11-21. Values marked "headset" come from that log. */
class HeadsetQaRound2Test {
    // ---- P0-A: the wall of a stroke in progress is stable; minor refinements do not churn it while painting ----
    private fun wallMesh(id:String,halfWidth:Float=2.5f)=DetectedSurface(id,listOf(SurfacePoint(-halfWidth,0f,0f),SurfacePoint(halfWidth,0f,0f),
        SurfacePoint(halfWidth,2.4f,0f),SurfacePoint(-halfWidth,2.4f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
    private fun yaw(degrees:Float):PotRotation { val h=Math.toRadians(degrees.toDouble())/2;return PotRotation(0f,kotlin.math.sin(h).toFloat(),0f,kotlin.math.cos(h).toFloat()) }
    private val estimateA=IvyWall("w",wallMesh("w"),IvyWallPose(SurfacePoint(-1.50f,0.8f,-1.763f),yaw(5.4f)))
    /** Headset: the same 12-vertex wall, reported 400 ms later about 1.4 degrees and 0.10 m away. */
    private val estimateB=IvyWall("w",wallMesh("w"),IvyWallPose(SurfacePoint(-1.49f,0.8f,-1.867f),yaw(6.8f)))
    private fun ray(x:Float)=SurfaceRay(estimateA.pose.toStage(SurfacePoint(x,1.2f,0.5f)),estimateA.pose.directionToStage(SurfacePoint(0f,0f,-1f)))

    @Test fun headsetWallFlipFlopEndedStrokesAndIsNowAMinorRefinement() {
        // The existing stroke rule: such a flip is a pose jump (9 of 17 headset strokes ended this way).
        val lock=IvyLockedWall("w",estimateA.pose)
        assertEquals("pose_jump",lock.sample(estimateB,ray(0f)).reason)
        assertTrue(IvyWallSteadiness.minor(estimateA,estimateB));assertTrue(IvyWallSteadiness.minor(estimateB,estimateA))
        // While painting the known estimate is kept; outside painting every update is applied as before.
        assertTrue(IvyWallSteadiness.keep(painting=true,held=null,current=estimateA,next=estimateB))
        assertFalse(IvyWallSteadiness.keep(painting=false,held=null,current=estimateA,next=estimateB))
        assertFalse(IvyWallSteadiness.keep(painting=true,held=null,current=null,next=estimateB)) // A new wall is always added.
    }
    @Test fun realChangesAreAppliedExceptToTheWallOfTheStrokeInProgress() {
        val grown=estimateA.copy(local=wallMesh("w",halfWidth=3.2f))                              // more wall discovered
        val moved=estimateA.copy(pose=estimateA.pose.copy(position=SurfacePoint(-1.5f,0.8f,-2.4f))) // relocalisation
        val turned=estimateA.copy(pose=estimateA.pose.copy(rotation=yaw(12f)))
        val retriangulated=estimateA.copy(local=estimateA.local.copy(indices=listOf(0,1,3,1,2,3)))
        for(next in listOf(grown,moved,turned,retriangulated)) {
            assertFalse(IvyWallSteadiness.minor(estimateA,next))
            assertFalse(IvyWallSteadiness.keep(true,null,estimateA,next))
            assertFalse(IvyWallSteadiness.keep(true,"other",estimateA,next))
            assertTrue("held wall must not change",IvyWallSteadiness.keep(true,"w",estimateA,next))
        }
        // A stroke drawn on the kept estimate is one uninterrupted stroke.
        val drawing=IvyDrawing();drawing.enter()
        drawing.frame(mapOf("w" to estimateA),ray(0f),false,1_000);drawing.freshPress()
        for(i in 0..40) drawing.frame(mapOf("w" to estimateA),ray(i*0.01f),true,1_010L+i*11)
        assertNotNull(drawing.active);assertEquals(0L,drawing.endCount)
        // Without the fix the wall changed under the stroke: the same input ends it.
        drawing.frame(mapOf("w" to estimateB),ray(0.40f),true,1_500)
        assertEquals("plane_pose_jump",drawing.lastEnd)
    }
    /** "Tolerate brief ray misses (~150 ms)": the existing rule already bridges 350 ms; pinned here. */
    @Test fun aRayMissOf150MillisecondsDoesNotEndTheStroke() {
        assertTrue(IvyStabilization.MISS_GRACE_MS>=150L)
        val drawing=IvyDrawing();drawing.enter();val walls=mapOf("w" to estimateA)
        drawing.frame(walls,ray(0f),false,1_000);drawing.freshPress()
        for(i in 0..10) drawing.frame(walls,ray(i*0.01f),true,1_010L+i*11)
        val before=checkNotNull(drawing.active).points.size
        drawing.frame(walls,null,true,1_140);drawing.advance(walls,1_200);drawing.advance(walls,1_290) // 150 ms without a wall hit
        assertNotNull(drawing.active)
        drawing.frame(walls,ray(0.13f),true,1_295)
        assertNotNull(drawing.active);assertTrue(checkNotNull(drawing.active).points.size>before);assertEquals(0L,drawing.endCount)
    }

    // ---- P1-B (corrected in round 3): only the end of the process discards the session ----
    private class Memory:TimerRepository { var value:TimerSnapshot?=null
        override fun load()=value
        override fun save(snapshot:TimerSnapshot) { value=snapshot } }
    private fun ledger()=ProductivityRewards().also {
        assertTrue(it.accept(ProductivityRewardEvent.TaskCompleted("tutorial")))
        it.claimReward(com.ivory.magicgardenspatial.domain.progression.FixedTutorial.Pomodoro.id) }

    @Test fun processEndDiscardsARunningOrPausedSessionWithoutNourishment() {
        for(pause in listOf(false,true)) for(type in SessionType.values()) {
            val repo=Memory();val rewards=ledger();val before=rewards.state.value.bottle!!.energy;var now=1_000L
            val first=PomodoroSession(repo,MonotonicClock { now },PomodoroConfig.Default,rewards)
            first.select(type);first.start();now+=60_000;first.snapshot();if(pause) first.pause()
            assertEquals(if(pause) TimerPhase.Paused else TimerPhase.Running,repo.value!!.phase)
            now=5L // The next process: its clock is unrelated, and far more time passed than the session had left.
            val second=PomodoroSession(repo,MonotonicClock { now },PomodoroConfig.Default,rewards)
            assertEquals(initialTimerSnapshot(),second.snapshot());assertEquals(initialTimerSnapshot(),repo.value)
            now+=3_600_000;assertEquals(initialTimerSnapshot(),second.snapshot())
            assertEquals(before,rewards.state.value.bottle!!.energy)
        }
    }
    /** QA round 3 correction: while the process lives, time away (Home, minimised) counts; the session completes and nourishes once. */
    @Test fun whileTheProcessLivesTheSessionKeepsCountingAndCompletesOnce() {
        val repo=Memory();val rewards=ledger();val before=rewards.state.value.bottle!!.energy;var now=1_000L
        val session=PomodoroSession(repo,MonotonicClock { now },PomodoroConfig.Default,rewards)
        session.select(SessionType.ShortBreak);session.start();now+=60_000;session.snapshot()
        now+=120_000 // Two minutes away, process alive, nobody polled.
        assertEquals(TimerPhase.Running,session.snapshot().phase);assertEquals(2*60_000L,session.snapshot().remainingMillis)
        now+=3_600_000 // Away past the end.
        assertEquals(TimerPhase.Completed,session.snapshot().phase);assertEquals(before+1,rewards.state.value.bottle!!.energy)
        now+=3_600_000;session.snapshot();session.snapshot()
        assertEquals(before+1,rewards.state.value.bottle!!.energy)
        // A paused session stays paused while the process lives.
        session.reset();session.start();now+=10_000;val paused=session.pause();now+=3_600_000
        assertEquals(paused,session.snapshot())
        // Only the end of the process discards it.
        assertEquals(initialTimerSnapshot(),PomodoroSession(repo,MonotonicClock { 5L },PomodoroConfig.Default,rewards).snapshot())
        assertEquals(before+1,rewards.state.value.bottle!!.energy)
    }

    // ---- P1-C: any roughly horizontal plane supports a small plant ----
    private fun rect(id:String,label:String,x0:Float,x1:Float,z0:Float,z1:Float,y:Float,tiltDegrees:Float=0f,orientation:SurfaceOrientation=SurfaceOrientation.Up):DetectedSurface {
        val slope=kotlin.math.tan(Math.toRadians(tiltDegrees.toDouble())).toFloat();val zc=(z0+z1)/2
        fun p(x:Float,z:Float)=SurfacePoint(x,y+(z-zc)*slope,z)
        return DetectedSurface(id,listOf(p(x0,z0),p(x1,z0),p(x1,z1),p(x0,z1)),listOf(0,2,1,0,3,2),orientation,label)
    }
    private val floor=rect("floor","FLOOR",-3f,3f,-3f,3f,0.01f)
    private val sideboard=rect("sideboard","SOFA",-0.7f,0.7f,-1.4f,-0.7f,0.80f,tiltDegrees=3f) // not labelled TABLE, 3 degrees off level
    private val highShelf=rect("shelf","SCREEN",-2.6f,-1.8f,-0.9f,-0.5f,1.60f)
    private fun clock(x:Float,y:Float,z:Float)=SpatialObjectSnapshot(RoomGardenLayout.initial().clock.id,SpatialObjectType.TOMATO_CLOCK,PotTransform(PotVector(x,y,z)))
    private fun requests(vararg types:SpatialObjectType)=types.map { PlantRequest(it.name,CorePlantArrangement.fullFootprint(it),CorePlantArrangement.fullLateral(it)) }

    @Test fun anyRoughlyHorizontalPlaneIsARestPlaneWhateverItsLabel() {
        assertEquals(SurfaceKind.Other,sideboard.kind())
        for(surface in listOf(floor,sideboard,highShelf)) assertTrue(surface.id,FullPlantPlacement.rests(surface))
        assertFalse(FullPlantPlacement.rests(rect("ramp","TABLE",0f,1f,0f,1f,0.8f,tiltDegrees=8f)))
        assertFalse(FullPlantPlacement.rests(rect("ceiling","CEILING",0f,1f,0f,1f,2.6f,orientation=SurfaceOrientation.Down)))
        assertFalse(FullPlantPlacement.rests(wallMesh("wall")))
    }
    @Test fun firstPlacementPutsSmallPlantsOnThePlaneAtTableHeightAndTheMagicTreeOnTheFloor() {
        val plan=FullPlantPlacement.choose(listOf(floor,sideboard,highShelf),PlayerFrame(SurfacePoint(0f,1.23f,0f)),
            requests(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE))
        assertEquals("floor",plan.getValue("MAGIC_TREE").surfaceId)
        assertEquals("sideboard",plan.getValue("TOMATO_CLOCK").surfaceId);assertEquals("sideboard",plan.getValue("TODO_TREE").surfaceId)
        // A plane above table height is never chosen by the first placement, not even as a "floor".
        val onlyShelf=FullPlantPlacement.choose(listOf(floor.copy(vertices=floor.vertices.map { it.copy(x=it.x+20f) }),highShelf),
            PlayerFrame(SurfacePoint(-2.2f,1.23f,0.3f)),requests(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TOMATO_CLOCK))
        assertTrue(onlyShelf.values.none { it.surfaceId=="shelf" })
    }
    @Test fun releaseSnapsOntoTheSurfaceUnderTheReleasePointElseTheFloor() {
        val c=SurfacePlacementController().apply { tracking(true,"RUNNING") };val supports=listOf(floor,sideboard,highShelf)
        val footprint=SurfaceFixtures.footprint
        assertEquals("sideboard",c.snapReleased(clock(0f,1.3f,-1.0f),footprint,supports)!!.detectedPlaneId)
        val shelf=c.snapReleased(clock(-2.2f,1.9f,-0.7f),footprint,supports)!!       // the player's own choice: a high shelf is allowed
        assertEquals("shelf",shelf.detectedPlaneId);assertEquals(1.60f+0.15f,shelf.objectPose.transform.position.y,1e-3f)
        assertEquals("floor",c.snapReleased(clock(-2.2f,1.2f,-0.7f),footprint,supports)!!.detectedPlaneId) // released below the shelf
        assertEquals("floor",c.snapReleased(clock(1.5f,1.0f,1.5f),footprint,supports)!!.detectedPlaneId)
    }
}
