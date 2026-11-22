package com.ivory.magicgardenspatial.domain.surface

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** MVP B1/B2: default Full Space placement of the core plants, release snapping and the one-time receipt. */
class FullPlantPlacementTest {
    private fun rect(id:String,label:String,x0:Float,x1:Float,z0:Float,z1:Float,y:Float)=DetectedSurface(id,listOf(
        SurfacePoint(x0,y,z0),SurfacePoint(x1,y,z0),SurfacePoint(x1,y,z1),SurfacePoint(x0,y,z1)),listOf(0,2,1,0,3,2),SurfaceOrientation.Up,label)
    private val floor=rect("floor","FLOOR",-3f,3f,-4f,3f,0f)
    private val desk=rect("desk","TABLE",-0.8f,0.8f,-1.3f,-0.5f,0.74f)
    private val seated=PlayerFrame(SurfacePoint(0f,1.25f,0f))
    private val types=listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE)
    private val requests=types.map { PlantRequest(it.name,CorePlantArrangement.fullFootprint(it),CorePlantArrangement.fullLateral(it)) }
    private fun bottom(rest:PlantRest,type:SpatialObjectType)=rest.position.y+CorePlantArrangement.fullFootprint(type).min.y

    @Test fun smallPlantsUseTheTableInFrontAndTheTallTreeUsesTheFloor() {
        val plan=FullPlantPlacement.choose(listOf(floor,desk),seated,requests)
        assertEquals(types.map { it.name }.toSet(),plan.keys)
        for(type in listOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE)) {
            val rest=plan.getValue(type.name)
            assertTrue(rest.table);assertEquals("desk",rest.surfaceId)
            assertEquals(0.74f,bottom(rest,type),1e-4f) // The pot stands on the table top, not above or inside it.
            assertTrue(SurfaceGeometry.fits(desk,SurfacePoint(rest.position.x,0.74f,rest.position.z),CorePlantArrangement.fullFootprint(type)))
        }
        // A 1.05 m tree on a 0.74 m desk would stand above the eyes of a seated player.
        val tree=plan.getValue(SpatialObjectType.MAGIC_TREE.name)
        assertFalse(tree.table);assertEquals("floor",tree.surfaceId);assertEquals(0f,bottom(tree,SpatialObjectType.MAGIC_TREE),1e-4f)
        // In front of the player and not overlapping each other.
        assertTrue(plan.values.all { it.position.z<-0.4f && it.position.z>-2.1f && kotlin.math.abs(it.position.x)<1.3f })
        val spots=plan.values.map { it.position }
        for(a in spots) for(b in spots) if(a!==b) assertTrue(kotlin.math.abs(a.x-b.x)>0.2f || kotlin.math.abs(a.z-b.z)>0.2f)
    }
    @Test fun tallTreePrefersTheFloorEvenWhenALowTableWouldKeepItBelowTheEyes() {
        val standing=PlayerFrame(SurfacePoint(0f,1.7f,0f))
        val coffee=rect("coffee","TABLE",-0.9f,0.9f,-1.6f,-0.5f,0.40f)
        val plan=FullPlantPlacement.choose(listOf(floor,coffee),standing,requests)
        assertEquals("floor",plan.getValue(SpatialObjectType.MAGIC_TREE.name).surfaceId)
        assertEquals("coffee",plan.getValue(SpatialObjectType.TODO_TREE.name).surfaceId)
        // Only a low table and no floor mesh at all: the tree still rests on a surface.
        assertEquals("coffee",FullPlantPlacement.choose(listOf(coffee),standing,requests).getValue(SpatialObjectType.MAGIC_TREE.name).surfaceId)
    }
    @Test fun withoutATableEveryPlantStandsOnTheFloor() {
        val plan=FullPlantPlacement.choose(listOf(floor),seated,requests)
        assertEquals(3,plan.size)
        for(type in types) { assertEquals("floor",plan.getValue(type.name).surfaceId);assertEquals(0f,bottom(plan.getValue(type.name),type),1e-4f) }
    }
    @Test fun tableHeightPlaneWithoutATableLabelCountsAsATableAndPlacementFollowsTheView() {
        val right=PlayerFrame(SurfacePoint(0f,1.6f,0f),SurfacePoint(1f,-0.3f,0f)) // Looking along +X, slightly down.
        val shelf=rect("shelf","UNKNOWN",0.5f,1.3f,-0.8f,0.8f,0.8f)
        val plan=FullPlantPlacement.choose(listOf(floor,shelf),right,requests)
        assertEquals("shelf",plan.getValue(SpatialObjectType.TODO_TREE.name).surfaceId)
        assertTrue(plan.values.all { it.position.x>0.4f }) // In front means along the player's view, not along -Z.
        // A surface behind the player is never chosen.
        val behind=rect("behind","TABLE",-0.8f,0.8f,0.5f,1.3f,0.74f)
        assertTrue(FullPlantPlacement.choose(listOf(floor,behind),seated,requests).values.none { it.surfaceId=="behind" })
    }
    @Test fun noSupportPlaneMeansNoSurfacePlacementAndWallsOrCeilingsNeverCount() {
        assertTrue(FullPlantPlacement.choose(emptyList(),seated,requests).isEmpty())
        val ceiling=rect("ceiling","CEILING",-3f,3f,-3f,3f,2.6f)
        assertTrue(FullPlantPlacement.choose(listOf(ceiling,SurfaceFixtures.wall()),seated,requests).isEmpty())
    }
    @Test fun floorWithNoFreeMeshInFrontStillPutsPlantsAtFloorLevel() {
        val patch=rect("patch","FLOOR",-3f,-2.5f,2f,2.5f,0.02f) // Detected floor, but only behind the player.
        val plan=FullPlantPlacement.choose(listOf(patch),seated,requests)
        assertEquals(3,plan.size)
        for(type in types) { assertNull(plan.getValue(type.name).surfaceId);assertEquals(0.02f,bottom(plan.getValue(type.name),type),1e-4f) }
    }
    @Test fun comfortPoseIsInFrontBelowTheEyesAndNotOnTheAssumedFloor() {
        for(frame in listOf(seated,PlayerFrame(SurfacePoint(2f,1.7f,-1f),SurfacePoint(0f,0f,1f)))) for(request in requests) {
            val p=FullPlantPlacement.comfort(frame,request)
            val low=p.y+request.footprint.min.y;val top=p.y+request.footprint.max.y
            assertTrue(top<=frame.head.y-FullPlantPlacement.COMFORT_TOP_BELOW_EYE+1e-4f)
            assertTrue("bottom $low",low>0.05f) // Not on the Stage-local floor assumption.
            val forward=(p.x-frame.head.x)*frame.ahead.x+(p.z-frame.head.z)*frame.ahead.z
            assertEquals(FullPlantPlacement.COMFORT_FORWARD,forward,1e-4f)
        }
    }
    @Test fun releaseSnapsDownOntoThePlaneBelowFromAnyHeight() {
        val footprint=SurfaceFixtures.footprint
        val plant=SpatialObjectSnapshot(RoomGardenLayout.initial().clock.id,SpatialObjectType.TOMATO_CLOCK,PotTransform(PotVector(0f,1.4f,-0.9f)))
        val c=SurfacePlacementController().apply { tracking(true,"RUNNING") }
        val onDesk=c.snapReleased(plant,footprint,listOf(floor,desk))!!
        assertEquals("desk",onDesk.detectedPlaneId);assertEquals(0.74f+0.15f,onDesk.objectPose.transform.position.y,1e-4f)
        // Beside the desk: all the way down to the floor.
        val onFloor=c.snapReleased(plant.copy(transform=PotTransform(PotVector(1.5f,1.4f,-0.9f))),footprint,listOf(floor,desk))!!
        assertEquals("floor",onFloor.detectedPlaneId);assertEquals(0.15f,onFloor.objectPose.transform.position.y,1e-4f)
        // Overhanging the desk edge still rests on the desk; x/z are the player's.
        val edge=c.snapReleased(plant.copy(transform=PotTransform(PotVector(0.78f,1.0f,-0.9f))),footprint,listOf(desk))!!
        assertEquals(0.74f+0.15f,edge.objectPose.transform.position.y,1e-4f);assertEquals(0.78f,edge.objectPose.transform.position.x,1e-6f)
        // Released slightly inside the floor: lifted onto it.
        val sunk=c.snapReleased(plant.copy(transform=PotTransform(PotVector(1.5f,0.05f,-0.9f))),footprint,listOf(floor))!!
        assertEquals(0.15f,sunk.objectPose.transform.position.y,1e-4f)
        // No plane below, or no tracking: the release position is kept.
        // QA P1-5: over no mesh at all (a hole in the floor mesh): the level of the detected floor, not floating.
        val hole=c.snapReleased(plant.copy(transform=PotTransform(PotVector(8f,1f,8f))),footprint,listOf(floor,desk))!!
        assertEquals("floor",hole.detectedPlaneId);assertEquals(0.15f,hole.objectPose.transform.position.y,1e-4f)
        // No floor is known and nothing is below: the release position is kept.
        assertNull(c.snapReleased(plant.copy(transform=PotTransform(PotVector(8f,1f,8f))),footprint,listOf(desk)))
        c.tracking(false,"PAUSED");assertNull(c.snapReleased(plant,footprint,listOf(floor,desk)))
    }
    @Test fun surfaceReceiptIsOneTimePerPlantAndFailsClosed() {
        val dir=Files.createTempDirectory("full-surface-marker").toFile()
        try {
            val file=File(dir,FullSurfaceMarker.FILE)
            // No file (new profile, or a profile saved before the rule): all three core plants are placed once.
            assertEquals(FullSurfaceMarker.Core,FullSurfaceMarker(file).unsettled())
            val marker=FullSurfaceMarker(file)
            assertTrue(marker.settle(setOf(SpatialObjectType.MAGIC_TREE)))
            assertEquals(setOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE),FullSurfaceMarker(file).unsettled())
            assertTrue(marker.settle(setOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE)))
            assertTrue(FullSurfaceMarker(file).unsettled().isEmpty())
            assertEquals(listOf(FullSurfaceMarker.FILE),dir.list()!!.toList()) // No temp file left; no other save touched.
            // Unreadable: never move a plant on a doubt.
            file.writeText("garbage");assertTrue(FullSurfaceMarker(file).unsettled().isEmpty());assertEquals("garbage",file.readText())
        } finally { dir.deleteRecursively() }
    }
}
