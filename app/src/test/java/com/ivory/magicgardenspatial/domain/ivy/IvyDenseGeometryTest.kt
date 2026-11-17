package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test

class IvyDenseGeometryTest {
    private val wall=IvyWall("wide",DetectedSurface("wide",listOf(SurfacePoint(-20f,-20f,0f),SurfacePoint(20f,-20f,0f),
        SurfacePoint(20f,20f,0f),SurfacePoint(-20f,20f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    @Test fun longStemUsesReducedTubeDetailWhileCanonicalPointsAndFullFoliageRemainIntact() {
        val p=IvyPath(1,wall.id,(0..2000).map { SurfacePoint(it*0.006f,0f,0f) })
        val g=checkNotNull(IvyStemGeometry.create(p,wall))
        assertSame(p,g.source.path);assertEquals(2001,p.points.size)
        assertTrue(g.rings<300);assertEquals(5,g.radialSides)
        assertTrue(g.indices(g.rings).size/3<3200)
        assertEquals(12f,g.sourceDistances.last(),0.001f)
        assertTrue(IvyLeafPlan.create(g.source).last().distance>11.7f)
    }
    @Test fun simplificationKeepsCurvedSourceWithinNamedErrorAndFullSegmentSupport() {
        val points=(0..1800).map { val t=it*0.003f;SurfacePoint(2f*kotlin.math.cos(t),2f*kotlin.math.sin(t),0f) }
        val g=checkNotNull(IvyStemGeometry.create(IvyPath(2,wall.id,points),wall))
        val centers=g.sourceDistances.indices.map { i -> g.positions[i*g.stride+g.radialSides]-g.source.outward*IvyStemTuning.WALL_OFFSET_METERS }
        assertTrue(centers.zipWithNext().all { (a,b)->wall.covers(a,b) })
        for(p in points) {
            val error=centers.zipWithNext().minOf { (a,b) -> val d=b-a;val t=((p-a).dot(d)/d.dot(d)).coerceIn(0f,1f);(p-(a+d*t)).length() }
            assertTrue(error<=IvyStemTuning.DETAIL_ERROR_METERS+0.00001f)
        }
        assertSame(points,g.source.path.points)
    }
    @Test fun retiringCompletedStorageLeavesAnActiveStrokeAndItsRawSamplerUntouched() {
        val drawing=IvyDrawing();drawing.enter();drawing.freshPress()
        fun ray(x:Float)=SurfaceRay(SurfacePoint(x,0f,0f),SurfacePoint(0f,0f,-1f))
        val walls=mapOf(wall.id to wall)
        drawing.frame(walls,ray(0f),true,0)
        drawing.frame(walls,ray(0.05f),true,33)
        drawing.frame(walls,ray(0.05f),false,66)
        val completed=drawing.paths.single()
        drawing.freshPress();drawing.frame(walls,ray(0.2f),true,99)
        val active=drawing.active!!
        drawing.retireCompleted(setOf(completed.id,active.id))
        assertTrue(drawing.paths.isEmpty());assertSame(active,drawing.active)
        drawing.frame(walls,ray(0.25f),true,132)
        assertEquals(active.id,drawing.active!!.id)
        assertTrue(drawing.active!!.rawSamples.size>active.rawSamples.size)
    }
    @Test fun sessionStorageCanHoldTenMaximumStrokesAndOneDraftWithoutChangingPerStrokeBounds() {
        assertEquals(2048,IvyStabilization.MAX_POINTS_PER_STROKE)
        assertEquals(2048,IvyStabilization.MAX_RAW_PER_STROKE)
        assertTrue(IvyStabilization.MAX_SESSION_POINTS>=11*2048)
        assertTrue(IvyStabilization.MAX_SESSION_RAW>=11*2048)
    }
    @Test fun tinyValidStrokeKeepsAFullWidthStemForItsSingleLeafPetiole() {
        for(id in 1L..30L) {
            val path=IvyPath(id,wall.id,listOf(SurfacePoint(0f,0f,0f),SurfacePoint(.006f,0f,0f)))
            val geometry=checkNotNull(IvyStemGeometry.create(path,wall))
            val leaf=IvyLeafPlan.create(geometry.source).single()
            val radialDistance=leaf.point.dot(geometry.source.outward)-IvyStemTuning.WALL_OFFSET_METERS
            val minRadius=geometry.sourceDistances.indices.minOf { ring ->
                val center=geometry.positions[ring*geometry.stride+geometry.radialSides]
                (geometry.positions[ring*geometry.stride]-center).length()
            }
            assertTrue(radialDistance<=minRadius)
            assertEquals(.003f,leaf.distance,0.000001f)
        }
    }
}
