package com.ivory.magicgardenspatial.domain.surface

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

/** Explicit synthetic JVM fixtures only; never injected into detected application data. */
object SurfaceFixtures {
    fun floor(id:String="test-floor",half:Float=1f,y:Float=0f)=DetectedSurface(id,listOf(
        SurfacePoint(-half,y,-half),SurfacePoint(half,y,-half),SurfacePoint(half,y,half),SurfacePoint(-half,y,half)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Up,"FLOOR")
    val footprint=PlantFootprint(SurfacePoint(-0.1f,-0.15f,-0.1f),SurfacePoint(0.1f,0.15f,0.1f))
    fun wall()=DetectedSurface("test-wall",listOf(SurfacePoint(-1f,0f,-1f),SurfacePoint(1f,0f,-1f),
        SurfacePoint(1f,2f,-1f),SurfacePoint(-1f,2f,-1f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
}
class SurfaceGeometryTest {
    @Test fun classificationUsesOrientationGeometryAndSemantics() {
        assertEquals(SurfaceKind.Support,SurfaceFixtures.floor().kind())
        assertEquals(SurfaceKind.Support,SurfaceFixtures.floor().copy(label="TABLE").kind())
        assertEquals(SurfaceKind.Support,SurfaceFixtures.floor().copy(label="UNKNOWN").kind())
        assertEquals(SurfaceKind.Wall,SurfaceFixtures.wall().kind())
        assertEquals(SurfaceKind.Other,SurfaceFixtures.wall().copy(orientation=SurfaceOrientation.Up).kind())
        assertEquals(SurfaceKind.Other,SurfaceFixtures.floor().copy(label="CEILING").kind())
        assertEquals(SurfaceKind.Other,SurfaceFixtures.floor().copy(label="WALL").kind())
        assertEquals(SurfaceKind.Other,SurfaceFixtures.floor().copy(orientation=SurfaceOrientation.Down).kind())
    }
    @Test fun slantedOrNonplanarSurfacesAreNotPlantSupports() {
        val floor=SurfaceFixtures.floor()
        assertEquals(SurfaceKind.Other,floor.copy(vertices=floor.vertices.map { it.copy(y=it.x*0.2f) }).kind())
        assertEquals(SurfaceKind.Other,floor.copy(vertices=floor.vertices.mapIndexed { i,p -> if(i==3) p.copy(y=0.3f) else p }).kind())
    }
    @Test fun rayIntersectionNormalizesAndRejectsParallelBackwardAndOutOfBounds() {
        val floor=SurfaceFixtures.floor()
        val hit=SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(0f,2f,0f),SurfacePoint(0f,-10f,0f)),floor)!!
        assertEquals(2f,hit.distance,1e-6f); assertEquals(0f,hit.point.y,1e-6f)
        assertNull(SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(0f,2f,0f),SurfacePoint(1f,0f,0f)),floor))
        assertNull(SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(0f,2f,0f),SurfacePoint(0f,1f,0f)),floor))
        assertNull(SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(3f,2f,0f),SurfacePoint(0f,-1f,0f)),floor))
        assertNull(SurfaceGeometry.intersect(SurfaceRay(SurfacePoint(0f,2f,0f),SurfacePoint(0f,-1f,0f)),floor,1f))
    }
    @Test fun footprintFitsInteriorButRejectsEdgesAndOversizedPlants() {
        val plane=SurfaceFixtures.floor(); val box=SurfaceFixtures.footprint
        assertTrue(SurfaceGeometry.fits(plane,SurfacePoint(0f,0f,0f),box))
        assertFalse(SurfaceGeometry.fits(plane,SurfacePoint(0.9f,0f,0f),box))
        assertFalse(SurfaceGeometry.fits(SurfaceFixtures.floor(half=0.09f),SurfacePoint(0f,0f,0f),box))
        assertFalse(SurfaceGeometry.fits(SurfaceFixtures.wall(),SurfacePoint(0f,0f,-1f),box))
    }
    @Test fun concaveHoleIsRejectedEvenWhenAllFootprintCornersAreSupported() {
        val vertices=mutableListOf<SurfacePoint>(); val indices=mutableListOf<Int>()
        fun rectangle(x0:Float,x1:Float,z0:Float,z1:Float) {
            val n=vertices.size
            vertices.addAll(listOf(SurfacePoint(x0,0f,z0),SurfacePoint(x1,0f,z0),SurfacePoint(x1,0f,z1),SurfacePoint(x0,0f,z1)))
            indices.addAll(listOf(n,n+1,n+2,n,n+2,n+3))
        }
        rectangle(-1f,-0.25f,-1f,1f); rectangle(0.25f,1f,-1f,1f)
        rectangle(-0.25f,0.25f,-1f,-0.25f); rectangle(-0.25f,0.25f,0.25f,1f)
        val ring=DetectedSurface("test-hole",vertices,indices,SurfaceOrientation.Up,"TABLE")
        val large=PlantFootprint(SurfacePoint(-0.6f,-0.1f,-0.6f),SurfacePoint(0.6f,0.1f,0.6f))
        assertFalse(SurfaceGeometry.fits(ring,SurfacePoint(0f,0f,0f),large))
        assertTrue(SurfaceGeometry.fits(ring,SurfacePoint(-0.7f,0f,0f),SurfaceFixtures.footprint))
    }
    @Test fun baseAlignmentIsGravityUprightAndPreservesScale() {
        val plane=SurfaceFixtures.floor(y=0.7f)
        val footprint=SurfaceFixtures.footprint
        val pose=SurfaceGeometry.aligned(SurfaceHit(plane,SurfacePoint(0.2f,0.7f,0.3f),1f),footprint,PotVector(1f,1f,1f))!!
        assertEquals(0.85f,pose.position.y,1e-6f)
        assertEquals(0.7f,pose.position.y+footprint.min.y,1e-6f)
        assertEquals(PotRotation(),pose.rotation); assertEquals(PotVector(1f,1f,1f),pose.scale)
    }
    @Test fun malformedDegenerateAndNonfiniteGeometryCannotPlace() {
        val plane=SurfaceFixtures.floor()
        assertEquals(SurfaceKind.Other,plane.copy(indices=listOf(0,0,0)).kind())
        assertEquals(SurfaceKind.Other,plane.copy(indices=listOf(0,1,99)).kind())
        assertEquals(SurfaceKind.Other,plane.copy(vertices=listOf(SurfacePoint(Float.NaN,0f,0f))).kind())
        assertFalse(SurfaceGeometry.fits(plane,SurfacePoint(Float.NaN,0f,0f),SurfaceFixtures.footprint))
        assertFalse(SurfaceGeometry.fits(plane,SurfacePoint(0f,0f,0f),PlantFootprint(SurfacePoint(0f,0f,0f),SurfacePoint(0f,0f,0f))))
    }
    @Test fun slightSlopeKeepsPlantUprightWithoutBasePenetration() {
        val original=SurfaceFixtures.floor()
        val plane=original.copy(vertices=original.vertices.map { it.copy(y=it.x*0.01f) })
        val pose=SurfaceGeometry.aligned(SurfaceHit(plane,SurfacePoint(0f,0f,0f),1f),SurfaceFixtures.footprint,PotVector(1f,1f,1f))!!
        assertEquals(0.001f,pose.position.y+SurfaceFixtures.footprint.min.y,1e-6f)
        assertEquals(PotRotation(),pose.rotation)
    }
}
