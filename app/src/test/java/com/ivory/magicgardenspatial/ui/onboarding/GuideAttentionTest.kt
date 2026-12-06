package com.ivory.magicgardenspatial.ui.onboarding

import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingStep
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** v1.1 attention cues: pure target projection, pulse and glow envelopes, star shape and sparkle layout. */
class GuideAttentionTest {
    private fun target(step: OnboardingStep, magic: Boolean = true, todo: Boolean = false, timer: Boolean = false, ticked: Boolean = false) =
        GuideAttention.target(step, magic, todo, timer, ticked)

    @Test fun claimStepsHighlightTheButtonOnlyWhileThePanelIsOpen() {
        for (step in listOf(OnboardingStep.GiftSeed, OnboardingStep.Claim)) {
            assertEquals(GuideTarget.ClaimSeed, target(step, magic = true))
            // Collapsed: the compact summary carries the panel pulse; nothing else is highlighted.
            assertNull(target(step, magic = false))
        }
    }

    @Test fun todoStepsFollowThePlayerFromTheTreeIntoItsPanel() {
        assertEquals(GuideTarget.TodoTree, target(OnboardingStep.MeetTodo))
        assertEquals(GuideTarget.AddTask, target(OnboardingStep.AddTask, todo = true))
        assertEquals(GuideTarget.TodoTree, target(OnboardingStep.AddTask, todo = false))
        assertEquals(GuideTarget.TickTask, target(OnboardingStep.CompleteTask, todo = true))
        assertEquals(GuideTarget.TodoTree, target(OnboardingStep.CompleteTask, todo = false))
        // Every task ticked but the tutorial still open: the card asks for one more task.
        assertEquals(GuideTarget.AddTask, target(OnboardingStep.CompleteTask, todo = true, ticked = true))
    }

    @Test fun pomodoroSparklesEndWhenItsPanelOpens() {
        assertEquals(GuideTarget.PomodoroPlant, target(OnboardingStep.MeetPomodoro))
        assertNull(target(OnboardingStep.MeetPomodoro, timer = true))
    }

    @Test fun stepsAnsweredOnTheCardHaveNoTarget() {
        for (step in listOf(OnboardingStep.Welcome, OnboardingStep.WhatsNext, OnboardingStep.Done))
            for (magic in listOf(true, false)) for (todo in listOf(true, false)) assertNull("$step", target(step, magic, todo))
        // v1.1: the Ivy card points to the system button (garden entry in the Workspace, Inventory in the garden).
        for (magic in listOf(true, false)) assertEquals(GuideTarget.GardenButton, target(OnboardingStep.DrawIvy, magic, false))
        assertNull(GuideTarget.GardenButton.plant)
    }

    @Test fun everyStepIsCoveredAndOnlyThePlantsToOpenGetSparkles() {
        for (step in OnboardingStep.entries) target(step) // Exhaustive `when`: must not throw.
        assertEquals(SpatialObjectType.TODO_TREE, GuideTarget.TodoTree.plant)
        assertEquals(SpatialObjectType.TOMATO_CLOCK, GuideTarget.PomodoroPlant.plant)
        for (inPanel in listOf(GuideTarget.ClaimSeed, GuideTarget.AddTask, GuideTarget.TickTask)) assertNull(inPanel.plant)
        assertTrue(GuideTarget.entries.none { it.plant == SpatialObjectType.MAGIC_TREE })
    }

    @Test fun pulseRisesFallsAndSettlesAtZero() {
        val period = GuideAttentionTuning.PULSE_PERIOD_MS
        val total = GuideAttention.pulseDurationMs
        assertEquals(GuideAttentionTuning.PULSE_COUNT * period, total)
        assertEquals(0f, GuideAttention.pulse(0), 0f)
        assertEquals(0f, GuideAttention.pulse(-5), 0f)
        assertEquals(0f, GuideAttention.pulse(total), 0f)
        assertEquals(0f, GuideAttention.pulse(total + 60_000), 0f)
        for (n in 0 until GuideAttentionTuning.PULSE_COUNT) {
            assertEquals("peak $n", 1f, GuideAttention.pulse(n * period + period / 2), 1e-3f)
            if (n > 0) assertEquals("trough $n", 0f, GuideAttention.pulse(n * period), 1e-3f)
        }
        var previous = 0f
        for (ms in 0..period / 2 step 20) { val s = GuideAttention.pulse(ms); assertTrue(s >= previous - 1e-6f); previous = s }
        for (ms in 0..total + 100 step 7) assertTrue(GuideAttention.pulse(ms) in 0f..1f)
    }

    @Test fun targetGlowKeepsRepeatingTheSameSoftWave() {
        val period = GuideAttentionTuning.TARGET_GLOW_PERIOD_MS
        assertEquals(0f, GuideAttention.glow(0), 0f)
        assertEquals(0f, GuideAttention.glow(-1), 0f)
        for (n in 0L..40L) {
            assertEquals("peak $n", 1f, GuideAttention.glow(n * period + period / 2), 1e-3f)
            assertEquals("trough $n", 0f, GuideAttention.glow((n + 1) * period), 1e-3f)
        }
        for (ms in 0..period * 3 step 11) assertTrue(GuideAttention.glow(ms) in 0f..1f)
    }

    @Test fun tuningStaysSubtle() {
        val t = GuideAttentionTuning
        assertTrue("a few seconds", GuideAttention.pulseDurationMs in 2_000..6_000)
        assertTrue(t.PULSE_BORDER_ALPHA in 0f..1f)
        // The wash sits under the card text; keep it faint so text contrast is unaffected.
        assertTrue(t.PULSE_WASH_ALPHA <= 0.12f)
        // The target glow is no stronger than the panel pulse and stays inside the 12 dp gaps between controls.
        assertTrue(t.TARGET_GLOW_ALPHA in 0f..t.PULSE_BORDER_ALPHA)
        assertTrue(t.TARGET_GLOW_DP * 3 <= 12f)
        assertTrue(t.TARGET_GLOW_PERIOD_MS >= 1000)
        assertTrue(t.SPARKLE_COUNT in 1..GuideSparkleLayout.MAX)
        assertTrue(t.SPARKLE_SIZE_M in 0.005f..0.04f)
        assertTrue(t.SPARKLE_DRIFT_M in 0f..0.03f)
        assertTrue(t.SPARKLE_GAP_M > 0f)
        assertTrue(t.SPARKLE_TWINKLE_MIN_SCALE in 0.2f..1f)
        assertTrue(t.SPARKLE_OPACITY in 0f..1f)
    }

    @Test fun starHasFourTipsOnTheAxesAndForwardFacingTriangles() {
        val p = GuideStarGeometry.points
        val n = GuideStarGeometry.vertexCount
        assertEquals(9, n)
        val xs = (0 until n).map { p[2 * it] }
        val ys = (0 until n).map { p[2 * it + 1] }
        assertEquals(0f, xs[GuideStarGeometry.CENTRE], 0f); assertEquals(0f, ys[GuideStarGeometry.CENTRE], 0f)
        for (i in 0 until 8) {
            val radius = hypot(xs[i], ys[i])
            if (i % 2 == 0) {
                assertEquals("tip $i", 0.5f, radius, 1e-6f)
                assertTrue("tip $i lies on an axis", abs(xs[i]) < 1e-6f || abs(ys[i]) < 1e-6f)
            } else assertEquals("waist $i", 0.5f * GuideStarGeometry.WAIST, radius, 1e-6f)
        }
        assertEquals(-0.5f, xs.min(), 1e-6f); assertEquals(0.5f, xs.max(), 1e-6f)
        assertEquals(-0.5f, ys.min(), 1e-6f); assertEquals(0.5f, ys.max(), 1e-6f)
        val t = GuideStarGeometry.triangles
        assertEquals(24, t.size)
        for (i in t.indices step 3) {
            val (a, b, c) = Triple(t[i], t[i + 1], t[i + 2])
            assertTrue(listOf(a, b, c).all { it in 0 until n })
            val cross = (xs[b] - xs[a]) * (ys[c] - ys[a]) - (ys[b] - ys[a]) * (xs[c] - xs[a])
            assertTrue("triangle ${i / 3} is counter-clockwise", cross > 0f)
        }
        // Every outline vertex is used by exactly two triangles of the fan.
        for (v in 0 until 8) assertEquals(2, t.count { it == v })
    }

    @Test fun sparkleSpotsAreSpreadAroundAndAlongThePlant() {
        assertTrue(GuideSparkleLayout.spots(0).isEmpty())
        assertEquals(GuideSparkleLayout.MAX, GuideSparkleLayout.spots(99).size)
        for (count in 1..GuideSparkleLayout.MAX) {
            val spots = GuideSparkleLayout.spots(count)
            assertEquals(count, spots.size)
            for (spot in spots) { assertTrue(spot.height in 0.2f..1f); assertTrue(spot.angleDeg in 0f..360f); assertTrue(spot.slower >= 1f) }
            for (a in spots.indices) for (b in a + 1 until spots.size) {
                val turn = abs(spots[a].angleDeg - spots[b].angleDeg).let { if (it > 180f) 360f - it else it }
                assertTrue("stars $a and $b are apart", turn >= 40f)
                assertTrue(abs(spots[a].height - spots[b].height) >= 0.05f)
                assertNotEquals("stars $a and $b never move in step", spots[a].slower, spots[b].slower, 1e-3f)
            }
        }
    }
}
