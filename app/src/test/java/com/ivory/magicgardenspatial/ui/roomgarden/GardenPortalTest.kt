package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.PotVector
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** v1.1 portal: pure placement and timing. */
class GardenPortalTest {
    private val t = GardenPortalTuning

    @Test fun thePortalIsOnePointFiveMetresAheadBetweenChestAndEyeHeightFacingThePlayer() {
        val head = PotVector(0.3f, 1.62f, 0.4f)
        val p = GardenPortalPlan.place(head, null)
        assertEquals(0.3f, p.centre.x, 1e-5f); assertEquals(0.4f - 1.5f, p.centre.z, 1e-5f)
        assertEquals(1.62f - t.BELOW_EYE_M, p.centre.y, 1e-5f)
        assertEquals("Straight ahead is -z, so the disc faces +z", 0f, p.yaw, 1e-5f)
        assertEquals(1.2f, t.DIAMETER_M, 0f)
        // The whole disc is between knee and a little above the head.
        assertTrue(p.centre.y - t.DIAMETER_M / 2 > 0.6f && p.centre.y + t.DIAMETER_M / 2 < 2.2f)
    }

    @Test fun whenLeavingItAppearsWhereThePlayerLooks() {
        val head = PotVector(0f, 1.6f, 0f)
        for ((button, yawDeg) in listOf(PotVector(0.35f, 1.3f, -1.4f) to null, PotVector(2f, 1f, 0f) to -90.0, PotVector(-2f, 1f, 0f) to 90.0, PotVector(0f, 1f, 2f) to 180.0)) {
            val p = GardenPortalPlan.place(head, button)
            assertEquals(1.5f, hypot(p.centre.x - head.x, p.centre.z - head.z), 1e-4f)
            assertEquals(1.6f - t.BELOW_EYE_M, p.centre.y, 1e-5f)
            // The disc's front (+z turned by yaw) points back at the head.
            val fx = kotlin.math.sin(p.yaw); val fz = kotlin.math.cos(p.yaw)
            assertEquals(head.x - p.centre.x, fx * 1.5f, 1e-3f); assertEquals(head.z - p.centre.z, fz * 1.5f, 1e-3f)
            if (yawDeg != null) assertEquals(yawDeg, Math.toDegrees(p.yaw.toDouble()).let { if (abs(it + 180.0) < 0.01) 180.0 else it }, 0.01)
        }
        // A target on the head itself, or not a number, gives straight ahead.
        assertEquals(GardenPortalPlan.place(head, null), GardenPortalPlan.place(head, PotVector(0f, 0.2f, 0.01f)))
        assertEquals(GardenPortalPlan.place(head, null), GardenPortalPlan.place(head, PotVector(Float.NaN, 0f, 0f)))
    }

    @Test fun anImplausibleOrMissingHeadNeverGivesAPlaceThatIsNotANumber() {
        for (head in listOf(null, PotVector(Float.NaN, 1.6f, 0f), PotVector(0f, Float.POSITIVE_INFINITY, 0f), PotVector(0f, 0.1f, 0f), PotVector(0f, 9f, 0f))) {
            val p = GardenPortalPlan.place(head, null)
            assertTrue(p.centre.x.isFinite() && p.centre.y.isFinite() && p.centre.z.isFinite() && p.yaw.isFinite())
            assertEquals(t.NOMINAL_EYE_M - t.BELOW_EYE_M, p.centre.y, 1e-5f)
        }
    }

    @Test fun aSpinIsMadeOfPartsOfAtMostAThirdOfATurn() {
        for ((turns, seconds, acceleration) in listOf(Triple(10f, 32f, 1f), Triple(2.5f, 0.88f, 4f), Triple(0.2f, 1f, 1f), Triple(10f / 3f, 32f, 1f))) {
            val parts = GardenPortalPlan.spin(turns, seconds, acceleration)
            assertTrue(parts.isNotEmpty())
            assertEquals(0f, parts.first().fromDeg, 0f); assertEquals(turns * 360f, parts.last().toDeg, 0.01f)
            assertEquals(seconds, parts.sumOf { it.seconds.toDouble() }.toFloat(), 1e-3f)
            parts.zipWithNext().forEach { (a, b) -> assertEquals(a.toDeg, b.fromDeg, 1e-3f) }
            for (part in parts) { assertTrue(part.toDeg - part.fromDeg in 0.1f..120.001f); assertTrue(part.seconds > 0f) }
            if (acceleration > 1f) {
                assertEquals("The last part is that many times faster", acceleration, parts.first().seconds / parts.last().seconds, 0.01f)
                parts.zipWithNext().forEach { (a, b) -> assertTrue(b.seconds < a.seconds) }
            } else assertEquals(parts.first().seconds, parts.last().seconds, 1e-5f)
        }
        val back = GardenPortalPlan.spin(1f, 3f, clockwise = true)
        assertEquals(-360f, back.last().toDeg, 0.01f)
        assertTrue(GardenPortalPlan.spin(0f, 1f).isEmpty()); assertTrue(GardenPortalPlan.spin(1f, 0f).isEmpty()); assertTrue(GardenPortalPlan.spin(Float.NaN, 1f).isEmpty())
    }

    @Test fun theAddedWaitIsAboutOneSecondEachWay() {
        assertTrue("entering: ${t.ENTER_GATE_MS}", t.ENTER_GATE_MS in 900L..1200L)
        assertTrue("leaving: ${t.LEAVE_TOTAL_MS}", t.LEAVE_TOTAL_MS in 900L..1100L)
        assertEquals(1200L, t.OPEN_MS)
        assertTrue("closing takes about 0.8 s", t.LEAVE_CLOSE_MS in 700L..850L)
        assertTrue(t.SETTLE_MS >= 100L && t.LEAVE_SETTLE_MS >= 80L) // A tween is never started on an entity made in the same frame.
    }

    @Test fun thePassWaitsForTheGardenAndForTheOpeningButNeverForever() {
        val open = t.ENTER_GATE_MS - t.SETTLE_MS
        assertFalse(GardenPortalPlan.pass(open, gardenReady = false, livedMs = 5_000))
        assertFalse("Not before the portal has opened", GardenPortalPlan.pass(open - 1, gardenReady = true, livedMs = open))
        assertTrue(GardenPortalPlan.pass(open, gardenReady = true, livedMs = open + t.SETTLE_MS))
        assertTrue("It never stays when loading hangs", GardenPortalPlan.pass(0, gardenReady = false, livedMs = t.MAX_MS))
    }

    @Test fun sparklesAreSpreadAroundTheRim() {
        val sparks = GardenPortalPlan.sparks(t.SPARKS)
        assertEquals(t.SPARKS, sparks.size); assertEquals(t.SPARKS, sparks.map { it.angleDeg }.distinct().size)
        assertTrue(sparks.all { it.delay in 0f..1f }); assertTrue(sparks.map { it.delay }.distinct().size > t.SPARKS / 2)
        val (x, y) = GardenPortalPlan.rim(90f, 0.6f)
        assertEquals(0f, x, 1e-5f); assertEquals(0.6f, y, 1e-5f)
        assertTrue(GardenPortalPlan.sparks(0).isEmpty())
    }
}
