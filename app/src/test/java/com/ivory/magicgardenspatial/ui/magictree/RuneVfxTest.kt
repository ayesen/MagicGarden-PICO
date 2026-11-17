package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.PlantReward
import com.ivory.magicgardenspatial.domain.progression.PlantRewardConfiguration
import com.ivory.magicgardenspatial.domain.progression.PlantRewardStage
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.After
import org.junit.Test

class RuneVfxTest {
    private val h = RuneRingGeometry.SUN_HALF_DEG
    @After fun clearPreview() = RuneVfxPreview.reset()

    // ---------------------------------------------------------------- mapping
    private fun charge(owner: ProductivityRewards, id: String) = owner.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(owner: ProductivityRewards) = owner.claimReward(owner.state.value.currentStage!!.id)
    private fun owner(required: Int): ProductivityRewards {
        val o = ProductivityRewards(PlantRewardConfiguration(listOf(PlantRewardStage("rune_test", required, listOf(PlantReward.UpgradeMagicIvyCapacity(3))))))
        charge(o, "first"); claim(o); charge(o, "second"); charge(o, "third"); claim(o)
        return o
    }

    @Test fun freshPlayerIsDormant() {
        val t = RuneVisualTarget.from(MagicTreePresentation.from(ProductivityRewards().state.value))
        assertEquals(RuneVisualKind.Dormant, t.kind); assertEquals(0.0, t.sweepDeg, 0.0)
    }

    @Test fun sweepIsThirtySixDegreesPerSegmentFill() {
        for (required in 1..5) for (energy in 0..required) {
            val o = owner(required); repeat(energy) { charge(o, "n$it") }
            val p = MagicTreePresentation.from(o.state.value)
            val t = RuneVisualTarget.from(p)
            when {
                energy == 0 -> assertEquals(RuneVisualKind.Dormant, t.kind)
                energy == required -> { assertEquals(RuneVisualKind.Ready, t.kind); assertEquals(360.0, t.sweepDeg, 0.0) }
                else -> { assertEquals(RuneVisualKind.Partial, t.kind); assertEquals(360.0 * p.progressFraction, t.sweepDeg, 1e-9) }
            }
        }
    }

    @Test fun unavailableKeepsLastNumbersAndCompleteIsSteady() {
        val o = owner(3); charge(o, "one")
        val u = RuneVisualTarget.from(MagicTreePresentation.from(o.state.value, progressionAvailable = false))
        assertEquals(RuneVisualKind.Unavailable, u.kind); assertEquals(120.0, u.sweepDeg, 1e-9)
        var guard = 0
        while (!o.state.value.completed && guard++ < 20) {
            if (o.state.value.bottle?.awaitingRewardClaim == true) claim(o) else charge(o, "c$guard")
        }
        assertTrue(o.state.value.completed)
        val c = RuneVisualTarget.from(MagicTreePresentation.from(o.state.value))
        assertEquals(RuneVisualKind.Complete, c.kind)
    }

    // ---------------------------------------------------------------- geometry
    @Test fun annulusIsClosedWithoutSeam() {
        val ring = RuneRingGeometry.annulus()
        assertTrue(ring.closed); assertEquals(192, ring.vertexCount); assertEquals(192, ring.triangleCount)
        assertEquals(360.0, RuneRingGeometry.coverageDeg(ring), 0.0)
        assertTrue(ring.indices.all { it in 0 until ring.vertexCount })
        assertTrue(ring.alphas.all { it == 1f })
    }

    @Test fun uvTopIsImageTopAndAnglesRunClockwiseFromPlusY() {
        val ring = RuneRingGeometry.annulus()
        val d = RuneRingGeometry.DIAMETER_M
        val outer = RuneRingGeometry.OUTER_FRACTION * RuneRingGeometry.HALF_WIDTH_M
        val (u, v) = ring.uv(1) // angle 0, outer radius
        assertEquals(0.5f, u, 1e-6f); assertEquals(0.5f + outer / d, v, 1e-6f)
        val k = ring.angles.indexOfFirst { abs(it - 90.0) < 1e-9 }
        val (x, y, _) = ring.position(2 * k + 1)
        assertTrue(x > 0.1f); assertEquals(0f, y, 1e-6f) // 3 o'clock is +X: clockwise from 12.
        for (i in 0 until ring.vertexCount) {
            val (px, py, _) = ring.position(i); val (pu, pv) = ring.uv(i)
            assertEquals(0.5f + px / d, pu, 1e-6f); assertEquals(0.5f + py / d, pv, 1e-6f)
            val r = hypot(px, py) / RuneRingGeometry.HALF_WIDTH_M
            assertTrue(abs(r - RuneRingGeometry.INNER_FRACTION) < 1e-4 || abs(r - RuneRingGeometry.OUTER_FRACTION) < 1e-4)
        }
    }

    @Test fun sunLightsWholeFirstThenFrontFollowsSweep() {
        assertNull(RuneRingGeometry.litRange(0.0))
        for (s in listOf(0.5, 3.6, 7.9)) assertEquals(RuneRingGeometry.LitRange(-h, h, false, 0.0), RuneRingGeometry.litRange(s))
        assertEquals(RuneRingGeometry.LitRange(-h, 12.0, false, 4.0), RuneRingGeometry.litRange(12.0))
        assertEquals(RuneRingGeometry.LitRange(-h, 126.0, false, RuneRingGeometry.FRONT_RAMP_DEG), RuneRingGeometry.litRange(126.0))
        assertEquals(360.0 - h, RuneRingGeometry.litRange(355.0)!!.endDeg, 0.0)
        assertTrue(RuneRingGeometry.litRange(360.0)!!.closed)
    }

    @Test fun partialCoverageIsExactWithSoftFront() {
        for (s in listOf(36.0, 72.0, 126.0, 129.6, 216.0, 300.0)) {
            val range = RuneRingGeometry.litRange(s)!!
            val band = RuneRingGeometry.lit(range)
            assertEquals(s + h, RuneRingGeometry.coverageDeg(band), 0.5)
            assertEquals(-h, band.angles.first(), 1e-9); assertEquals(s, band.angles.last(), 1e-9)
            val n = band.angles.size
            assertEquals(0f, band.alphas[2 * (n - 1)], 1e-6f)
            val rampStart = band.angles.indexOfFirst { abs(it - (s - RuneRingGeometry.FRONT_RAMP_DEG)) < 1e-9 }
            assertTrue(rampStart > 0); assertEquals(1f, band.alphas[2 * rampStart], 1e-6f)
            for (k in rampStart until n - 1) assertTrue(band.alphas[2 * k] >= band.alphas[2 * (k + 1)])
            // Last vertex angle sits on the fill front.
            val (x, y, _) = band.position(2 * (n - 1) + 1)
            val angle = (Math.toDegrees(atan2(x.toDouble(), y.toDouble())) + 360) % 360
            assertEquals(s, angle, 1e-3)
        }
    }

    @Test fun pulseWindowFadesAtBothEnds() {
        val w = RuneRingGeometry.pulseWindow(90.0)
        assertEquals(0f, w.alphas.first(), 1e-6f); assertEquals(0f, w.alphas.last(), 1e-6f)
        val core = w.angles.indices.filter { w.angles[it] in 87.0..93.0 }
        assertTrue(core.isNotEmpty()); core.forEach { assertEquals(1f, w.alphas[2 * it], 1e-6f) }
    }

    @Test fun sparkTextureIsDeterministicCentredAndTransparentAtTheBorder() {
        val a = RuneSparkTexture.pixels(); val b = RuneSparkTexture.pixels()
        assertArrayEquals(a, b)
        val n = RuneSparkTexture.SIZE
        fun alpha(x: Int, y: Int) = a[y * n + x] ushr 24
        for (i in 0 until n) { assertEquals(0, alpha(i, 0)); assertEquals(0, alpha(i, n - 1)); assertEquals(0, alpha(0, i)); assertEquals(0, alpha(n - 1, i)) }
        assertTrue(alpha(n / 2, n / 2) > 200)
        assertEquals(alpha(n / 2 - 8, n / 2), alpha(n - 1 - (n / 2 - 8), n / 2))
    }

    // ---------------------------------------------------------------- planner
    private fun partial(deg: Double) = RuneVisualTarget(RuneVisualKind.Partial, deg)

    @Test fun firstBindSnapsWithoutAnimation() {
        val p = RuneVfxPlanner()
        p.retarget(partial(126.0), 1_000)
        val f = p.frame(1_000)
        assertFalse(f.animating); assertEquals(126.0, f.lit!!.endDeg, 0.0); assertEquals(126.0, f.sparkDeg!!, 0.0)
        assertNull(f.pulseDeg); assertEquals(RuneVfxStyle.OverlayOpacity, f.overlayOpacity)
    }

    @Test fun increaseAnimatesQuantizedAndSettlesExactly() {
        val p = RuneVfxPlanner(); p.retarget(partial(72.0), 0)
        p.retarget(partial(129.6), 100)
        assertTrue(p.active(100))
        val fronts = (100L..750L step 33).map { p.frame(it).lit!!.endDeg }
        assertTrue(fronts.zipWithNext().all { (a, b) -> b >= a })
        fronts.dropLast(1).forEach { assertEquals(0.0, it % RuneVfxPlanner.QUANTUM_DEG, 1e-9) }
        val end = p.frame(100 + RuneVfxPlanner.DURATION_MS)
        assertEquals(129.6, end.lit!!.endDeg, 1e-9); assertFalse(end.animating); assertFalse(p.active(100 + RuneVfxPlanner.DURATION_MS + 1))
    }

    @Test fun smallGainsUseAtLeastThreeHundredMs() {
        val p = RuneVfxPlanner(); p.retarget(partial(72.0), 0)
        p.retarget(partial(75.6), 0)
        assertTrue(p.active(299)); assertFalse(p.active(400))
    }

    @Test fun retargetContinuesFromDisplayedValue() {
        val p = RuneVfxPlanner(); p.retarget(partial(36.0), 0)
        p.retarget(partial(108.0), 0)
        val mid = p.displayedDeg(200)
        assertTrue(mid > 36.0 && mid < 108.0)
        p.retarget(partial(180.0), 200)
        assertEquals(mid, p.displayedDeg(200), 1e-9)
        assertEquals(180.0, p.frame(200 + RuneVfxPlanner.DURATION_MS).lit!!.endDeg, 1e-9)
    }

    @Test fun decreaseWithoutClaimSnaps() {
        val p = RuneVfxPlanner(); p.retarget(partial(216.0), 0)
        p.retarget(RuneVisualTarget(RuneVisualKind.Dormant, 0.0), 10)
        val f = p.frame(10)
        assertNull(f.lit); assertFalse(f.animating); assertNull(f.sparkDeg)
    }

    @Test fun visibilitySnapNeverReplaysGains() {
        val p = RuneVfxPlanner(); p.retarget(partial(36.0), 0)
        p.retarget(partial(180.0), 50, snap = true)
        assertFalse(p.active(50)); assertEquals(180.0, p.frame(50).lit!!.endDeg, 0.0)
    }

    @Test fun sunPulseIsTheFirstMilestoneAndBoundariesFlash() {
        val p = RuneVfxPlanner(); p.retarget(RuneVisualTarget(RuneVisualKind.Dormant, 0.0), 0)
        p.retarget(partial(108.0), 1_000)
        val first = p.frame(1_000)
        assertEquals(0.0, first.pulseDeg!!, 0.0)
        assertEquals(RuneRingGeometry.LitRange(-h, h, false, 0.0), RuneRingGeometry.litRange(5.0))
        // Moon at 90° pulses before the animation ends; 36° and 72° flash the spark.
        val frames = (1_000L..1_650L step 10).map { p.frame(it) }
        assertTrue(frames.any { it.pulseDeg == 90.0 && it.pulseOpacity > 0f })
        assertTrue(frames.any { it.sparkScale > 1.2f })
        assertFalse(p.frame(2_000).animating)
    }

    @Test fun readyShimmersOnlyAfterTheSweepCloses() {
        val p = RuneVfxPlanner(); p.retarget(partial(324.0), 0)
        p.retarget(RuneVisualTarget(RuneVisualKind.Ready, 360.0), 0)
        val moving = p.frame(100)
        assertFalse(moving.shimmer); assertFalse(moving.lit!!.closed)
        val done = p.frame(1_000)
        assertTrue(done.shimmer); assertTrue(done.lit!!.closed); assertNull(done.sparkDeg)
        assertEquals(360.0, (p.frame(1_000).lit!!.endDeg), 0.0)
    }

    @Test fun unavailableFreezesSweepAndCrossFades() {
        val p = RuneVfxPlanner(); p.retarget(partial(72.0), 0)
        p.retarget(partial(216.0), 0)
        val frozen = p.displayedDeg(200)
        p.retarget(RuneVisualTarget(RuneVisualKind.Unavailable, 216.0), 200)
        assertTrue(p.active(250))
        val f = p.frame(200 + RuneVfxPlanner.FADE_MS)
        assertEquals(frozen, f.lit!!.endDeg, 1e-9)
        assertEquals(RuneVfxStyle.Unavailable, f.litTint); assertEquals(0f, f.overlayOpacity); assertNull(f.sparkDeg)
        assertFalse(f.shimmer)
        val d = RuneVfxStyle.DefaultDormant
        assertEquals(d.opacity * RuneVfxStyle.UnavailableBaseFactor, f.baseOpacity, 1e-6f)
        assertFalse(p.active(200 + RuneVfxPlanner.FADE_MS + 1))
    }

    @Test fun completeIsASteadyWarmRing() {
        val p = RuneVfxPlanner(); p.retarget(RuneVisualTarget(RuneVisualKind.Complete, 360.0), 0)
        val f = p.frame(0)
        assertTrue(f.lit!!.closed); assertEquals(RuneVfxStyle.Complete, f.litTint)
        assertFalse(f.shimmer); assertEquals(0f, f.overlayOpacity); assertFalse(f.animating)
    }

    @Test fun idlePlannerProducesIdenticalFrames() {
        val p = RuneVfxPlanner(); p.retarget(partial(126.0), 0)
        assertEquals(p.frame(10), p.frame(5_000))
    }

    // ---------------------------------------------------------------- D8 preview
    @Test fun previewAppliesOnlyWhenAllowedAndForItsEpoch() {
        val live = RuneVisualTarget(RuneVisualKind.Partial, 72.0)
        RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, "e1")
        val s = RuneVfxPreview.state.value
        assertEquals(live, RuneVfxPreview.resolve(live, s, allowed = false, epoch = "e1"))
        assertEquals(live, RuneVfxPreview.resolve(live, s, allowed = true, epoch = "e2"))
        assertEquals(RuneVisualKind.Ready, RuneVfxPreview.resolve(live, s, allowed = true, epoch = "e1").kind)
        assertEquals(RuneVfxStyle.DefaultDormant, RuneVfxPreview.dormant(s, allowed = false, epoch = "e1"))
        RuneVfxPreview.reset()
        assertEquals(live, RuneVfxPreview.resolve(live, RuneVfxPreview.state.value, allowed = true, epoch = "e1"))
    }

    @Test fun previewStepsOneSegmentAtATimeToReady() {
        repeat(9) { RuneVfxPreview.stepSegment("e") }
        assertEquals(RuneVfxPreview.Mode.Partial, RuneVfxPreview.state.value.mode)
        assertEquals(0.9, RuneVfxPreview.state.value.fraction, 1e-9)
        RuneVfxPreview.stepSegment("e")
        assertEquals(RuneVfxPreview.Mode.Ready, RuneVfxPreview.state.value.mode)
        RuneVfxPreview.cycleDormant("e")
        assertNotEquals(RuneVfxStyle.DefaultDormant, RuneVfxPreview.state.value.dormant)
    }

    // ---------------------------------------------------------------- packaged asset
    @Test fun packagedRingTextureMatchesTheApprovedRuntimeTexture() {
        val file = File("src/main/assets/textures/magictree/MagicTree_RuneRing_bw.runtime.1024.png")
        assertTrue(file.isFile); assertEquals(863_112L, file.length())
        val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("8caab00a7f9662f8fd24693baa4a63a1a1d53c5fb5d6a89236298f61196122c1", hash)
        val bytes = file.readBytes()
        fun int(o: Int) = ((bytes[o].toInt() and 255) shl 24) or ((bytes[o + 1].toInt() and 255) shl 16) or ((bytes[o + 2].toInt() and 255) shl 8) or (bytes[o + 3].toInt() and 255)
        assertEquals(1024, int(16)); assertEquals(1024, int(20)) // IHDR width/height
    }
}
