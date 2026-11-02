package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.*
import org.junit.Test

class TomatoColliderGeometryTest {
    @Test fun savedFrontAndBottomBoundaryPoseKeepsColliderInsideVolume() {
        val half=0.384f
        val z=0.32174507f; val y=-0.244f
        val depth=0.124509894f; val height=0.28f
        assertTrue(z+(depth+0.004f)/2 > half)
        assertTrue(y-(height+0.004f)/2 < -half)
        assertEquals(half-0.002f,z+TomatoColliderGeometry.insetDimension(depth)/2,0.000001f)
        assertEquals(-half+0.002f,y-TomatoColliderGeometry.insetDimension(height)/2,0.000001f)
    }
    @Test fun flushPlacementAtEitherFaceLeavesClearanceForEveryAxis() {
        val half=0.384f
        for(size in listOf(0.19439252f,0.28f,0.124509894f)) for(sign in listOf(-1,1)) {
            val center=sign*(half-size/2)
            val radius=TomatoColliderGeometry.insetDimension(size)/2
            assertTrue(center-radius > -half)
            assertTrue(center+radius < half)
        }
    }
    @Test fun colliderIsPositiveAndInsideVisualGeometry() {
        for(size in listOf(0.19439252f,0.28f,0.124509894f)) {
            val collider=TomatoColliderGeometry.insetDimension(size)
            assertTrue(collider>0f && collider<size)
            assertEquals(0.004f,size-collider,0.000001f)
        }
    }
    @Test fun invalidOrTooSmallGeometryIsRejected() {
        for(size in listOf(0f,-1f,0.004f,Float.NaN,Float.POSITIVE_INFINITY))
            assertThrows(IllegalArgumentException::class.java) { TomatoColliderGeometry.insetDimension(size) }
    }
}
