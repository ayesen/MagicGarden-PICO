package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class SurfacePlacementControllerTest {
    private val plant=RoomGardenLayout.initial().clock.let { SpatialObjectSnapshot(it.id,SpatialObjectType.TOMATO_CLOCK,it.transform) }
    private fun controller()=SurfacePlacementController().apply {
        tracking(true,"RUNNING"); upsert(SurfaceFixtures.floor()); begin(plant,SurfaceFixtures.footprint)
        previewAt("test-floor",SurfacePoint(0f,0f,0f))
    }
    @Test fun confirmReturnsTypedCommitWithoutMutatingOriginalPlant() {
        val c=controller(); val result=c.confirm()!!
        assertEquals(plant.id,result.objectPose.id); assertEquals("test-floor",result.detectedPlaneId)
        assertEquals(0.15f,result.objectPose.transform.position.y,1e-6f)
        assertEquals(0.14f,plant.transform.position.y,0f)
        assertNull(c.confirm())
    }
    @Test fun zeroPlanesAndWallsNeverOfferAPlacement() {
        val c=SurfacePlacementController()
        c.tracking(true,"RUNNING"); c.begin(plant,SurfaceFixtures.footprint)
        c.previewAt("missing",SurfacePoint(0f,0f,0f)); assertNull(c.confirm())
        c.upsert(SurfaceFixtures.wall()); c.previewAt("test-wall",SurfacePoint(0f,1f,-1f)); assertNull(c.confirm())
    }
    @Test fun trackingLossClearsPreviewAndNeverResetsExistingPose() {
        val c=controller(); assertNotNull(c.state.value.preview)
        c.tracking(false,"PAUSED")
        assertNull(c.confirm()); assertTrue(c.state.value.surfaces.isEmpty())
        assertEquals(plant,c.state.value.plant)
        c.upsert(SurfaceFixtures.floor()); assertTrue(c.state.value.surfaces.isEmpty())
        c.tracking(true,"RUNNING"); assertNull(c.confirm())
    }
    @Test fun removalInvalidatesPreviewAndCannotBeConfirmed() {
        val c=controller(); c.remove("test-floor")
        assertNull(c.confirm()); assertTrue(c.state.value.message.contains("lost"))
    }
    @Test fun updatedBoundaryRevalidatesPreviewBeforeConfirming() {
        val c=controller()
        c.upsert(SurfaceFixtures.floor(half=0.05f))
        assertNull(c.state.value.preview); assertNull(c.confirm())
    }
    @Test fun updatedSurfaceHeightRefreshesBaseAlignment() {
        val c=controller(); c.upsert(SurfaceFixtures.floor(y=0.01f))
        assertEquals(0.16f,c.confirm()!!.objectPose.transform.position.y,1e-6f)
    }
    @Test fun releaseSnapsOnlyOntoValidSupportsBelow() {
        val c=controller()
        assertNotNull(c.snapReleased(plant.copy(transform=plant.transform.copy(position=PotVector(0f,0.2f,0f))),SurfaceFixtures.footprint))
        // MVP B2: from any height above the support, not only within 22 cm.
        assertEquals(0.15f,c.snapReleased(plant.copy(transform=plant.transform.copy(position=PotVector(0f,1.6f,0f))),SurfaceFixtures.footprint)!!
            .objectPose.transform.position.y,1e-6f)
        // QA P1-5: beyond the floor mesh the plant still comes down to the detected floor level.
        assertEquals(0.15f,c.snapReleased(plant,SurfaceFixtures.footprint)!!.objectPose.transform.position.y,1e-6f)
        // Only a table is known and the plant is not over it: the release position is kept.
        assertNull(c.snapReleased(plant,SurfaceFixtures.footprint,listOf(SurfaceFixtures.floor().copy(label="TABLE"))))
        c.tracking(false,"STOPPED")
        assertNull(c.snapReleased(plant,SurfaceFixtures.footprint))
    }
    @Test fun cancellationAndDebugToggleNeverCommitOrChangeStoredPose() {
        val c=controller(); c.debug(); assertTrue(c.state.value.debug)
        c.cancel(); assertNull(c.confirm()); assertNull(c.state.value.plant)
        assertEquals(RoomGardenLayout.initial().clock.transform,plant.transform)
    }
}
