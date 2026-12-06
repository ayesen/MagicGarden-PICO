package com.ivory.magicgardenspatial.ui.roomgarden

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.hypot

class GardenArrivalTest {
    private val t = GardenArrivalTuning

    @Test fun firstPlantStartsAfterTheSettleTime() {
        assertEquals(1_000 + GardenArrivalPlan.SETTLE_MS, GardenArrivalPlan.startAt(1_000, null))
    }

    @Test fun plantsReadyTogetherStartOneAfterAnother() {
        val first = GardenArrivalPlan.startAt(1_000, null)
        val second = GardenArrivalPlan.startAt(1_010, first)
        val third = GardenArrivalPlan.startAt(1_020, second)
        assertEquals(first + t.GROW_STAGGER_MS, second)
        assertEquals(second + t.GROW_STAGGER_MS, third)
    }

    @Test fun aPlantThatIsReadyLateDoesNotWaitForTheStagger() {
        val first = GardenArrivalPlan.startAt(1_000, null)
        assertEquals(9_000 + GardenArrivalPlan.SETTLE_MS, GardenArrivalPlan.startAt(9_000, first))
    }

    @Test fun starsStandOutsideThePlantAndInsideItsHeight() {
        for (count in listOf(t.BURST_STARS, t.SEND_OFF_STARS)) {
            val spots = GardenArrivalPlan.spots(count)
            assertEquals(count, spots.size)
            assertEquals(count, spots.map { it.angleDeg }.distinct().size)
            for (spot in spots) {
                assertTrue(spot.height in 0f..0.7f)
                assertTrue(spot.delay in 0f..1f)
                val (x, z) = GardenArrivalPlan.offset(spot, 0.2f, 0.2f, 0.05f)
                assertEquals(0.25f, hypot(x, z), 0.0001f)
            }
        }
        assertTrue(GardenArrivalPlan.spots(0).isEmpty())
    }

    @Test fun theWaitEndsWithTheFirstPlantOrAnyReasonToStop() {
        fun waiting(ready: Boolean = true, shown: Boolean = true, painting: Boolean = false, failed: Boolean = false,
            begun: Boolean = false, settled: Boolean = false, ms: Long = 0) = GardenArrivalPlan.waiting(ready, shown, painting, failed, begun, settled, ms)
        assertTrue(waiting())
        assertFalse(waiting(ready = false))
        assertFalse(waiting(shown = false))
        assertFalse(waiting(painting = true))
        assertFalse(waiting(failed = true))
        assertFalse(waiting(begun = true))
        assertFalse(waiting(settled = true))
        assertTrue(waiting(ms = t.WAIT_MAX_MS - 1))
        assertFalse(waiting(ms = t.WAIT_MAX_MS))
    }

    @Test fun theHintComesOnlyAfterTwoSecondsOfWaiting() {
        assertFalse(GardenArrivalPlan.hint(true, t.WAIT_HINT_AFTER_MS - 1))
        assertTrue(GardenArrivalPlan.hint(true, t.WAIT_HINT_AFTER_MS))
        assertFalse(GardenArrivalPlan.hint(false, 10_000))
        assertEquals(2_000, t.WAIT_HINT_AFTER_MS)
    }

    @Test fun tuningKeepsTheTransitionShortAndThePlantVisible() {
        assertTrue(t.SEND_OFF_HOLD_MS in 200..1_000)
        assertTrue(t.GROW_START_SCALE > 0f && t.GROW_START_SCALE < 0.5f)
        assertTrue(t.GROW_OVERSHOOT >= 1f && t.GROW_OVERSHOOT <= 1.15f)
        // Three plants ready at once have all grown within two seconds.
        assertTrue(GardenArrivalPlan.SETTLE_MS + 2 * t.GROW_STAGGER_MS + t.GROW_MS <= 2_000)
    }
}
