package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class TodoTreeTapPolicyTest {
    @Test fun repeatedDistinctTreePressesExpandCollapseAndReopen() {
        val gate=TomatoTapGate(); var expanded=false
        repeat(12) { index ->
            gate.begin(); expanded=TodoTreeTapPolicy.treeTap(expanded,gate)
            assertEquals(index%2==0,expanded)
            // A second callback for the same press cannot toggle back.
            assertEquals(expanded,TodoTreeTapPolicy.treeTap(expanded,gate))
        }
    }
    @Test fun grabsAndCancelsNeverToggleEitherMode() {
        for(expanded in listOf(false,true)) {
            val gate=TomatoTapGate()
            gate.begin(); gate.dragRecognized()
            assertEquals(expanded,TodoTreeTapPolicy.treeTap(expanded,gate))
            gate.begin(); gate.cancel()
            assertEquals(expanded,TodoTreeTapPolicy.treeTap(expanded,gate))
            gate.begin(); assertEquals(!expanded,TodoTreeTapPolicy.treeTap(expanded,gate))
        }
    }
    @Test fun bothCanvasFitsStayAboveTreeBodyRatherThanCoveringCenterRay() {
        for(profile in listOf(TodoProjection.Expanded,TodoProjection.Compact)) {
            val treeY=-0.20947456f
            val top=treeY+0.15f
            val fit=PanelPlacement.fit(PanelPoint(0.18946305f,top+0.024f,0.29874262f),
                PanelPoint(1f,0f,0f),PanelPoint(0f,1f,0f),profile.widthMeters,profile.heightMeters,
                PanelPoint(0.384f,0.384f,0.384f))!!
            assertTrue(fit.corners.all { it.y>=top+0.0239f })
            assertTrue(fit.corners.all { it.y>treeY })
            assertEquals(1f,fit.scale,0.0001f)
        }
    }
    @Test fun compoundColliderStaysInsideVisualEnvelopeAndAvoidsFullWidthPotBox() {
        val profile=PottedTreeColliderGeometry
        // The low-poly replacement preserves the original normalized collider envelope.
        assertEquals(SpatialAssetCatalog.TodoTreeOriginal.sha256,profile.RuntimeSha256)
        val e=profile.envelope
        profile.bands.forEach { band ->
            assertTrue(band.size.x>0f && band.size.y>0f && band.size.z>0f)
            assertTrue(kotlin.math.abs(band.center.x)+band.size.x/2<=e.x/2+0.00001f)
            assertTrue(kotlin.math.abs(band.center.y)+band.size.y/2<=e.y/2+0.00001f)
            assertTrue(kotlin.math.abs(band.center.z)+band.size.z/2<=e.z/2+0.00001f)
        }
        profile.bands.zipWithNext().forEach { (a,b) -> assertTrue(a.center.y+a.size.y/2>=b.center.y-b.size.y/2) }
        assertTrue(profile.bands.first().size.x<e.x*0.6f)
        val volume=profile.bands.sumOf { (it.size.x*it.size.y*it.size.z).toDouble() }
        assertTrue(volume<e.x*e.y*e.z*0.75f)
    }
}
