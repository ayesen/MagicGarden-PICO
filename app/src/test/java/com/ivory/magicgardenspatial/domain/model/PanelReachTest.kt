package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** Headset round 2026-12-03: movable panels stay within reach; rotate bars sit outside the model. */
class PanelReachTest {
    private val head = PotVector(0f, 1.5f, 0f)
    private fun d(a: PotVector, b: PotVector = head) = PanelReach.distance(a, b)

    @Test fun theReachableRangeIsAboutThirtyFiveCentimetresToOnePointSixMetres() {
        assertEquals(0.35f, PanelReach.NEAR_M, 0f); assertEquals(1.6f, PanelReach.FAR_M, 0f)
        assertEquals(1.6f, PanelReach.far(head, null), 0f); assertEquals(0.35f, PanelReach.near(head, null), 0f)
    }

    @Test fun aPlaceInsideTheRangeIsKeptExactly() {
        val p = PotVector(0.3f, 1.2f, -1.0f)
        assertSame(p, PanelReach.clamp(p, head, null))
        assertFalse(PanelReach.lost(p, head, null))
    }

    @Test fun aDragCannotCarryAPanelOutOfReach() {
        val far = PanelReach.clamp(PotVector(0f, 1.5f, -6f), head, null)!!
        assertEquals(1.6f, d(far), 1e-4f)
        assertEquals(0f, far.x, 1e-5f); assertEquals(1.5f, far.y, 1e-5f); assertTrue(far.z < 0)
        val near = PanelReach.clamp(PotVector(0.05f, 1.5f, 0f), head, null)!!
        assertEquals(0.35f, d(near), 1e-4f); assertTrue(near.x > 0)
        // On the head itself: straight ahead at the nearest distance, never a division by zero.
        val on = PanelReach.clamp(head, head, null)!!
        assertTrue(PanelReach.finite(on)); assertEquals(0.35f, d(on), 1e-4f)
    }

    @Test fun aPanelMayBeAsFarAsItsDefaultPlacePlusSlack() {
        // A plant panel's default place is on its plant, which may stand beyond 1.6 m.
        val default = PotVector(0f, 1.2f, -2.4f)
        val allowed = PanelReach.far(head, default)
        assertEquals(d(default) + PanelReach.SLACK_M, allowed, 1e-5f)
        assertFalse("The default place itself is never lost", PanelReach.lost(default, head, default))
        assertSame(default, PanelReach.clamp(default, head, default))
        val pulled = PanelReach.clamp(PotVector(0f, 1.2f, -5f), head, default)!!
        assertEquals(allowed, d(pulled), 1e-4f)
        // A default nearer than 0.35 m is allowed too.
        val close = PotVector(0f, 1.5f, -0.2f)
        assertFalse(PanelReach.lost(close, head, close))
    }

    @Test fun aFarOrNotANumberPlaceIsLost() {
        assertTrue(PanelReach.lost(PotVector(0f, 1.5f, -9f), head, null))
        assertTrue(PanelReach.lost(PotVector(0f, -30f, 0f), head, PotVector(0f, 1.2f, -1.2f)))
        assertTrue(PanelReach.lost(PotVector(0f, 1.5f, -0.1f), head, null))
        assertTrue(PanelReach.lost(PotVector(Float.NaN, 1f, -1f), head, null))
        assertTrue(PanelReach.lost(PotVector(0f, Float.POSITIVE_INFINITY, -1f), head, null))
        assertTrue(PanelReach.lost(null, head, null))
        assertTrue("Not a number is lost also without a head", PanelReach.lost(PotVector(Float.NaN, 0f, 0f), null, null))
        assertFalse("Without a head only the number check applies", PanelReach.lost(PotVector(0f, 1f, -9f), null, null))
        assertNull(PanelReach.clamp(PotVector(Float.NaN, 0f, 0f), head, null))
        // What the clamp returns is never lost.
        for (z in listOf(-0.01f, -0.2f, -1f, -1.7f, -3f, -40f)) {
            val c = PanelReach.clamp(PotVector(0.2f, 1.1f, z), head, null)!!
            assertFalse("z=$z", PanelReach.lost(c, head, null))
        }
        // A head that is not a number never produces a place that is not a number.
        val p = PotVector(0f, 1f, -1f)
        assertSame(p, PanelReach.clamp(p, PotVector(Float.NaN, 0f, 0f), null))
    }

    @Test fun oneDragReportLongerThanAHandMovementIsNotAStep() {
        assertTrue(PanelReach.step(0.02f, 0.01f, 0f)); assertTrue(PanelReach.step(0.3f, 0f, 0f))
        assertFalse(PanelReach.step(1.2f, 0f, 0f)); assertFalse(PanelReach.step(0f, -0.4f, 0.4f))
        assertFalse(PanelReach.step(Float.NaN, 0f, 0f)); assertFalse(PanelReach.step(0f, Float.POSITIVE_INFINITY, 0f))
    }

    // ---- rotate bar

    private val one = PotVector(1f, 1f, 1f)
    private fun bar(position: PotVector, rotation: PotRotation, min: PotVector, max: PotVector, toward: PotVector?, scale: PotVector = one) =
        RotateBarPlace.at(position, rotation, min, max, scale, toward, 0.02f, 0.05f)!!

    @Test fun theBarIsAtTheFrontEdgeOfTheFootprintPlusAMargin() {
        // The Magic Tree's crown is much wider than its trunk: the bar clears the whole footprint.
        val min = PotVector(-0.45f, 0f, -0.40f); val max = PotVector(0.45f, 1.05f, 0.42f)
        val at = bar(PotVector(0f, 0f, -1.6f), PotRotation(), min, max, PotVector(0f, 1.5f, 0f))
        assertEquals(-1.6f + 0.42f + 0.05f, at.position.z, 1e-5f); assertEquals(0f, at.position.x, 1e-5f)
        assertEquals(0.02f, at.position.y, 1e-5f); assertEquals(0f, at.yaw, 1e-5f)
        // No player place: the front (+z), as in the Workspace.
        assertEquals(at.position, bar(PotVector(0f, 0f, -1.6f), PotRotation(), min, max, null).position)
    }

    @Test fun theBarIsOnTheSideThatFacesThePlayerAndNeverInsideTheModel() {
        val min = PotVector(-0.30f, 0f, -0.10f); val max = PotVector(0.30f, 0.6f, 0.10f)
        val centre = PotVector(1f, 0f, -1f)
        for (turn in 0 until 36 step 3) for (side in 0 until 360 step 30) {
            val rotation = PlantYaw.turned(PotRotation(), turn)
            val a = Math.toRadians(side.toDouble())
            val player = PotVector(centre.x + 2f * Math.sin(a).toFloat(), 1.5f, centre.z + 2f * Math.cos(a).toFloat())
            val at = bar(centre, rotation, min, max, player)
            val dx = at.position.x - centre.x; val dz = at.position.z - centre.z
            // On the line from the object to the player.
            assertEquals(Math.sin(a).toFloat(), dx / hypot(dx, dz), 1e-3f); assertEquals(Math.cos(a).toFloat(), dz / hypot(dx, dz), 1e-3f)
            // Outside the turned footprint: in the object's own axes the point is beyond the rectangle by the margin along the direction.
            val local = PlantYaw.rotate(PlantYaw.counter(rotation), PotVector(dx, 0f, dz))
            assertTrue("turn=$turn side=$side local=$local", abs(local.x) > 0.30f - 1e-4f || abs(local.z) > 0.10f - 1e-4f)
            assertEquals(Math.toDegrees(a), (Math.toDegrees(at.yaw.toDouble()) + 360.0) % 360.0, 0.1)
        }
    }

    @Test fun scaleIsAppliedAndUnusableBoundsGiveNoPlace() {
        val min = PotVector(-0.2f, 0.1f, -0.2f); val max = PotVector(0.2f, 0.5f, 0.2f)
        val at = bar(PotVector(), PotRotation(), min, max, null, PotVector(2f, 2f, 2f))
        assertEquals(0.4f + 0.05f, at.position.z, 1e-5f); assertEquals(0.2f + 0.02f, at.position.y, 1e-5f)
        assertNull(RotateBarPlace.at(PotVector(), PotRotation(), PotVector(Float.NaN, 0f, 0f), max, one, null, 0f, 0f))
        assertNull(RotateBarPlace.at(PotVector(), PotRotation(), max, min, one, null, 0f, 0f))
        // A player straight above the object gives no direction: the front.
        assertEquals(0.2f + 0.05f, bar(PotVector(), PotRotation(), min, max, PotVector(0f, 2f, 0.01f)).position.z, 1e-5f)
    }

    // ---- rotate bar in the Workspace volume (half size 1.0 x 0.96 x 0.64 m)

    private val half = PotVector(1f, 0.96f, 0.64f)
    private val margin = RotateBarPlace.SHARED_MARGIN_M
    // The Pomodoro Plant's measured bounds.
    private val pomodoroMin = PotVector(-0.11585305f, -0.14f, -0.069186375f); private val pomodoroMax = PotVector(0.11585305f, 0.14f, 0.069186375f)
    private fun workspaceBar(position: PotVector, rotation: PotRotation = PotRotation()): PotVector {
        val front = RotateBarPlace.at(position, rotation, pomodoroMin, pomodoroMax, one, null, 0.012f, margin)!!.position
        return RotateBarPlace.inVolume(front, position, rotation, pomodoroMin, pomodoroMax, one, half, 0.15f, margin)
    }
    private fun gap(at: PotVector, position: PotVector, rotation: PotRotation = PotRotation()) =
        RotateBarPlace.outside(at, position, rotation, pomodoroMin, pomodoroMax, one)

    @Test fun atEveryCorePlantsDefaultWorkspacePlaceTheBarIsInFrontAndInsideTheVolume() {
        for (type in listOf(SpatialObjectType.MAGIC_TREE, SpatialObjectType.TODO_TREE, SpatialObjectType.TOMATO_CLOCK)) {
            val position = CorePlantArrangement.pose(type, false).position
            // The widest core plant (the Magic Tree's crown, half depth 0.254 m) still leaves room at the default depth.
            val min = PotVector(-0.46f, -0.5f, -0.254f); val max = PotVector(0.46f, 0.5f, 0.254f)
            val front = RotateBarPlace.at(position, PotRotation(), min, max, one, null, 0.012f, margin)!!.position
            val at = RotateBarPlace.inVolume(front, position, PotRotation(), min, max, one, half, 0.15f, margin)
            assertEquals("$type", front.z, at.z, 1e-6f)
            assertTrue("$type", at.z <= half.z - 0.008f)
            assertEquals("$type", margin, RotateBarPlace.outside(at, position, PotRotation(), min, max, one), 1e-5f)
        }
        val pomodoro = CorePlantArrangement.pose(SpatialObjectType.TOMATO_CLOCK, false).position
        val at = workspaceBar(pomodoro)
        assertEquals(pomodoro.x, at.x, 1e-6f); assertEquals(pomodoro.z + pomodoroMax.z + margin, at.z, 1e-6f)
    }

    @Test fun aPlantSavedAtTheFrontOfTheVolumeGetsItsBarBesideItNeverInsideIt() {
        // The emulator profile's saved place: the plant's front is at the volume's front face.
        val saved = PotVector(0.29002303f, -0.82f, 0.5708136f)
        val at = workspaceBar(saved)
        assertTrue("gap=${gap(at, saved)}", gap(at, saved) >= margin - 0.001f)
        assertTrue(abs(at.x) <= half.x - 0.15f - 0.008f + 1e-6f); assertTrue(abs(at.z) <= half.z - 0.008f + 1e-6f)
        // Beside it, on the side nearer the middle of the volume, level with its front.
        assertTrue(at.x < saved.x + pomodoroMin.x); assertEquals(half.z - 0.008f, at.z, 1e-6f)
        // Turned 30 degrees it is still outside the turned footprint.
        val turned = PlantYaw.turned(PotRotation(), 3)
        val atTurned = workspaceBar(saved, turned)
        assertTrue("gap=${gap(atTurned, saved, turned)}", gap(atTurned, saved, turned) >= margin - 0.001f)
        // A plant in the front corner with no room on either side keeps the bar in front, held inside the volume.
        val narrow = PotVector(0.2f, 0.96f, 0.64f)
        val front = RotateBarPlace.at(PotVector(0f, -0.82f, 0.57f), PotRotation(), pomodoroMin, pomodoroMax, one, null, 0.012f, margin)!!.position
        val held = RotateBarPlace.inVolume(front, PotVector(0f, -0.82f, 0.57f), PotRotation(), pomodoroMin, pomodoroMax, one, narrow, 0.15f, margin)
        assertEquals(0f, held.x, 1e-6f); assertEquals(narrow.z - 0.008f, held.z, 1e-6f)
        // One step short of the front: room in front, the bar stays in front.
        val back = PotVector(0.29f, -0.82f, 0.53f)
        assertEquals(back.x, workspaceBar(back).x, 1e-6f)
    }
}
