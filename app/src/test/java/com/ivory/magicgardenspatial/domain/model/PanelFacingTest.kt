package com.ivory.magicgardenspatial.domain.model

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import org.junit.Assert.*
import org.junit.Test

/** v1.1 panel facing: a panel looks at the head from where it is; yaw, a limited lean, no roll. */
class PanelFacingTest {
    private val head = PotVector(0.2f, 1.5f, 0.1f)
    private fun deg(r: Float) = r * 180f / PI.toFloat()
    private fun forward(t: PanelFacing.Turn) = PlantYaw.rotate(t.rotation, PotVector(0f, 0f, 1f))
    private fun right(t: PanelFacing.Turn) = PlantYaw.rotate(t.rotation, PotVector(1f, 0f, 0f))

    @Test fun aPanelStraightAheadAtEyeHeightIsNotTurned() {
        val t = PanelFacing.toward(PotVector(0.2f, 1.5f, -0.9f), head)
        assertEquals(0f, t.yaw, 1e-6f); assertEquals(0f, t.pitch, 1e-6f)
        assertEquals(PotRotation(), t.rotation)
    }

    @Test fun theFaceLooksAtTheHeadFromEverySideWithoutRoll() {
        for (x in listOf(-2f, -0.7f, 0f, 0.9f, 2.5f)) for (z in listOf(-2f, -0.8f, 0.6f, 1.8f)) for (y in listOf(0.9f, 1.3f, 1.5f, 1.8f)) {
            val at = PotVector(x, y, z)
            val to = PotVector(head.x - at.x, head.y - at.y, head.z - at.z)
            val flat = sqrt(to.x * to.x + to.z * to.z)
            if (flat < 0.05f) continue
            val t = PanelFacing.toward(at, head)
            val f = forward(t)
            // About the vertical axis: exactly toward the head.
            assertEquals("yaw at $at", atan2(to.x, to.z), atan2(f.x, f.z), 1e-4f)
            // The lean is toward the eyes and never more than the limit.
            val wanted = atan2(to.y, flat)
            val limit = PanelFacing.MAX_PITCH_DEG * PI.toFloat() / 180f
            assertEquals("pitch at $at", wanted.coerceIn(-limit, limit), atan2(f.y, sqrt(f.x * f.x + f.z * f.z)), 1e-4f)
            assertTrue(abs(deg(t.pitch)) <= PanelFacing.MAX_PITCH_DEG + 1e-3f)
            // No roll: the panel's right edge stays level.
            assertEquals("roll at $at", 0f, right(t).y, 1e-5f)
        }
    }

    @Test fun theSideDecidesTheTurn() {
        // A panel to the player's right turns its face to the left (toward -x), and the other way round.
        assertTrue(forward(PanelFacing.toward(PotVector(1.2f, 1.5f, -0.7f), head)).x < -0.5f)
        assertTrue(forward(PanelFacing.toward(PotVector(-0.8f, 1.5f, -0.7f), head)).x > 0.5f)
        // A tray below the eyes leans back (its face looks up); a panel above them leans forward.
        assertTrue(forward(PanelFacing.toward(PotVector(0.2f, 1.0f, -0.7f), head)).y > 0.3f)
        assertTrue(forward(PanelFacing.toward(PotVector(0.2f, 1.9f, -0.7f), head)).y < -0.3f)
    }

    @Test fun theDirectionDependsOnlyOnThePlaceAndTheHead() {
        // The same place gives the same turn whatever happened before: nothing is carried from an earlier place.
        val first = PanelFacing.toward(PotVector(0f, 1.05f, -0.8f), head)
        val moved = PanelFacing.toward(PotVector(1.1f, 1.05f, -0.6f), head)
        assertNotEquals(first, moved)
        assertEquals(first, PanelFacing.toward(PotVector(0f, 1.05f, -0.8f), head))
        assertTrue("moved to the side, the turn must change clearly", abs(deg(moved.yaw - first.yaw)) > 30f)
    }

    @Test fun noUsableHeadMeansStraightAhead() {
        val at = PotVector(0.5f, 1f, -1f)
        assertEquals(PanelFacing.Turn(), PanelFacing.toward(at, null))
        assertEquals(PanelFacing.Turn(), PanelFacing.toward(at, PotVector(Float.NaN, 1f, 0f)))
        assertEquals(PanelFacing.Turn(), PanelFacing.toward(at, PotVector(0.5f, Float.POSITIVE_INFINITY, 0f)))
        // The head directly above the panel: no direction to turn to.
        assertEquals(PanelFacing.Turn(), PanelFacing.toward(at, PotVector(0.5f, 1.6f, -1.01f)))
    }

    @Test fun aTurnedPlantsPanelStillLooksAtTheHead() {
        // The panel is a child of its plant: undoing the plant's turn and then facing gives the facing in the garden.
        val plant = PlantYaw.turned(PotRotation(), 7)
        val t = PanelFacing.toward(PotVector(0.9f, 1.2f, -1.1f), head)
        val local = PlantYaw.compose(PlantYaw.counter(plant), t.rotation)
        val inGarden = PlantYaw.rotate(plant, PlantYaw.rotate(local, PotVector(0f, 0f, 1f)))
        val wanted = forward(t)
        assertEquals(wanted.x, inGarden.x, 1e-5f); assertEquals(wanted.y, inGarden.y, 1e-5f); assertEquals(wanted.z, inGarden.z, 1e-5f)
        // An unturned plant and an unturned panel stay exactly the identity (old saves and the Workspace are unchanged).
        assertEquals(PotRotation(), PlantYaw.compose(PotRotation(), PotRotation()))
        assertEquals(t.rotation, PlantYaw.compose(PotRotation(), t.rotation))
    }
}
