package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Fixes from the headset QA of 2026-11-21 (MVP Step B, round 1). Values marked "headset" come from that log. */
class HeadsetQaRound1Test {
    // ---- P0-3: a committed stroke never vanishes when its strict binding becomes unresolved ----
    private val session="stage"
    private fun wallMesh(id:String,halfWidth:Float=2f)=DetectedSurface(id,listOf(SurfacePoint(-halfWidth,0f,0f),SurfacePoint(halfWidth,0f,0f),
        SurfacePoint(halfWidth,3f,0f),SurfacePoint(-halfWidth,3f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
    private val commitWall=IvyWall("plane",wallMesh("plane"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private val path=IvyPath(7,"plane",(0..50).map { SurfacePoint(it*.006f,1f,0f) },listOf(IvyRawSample(100,SurfacePoint(0f,1f,0f))),SurfacePoint(0f,0f,1f))
    private val saved=IvySavedStroke(path,7,commitWall,session)

    @Test fun committedStrokeKeepsItsFrameWhileTheStrictBindingIsUnresolved() {
        val frames=IvySessionFrames();val support=IvyStemSupport(path.planeId,commitWall.local)
        /** One session tick as in `RoomIvySession.syncSaved`; returns whether the stem is visible. */
        fun tick(live:Map<String,IvyWall>,owned:Set<Long> = setOf(7L)):Boolean {
            val bound=listOfNotNull(IvySpatialBinding.bind(saved,live,session,null,null))
            frames.retain(owned);frames.bound(bound)
            val walls=live+frames.held(bound.map { it.path.id }.toSet()).values.associateBy { it.id }+bound.associate { it.wall.id to it.wall }
            frames.all()[7L]?.let { assertTrue(support.rebind(it)) }
            return support.visible(true,walls[support.wallId])
        }
        val revision=frames.revision
        frames.commit(path,commitWall);assertTrue(frames.revision!=revision)
        assertEquals("ivy-restored-7",frames.all().getValue(7L).id)
        assertTrue(tick(mapOf("plane" to commitWall)))
        // Headset: `bound=[12, 14]` became `bound=[]` after live wall updates; the strokes disappeared.
        val shrunk=commitWall.copy(local=wallMesh("plane",halfWidth=0.1f))
        assertNull(IvySpatialBinding.bind(saved,mapOf("plane" to shrunk),session,null,null))
        repeat(50) { assertTrue("hidden at tick $it",tick(mapOf("plane" to shrunk))) }
        assertEquals(setOf(7L),frames.held(emptySet()).keys)
        assertTrue(tick(emptyMap())) // The live plane is gone entirely: the frame is still held.
        // The binding recovers: the strict frame is used again and nothing is held.
        assertTrue(tick(mapOf("plane" to commitWall)));assertTrue(frames.held(setOf(7L)).isEmpty())
        // Retraction finished: the renderer no longer owns the stroke and the frame is forgotten.
        tick(mapOf("plane" to commitWall),owned=emptySet());assertTrue(frames.all().isEmpty())
    }
    @Test fun onlyStrokesCommittedInThisSessionAreHeld() {
        val frames=IvySessionFrames()
        val bound=checkNotNull(IvySpatialBinding.bind(saved,mapOf("plane" to commitWall),session,null,null))
        frames.bound(listOf(bound)) // A restored stroke was never committed here.
        assertTrue(frames.all().isEmpty());assertTrue(frames.held(emptySet()).isEmpty())
        frames.commit(path,commitWall);frames.clear();assertTrue(frames.all().isEmpty())
    }

    // ---- P0-2: the toolbar must be in front of the walls that are ray targets while planting ----
    @Test fun toolbarBehindARealWallIsPulledInFrontOfIt() {
        val head=SurfacePoint(0f,1.23f,0f)                       // headset: seated eye height
        val toolbar=SurfacePoint(-0.8f,1.19f,-1.65f)             // default toolbar centre
        val wall=IvyWall("w",wallMesh("w",halfWidth=2.5f),IvyWallPose(SurfacePoint(0f,0f,-1.2f))) // headset: wall about 1.2 m away
        val reach=FullUiReach.reachable(head,toolbar,listOf(wall),halfWidth=0.32f)
        assertTrue("in front of the wall: $reach",reach.z>-1.2f+0.10f)
        assertTrue((reach-head).length()>=FullUiReach.MIN_DISTANCE-1e-4f)
        // Same line from the head: the panel only comes closer.
        val a=toolbar-head;val b=reach-head
        assertEquals(0f,a.cross(b).length(),1e-4f);assertTrue(b.length()<a.length())
        // Every checked point of the panel is now nearer than the wall along its own ray.
        for(dx in listOf(-0.32f,0f,0.32f)) {
            val target=SurfacePoint(reach.x+dx,reach.y,reach.z);val d=target-head
            val hit=checkNotNull(wall.hit(SurfaceRay(head,d*(1f/d.length()))))
            assertTrue(hit.distance>d.length()+0.05f)
        }
        // A wall farther away than the panel, or no wall: nothing moves.
        val far=IvyWall("far",wallMesh("far",halfWidth=2.5f),IvyWallPose(SurfacePoint(0f,0f,-3f)))
        assertEquals(toolbar,FullUiReach.reachable(head,toolbar,listOf(far),0.32f))
        assertEquals(toolbar,FullUiReach.reachable(head,toolbar,emptyList(),0.32f))
        // A wall right in front of the face cannot push the panel into the head.
        val near=IvyWall("near",wallMesh("near",halfWidth=2.5f),IvyWallPose(SurfacePoint(0f,0f,-0.3f)))
        assertEquals(FullUiReach.MIN_DISTANCE,(FullUiReach.reachable(head,toolbar,listOf(near),0.32f)-head).length(),1e-3f)
    }

    // ---- P1-5: release snapping onto a real desk ----
    private fun rect(id:String,label:String,x0:Float,x1:Float,z0:Float,z1:Float,y:Float,tiltDegrees:Float=0f):DetectedSurface {
        val slope=kotlin.math.tan(Math.toRadians(tiltDegrees.toDouble())).toFloat();val zc=(z0+z1)/2
        fun p(x:Float,z:Float)=SurfacePoint(x,y+(z-zc)*slope,z)
        return DetectedSurface(id,listOf(p(x0,z0),p(x1,z0),p(x1,z1),p(x0,z1)),listOf(0,2,1,0,3,2),SurfaceOrientation.Up,label)
    }
    private val floor=rect("floor","FLOOR",-3f,1f,-1.0f,3f,0.01f)             // headset: no floor mesh under the desk
    private val desk=rect("desk","TABLE",-0.72f,0.69f,-1.38f,-0.69f,0.87f,tiltDegrees=2.8f) // headset: TABLE, 2.8 degrees off level
    private val footprint=SurfaceFixtures.footprint
    private fun clock(x:Float,y:Float,z:Float)=SpatialObjectSnapshot(RoomGardenLayout.initial().clock.id,SpatialObjectType.TOMATO_CLOCK,PotTransform(PotVector(x,y,z)))

    @Test fun deskReportedAFewDegreesOffLevelIsARestPlane() {
        assertEquals(SurfaceKind.Other,desk.kind()) // The strict policy that made the release ignore the desk.
        assertTrue(FullPlantPlacement.rests(desk));assertTrue(FullPlantPlacement.rests(floor))
        assertFalse(FullPlantPlacement.rests(rect("ramp","TABLE",0f,1f,0f,1f,0.8f,tiltDegrees=8f)))
        // Headset: a 0.4 m plane at 5.4 degrees is over the limit whatever its label.
        assertFalse(FullPlantPlacement.rests(rect("thing","UNKNOWN",0f,0.4f,0f,0.3f,0.88f,tiltDegrees=5.4f)))
        assertFalse(FullPlantPlacement.rests(rect("ceiling","CEILING",0f,1f,0f,1f,2.6f)))
        // The one-time placement uses the same rule: small plants start on this desk.
        val requests=listOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE).map {
            PlantRequest(it.name,CorePlantArrangement.fullFootprint(it),CorePlantArrangement.fullLateral(it)) }
        val plan=FullPlantPlacement.choose(listOf(floor,desk),PlayerFrame(SurfacePoint(0f,1.23f,0f)),requests)
        assertEquals(setOf("desk"),plan.values.map { it.surfaceId }.toSet())
    }
    @Test fun releaseDropsOntoTheDeskWhenAboveItOtherwiseOntoTheFloor() {
        val c=SurfacePlacementController().apply { tracking(true,"RUNNING") }
        val supports=listOf(floor,desk)
        // Above the desk.
        val onDesk=c.snapReleased(clock(0f,1.4f,-1.0f),footprint,supports)!!
        assertEquals("desk",onDesk.detectedPlaneId)
        assertEquals(0.87f+0.15f,onDesk.objectPose.transform.position.y,0.02f)
        // Headset release: 2 cm past the desk's back edge, where the floor mesh has a hole. It stayed floating.
        val edge=c.snapReleased(clock(-0.38f,1.0f,-1.40f),footprint,supports)!!
        assertEquals("desk",edge.detectedPlaneId)
        assertEquals(-0.38f,edge.objectPose.transform.position.x,1e-5f);assertEquals(-1.40f,edge.objectPose.transform.position.z,1e-5f)
        // Beside the desk, over the floor mesh.
        val onFloor=c.snapReleased(clock(-2f,1.2f,0.5f),footprint,supports)!!
        assertEquals("floor",onFloor.detectedPlaneId);assertEquals(0.01f+0.15f,onFloor.objectPose.transform.position.y,1e-3f)
        // Over neither mesh (floor hole away from the desk): the level of the detected floor.
        val hole=c.snapReleased(clock(2.5f,1.2f,-2.5f),footprint,supports)!!
        assertEquals("floor",hole.detectedPlaneId);assertEquals(0.01f+0.15f,hole.objectPose.transform.position.y,1e-3f)
        // No plane data at all (spatial access refused): the release position is kept.
        assertNull(c.snapReleased(clock(0f,1.4f,-1.0f),footprint,emptyList()))
    }
    // P1-4 (wall-clock continuation) was reverted by the user in QA round 2: see HeadsetQaRound2Test.
}
