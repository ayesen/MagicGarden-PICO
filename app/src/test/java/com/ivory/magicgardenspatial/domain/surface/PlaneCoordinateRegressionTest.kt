package com.ivory.magicgardenspatial.domain.surface

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import org.junit.Assert.*
import org.junit.Test

class PlaneCoordinateRegressionTest {
    private val indices=listOf(0,1,2,0,2,3)
    private val local=listOf(SurfacePoint(-1f,0f,-0.5f),SurfacePoint(1f,0f,-0.5f),
        SurfacePoint(1f,0f,0.5f),SurfacePoint(-1f,0f,0.5f))
    private val footprint=PlantFootprint(SurfacePoint(-0.1f,-0.15f,-0.1f),SurfacePoint(0.1f,0.15f,0.1f))

    @Test fun translatedYawedXZPlaneSupportsRayFootprintAndBaseAlignment() {
        // +90 degrees about Y, then Stage translation (2, .7, -3).
        val plane=DetectedSurface("yawed",local.map { SurfacePoint(2f+it.z,0.7f,-3f-it.x) },indices,SurfaceOrientation.Up,"TABLE")
        val hit=SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(2f,2.7f,-3f),SurfacePoint(0f,-1f,0f)),plane)!!
        assertEquals(2f,hit.distance,0.00001f)
        assertTrue(SurfaceGeometry.fits(plane,hit.point,footprint))
        assertFalse(SurfaceGeometry.fits(plane,SurfacePoint(2.45f,0.7f,-3f),footprint))
        val pose=SurfaceGeometry.aligned(hit,footprint,PotVector(1f,1f,1f))!!
        assertEquals(0.7f,pose.position.y+footprint.min.y,0.00001f)
        assertEquals(PotRotation(),pose.rotation)
    }

    @Test fun rotatedXZPlaneIsVerticalAndCannotPreviewConfirmOrSnap() {
        // +90 degrees about Z maps local XZ into Stage YZ; no axis flattening.
        val plane=DetectedSurface("vertical",local.map { SurfacePoint(2f,1f+it.x,-3f+it.z) },indices,SurfaceOrientation.Vertical,"WALL")
        assertEquals(SurfaceKind.Wall,plane.kind())
        val hit=SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(4f,1f,-3f),SurfacePoint(-1f,0f,0f)),plane)!!
        assertEquals(SurfacePoint(2f,1f,-3f),hit.point)
        assertFalse(SurfaceGeometry.fits(plane,hit.point,footprint))
        assertNull(SurfaceGeometry.aligned(hit,footprint,PotVector(1f,1f,1f)))
        val plant=SpatialObjectSnapshot(RoomGardenLayout.initial().clock.id,SpatialObjectType.TOMATO_CLOCK,PotTransform())
        val controller=SurfacePlacementController()
        controller.tracking(true,"test"); controller.upsert(plane); controller.begin(plant,footprint)
        controller.previewAt(plane.id,hit.point)
        assertNull(controller.state.value.preview); assertNull(controller.confirm())
        assertNull(controller.snapReleased(plant,footprint))
    }

    @Test fun rawYZWallWithIdentityPoseIsNotRotatedAgain() {
        val plane=DetectedSurface("raw-yz",listOf(SurfacePoint(2f,0f,-1f),SurfacePoint(2f,2f,-1f),
            SurfacePoint(2f,2f,1f),SurfacePoint(2f,0f,1f)),indices,SurfaceOrientation.Vertical,"WALL")
        val hit=SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(0f,1f,0f),SurfacePoint(1f,0f,0f)),plane)!!
        assertEquals(SurfacePoint(2f,1f,0f),hit.point)
        assertEquals(SurfaceKind.Wall,plane.kind())
        assertFalse(SurfaceGeometry.fits(plane,hit.point,footprint))
    }
}
