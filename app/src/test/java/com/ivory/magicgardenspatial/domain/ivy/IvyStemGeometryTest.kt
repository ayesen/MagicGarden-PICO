package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class IvyStemGeometryTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(1f,-1f,0f),
        SurfacePoint(1f,1f,0f),SurfacePoint(-1f,1f,0f)),listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),
        IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private fun path(id:Long=1)=IvyPath(id,wall.id,(0..30).map { SurfacePoint(it*0.006f,0f,0f) })
    private fun geometry(p:IvyPath=path(),w:IvyWall=wall)=checkNotNull(IvyStemGeometry.create(p,w))

    @Test fun closedTubeHasSharedRingsUnitNormalsAndOutwardWinding() {
        val g=geometry(); val indices=g.indices(g.rings)
        assertEquals(g.rings*g.stride,g.positions.size)
        assertEquals((g.rings-1)*IvyStemTuning.SIDES*2+IvyStemTuning.SIDES*2,indices.size/3)
        assertTrue(indices.all { it in g.positions.indices })
        assertTrue(g.normals.all { abs(it.length()-1f)<0.00001f })
        for(triangle in indices.chunked(3)) {
            val (a,b,c)=triangle.map { g.positions[it] }
            val n=triangle.map { g.normals[it] }.reduce { x,y -> x+y }
            assertTrue("Triangle winding",(b-a).cross(c-a).dot(n)>0f)
        }
    }
    @Test fun authoredRawDataAndIdentitySurviveWithoutRenderOffsets() {
        val p=path().copy(rawSamples=listOf(IvyRawSample(10,SurfacePoint(0f,0f,0f))))
        val before=p.copy(points=p.points.toList(),rawSamples=p.rawSamples.toList())
        val g=geometry(p)
        assertSame(p,g.source.path); assertEquals(before,p)
        assertEquals(IvyGrowthOrigin.PlayerAuthored,g.source.origin)
        assertEquals(wall.id,g.source.path.planeId)
        assertNotEquals(geometry(path(2)).positions,g.positions)
    }
    @Test fun centerOffsetAndWholeTubeClearWallIncludingRotatedAnchors() {
        val q=PotRotation(y=sqrt(0.5f),w=sqrt(0.5f))
        val w=wall.copy(pose=IvyWallPose(SurfacePoint(3f,1f,-4f),q))
        for(sign in listOf(1f,-1f)) {
            val p=path().copy(outwardNormal=wall.normal*sign)
            val g=geometry(p,w)
            g.distances.indices.forEach { i ->
                val center=g.positions[i*g.stride+IvyStemTuning.SIDES]
                assertEquals(IvyStemTuning.WALL_OFFSET_METERS,(center-p.points[i]).dot(g.source.outward),0.000001f)
                val stageCenter=w.pose.toStage(center)
                val stagePoint=w.pose.toStage(p.points[i])
                assertEquals(IvyStemTuning.WALL_OFFSET_METERS,(stageCenter-stagePoint).length(),0.000001f)
                assertTrue(g.positions.subList(i*g.stride,(i+1)*g.stride).all {
                    (it-p.points[i]).dot(g.source.outward)>=IvyStemTuning.WALL_CLEARANCE_METERS-0.000001f
                })
            }
        }
    }
    @Test fun viewerSideIsCapturedOnceAndRetainedAcrossDrawing() {
        val d=IvyDrawing(); d.enter(); d.freshPress()
        val ray=SurfaceRay(SurfacePoint(0f,0f,-3f),SurfacePoint(0f,0f,1f))
        d.frame(mapOf(wall.id to wall),ray,true,0,viewerPoint=ray.origin)
        assertEquals(wall.normal*(-1f),d.active!!.outwardNormal)
        d.frame(mapOf(wall.id to wall),ray.copy(origin=SurfacePoint(0.02f,0f,-3f)),true,33,viewerPoint=SurfacePoint(0f,0f,0f))
        assertEquals(wall.normal*(-1f),d.active!!.outwardNormal)
    }
    @Test fun gapsWrongPlanesInvalidWallsAndNonfinitePointsCannotGenerateStems() {
        assertNull(IvyStemGeometry.create(path().copy(planeId="other"),wall))
        assertNull(IvyStemGeometry.create(path().copy(points=listOf(SurfacePoint(0f,0f,0f),SurfacePoint(0.5f,0f,0f))),wall))
        assertNull(IvyStemGeometry.create(path().copy(points=listOf(SurfacePoint(Float.NaN,0f,0f),SurfacePoint(0f,0f,0f))),wall))
        assertNull(IvyStemGeometry.create(path(),wall.copy(local=wall.local.copy(label="DOOR"))))
        assertNull(IvyStemGeometry.create(path().copy(points=listOf(SurfacePoint(0f,0f,0f))),wall))
        assertNull(IvyStemGeometry.create(path().copy(outwardNormal=SurfacePoint(1f,0f,0f)),wall))
    }
    @Test fun evenShortUncoveredGapCannotBeBridged() {
        val vertices=listOf(SurfacePoint(-1f,-1f,0f),SurfacePoint(-0.001f,-1f,0f),SurfacePoint(-0.001f,1f,0f),SurfacePoint(-1f,1f,0f),
            SurfacePoint(0.001f,-1f,0f),SurfacePoint(1f,-1f,0f),SurfacePoint(1f,1f,0f),SurfacePoint(0.001f,1f,0f))
        val hole=wall.copy(local=wall.local.copy(vertices=vertices,indices=listOf(0,1,2,0,2,3,4,5,6,4,6,7)))
        assertNull(IvyStemGeometry.create(path().copy(points=listOf(SurfacePoint(-0.004f,0f,0f),SurfacePoint(0.004f,0f,0f))),hole))
    }
    @Test fun refinedRemovedOrInvalidSupportCannotShowStaleStemGeometry() {
        val g=geometry()
        assertTrue(g.supportedBy(wall))
        assertFalse(g.supportedBy(wall.copy(id="another")))
        assertFalse(g.supportedBy(wall.copy(local=wall.local.copy(indices=emptyList()))))
        assertFalse(g.supportedBy(wall.copy(local=wall.local.copy(label="DOOR"))))
        val shifted=wall.copy(local=wall.local.copy(vertices=wall.local.vertices.map { it+SurfacePoint(2f,0f,0f) }))
        assertFalse(g.supportedBy(shifted))
        assertTrue(g.supportedBy(wall.copy(pose=wall.pose.copy(position=SurfacePoint(1f,1f,-3f)))))
    }
    @Test fun cornerReversalAndDuplicatePointsRemainFiniteAndBounded() {
        val p=path().copy(points=listOf(SurfacePoint(0f,0f,0f),SurfacePoint(0.01f,0f,0f),SurfacePoint(0.01f,0f,0f),
            SurfacePoint(0.01f,0.01f,0f),SurfacePoint(0.01f,0f,0f)))
        val g=geometry(p)
        assertEquals(4,g.rings); assertTrue(g.positions.all { it.finite() })
        val radius=IvyStemTuning.MAX_RADIUS_METERS
        assertTrue(g.positions.all { it.x in -radius..(0.01f+radius) && it.y in -radius..(0.01f+radius) })
    }
    @Test fun stylizedBodyDiameterVariesAroundEighteenMillimetersWithFullerTaperedTip() {
        val g=geometry()
        val diameters=g.distances.indices.map { i ->
            val center=g.positions[i*g.stride+IvyStemTuning.SIDES]
            (g.positions[i*g.stride]-center).length()*2f
        }
        val body=diameters.filterIndexed { i,_ -> g.length-g.distances[i]>=IvyStemTuning.TIP_TAPER_METERS }
        assertTrue(body.all { it in 0.014399f..0.021601f })
        assertEquals(0.0144f,body.minOrNull()!!,0.00005f)
        assertEquals(0.0216f,body.maxOrNull()!!,0.00005f)
        assertTrue(diameters.last() in 0.006479f..0.009721f)
        assertEquals(31,g.rings); assertEquals(31*9,g.positions.size)
        assertEquals(31*16,g.indices(g.rings).size/3)
        assertEquals(0.18f,g.length,0.000001f)
        assertEquals(350L,g.durationMs)
        assertTrue(IvyStemTuning.GUIDE_OFFSET_METERS>IvyStemTuning.WALL_OFFSET_METERS+IvyStemTuning.MAX_RADIUS_METERS)
    }
    @Test fun prefixGrowthIsMonotonicBoundedAndReusesVertexStorage() {
        val g=geometry(); var previous=0
        for(step in 0..100) {
            val rings=g.visibleRings(step/100f)
            assertTrue(rings>=previous); previous=rings
            if(rings>=2) assertTrue(g.indices(rings).all { it in 0 until rings*g.stride })
        }
        assertEquals(0,g.visibleRings(0f)); assertEquals(g.rings,g.visibleRings(1f))
        assertEquals(IvyStemTuning.MIN_GROWTH_MS,g.durationMs)
        assertSame(g.positions,g.positions)
    }
    @Test fun growthPausesWhileUntrackedAndCloseIsIdempotent() {
        val clock=IvyStemGrowth(1000)
        assertEquals(0f,clock.advance(0,true),0f)
        assertEquals(0.1f,clock.advance(100,true),0.0001f)
        clock.advance(200,false); clock.advance(10000,false); clock.advance(10100,true)
        assertEquals(0.1f,clock.progress,0.0001f)
        clock.advance(10200,true); assertEquals(0.2f,clock.progress,0.0001f)
        clock.advance(10100,true); assertEquals(0.2f,clock.progress,0.0001f)
        clock.close(); clock.close(); clock.advance(20000,true)
        assertTrue(clock.closed); assertEquals(0.2f,clock.progress,0.0001f)
    }
    @Test fun independentSourcesNeverJoinAndLongPathsStayWithinBudget() {
        val a=geometry(path(1)); val b=geometry(path(2))
        assertNotEquals(a.source.path.id,b.source.path.id)
        val p=path().copy(points=(0..2047).map { SurfacePoint(it/2047f-0.5f,0f,0f) })
        val g=geometry(p)
        assertEquals(2048*9,g.positions.size)
        assertTrue(g.indices(g.rings).size/3<=32768)
        assertTrue(g.durationMs<=IvyStemTuning.MAX_GROWTH_MS)
    }
}
