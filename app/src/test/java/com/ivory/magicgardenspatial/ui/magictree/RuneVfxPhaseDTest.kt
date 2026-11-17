package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Rune VFX Phase D: Ready halo, release fade, claim seed celebration and DEV tuning. */
class RuneVfxPhaseDTest {
    private var now = 1_000_000L
    @Before fun clock() { RuneSeedCelebrations.clock = { now }; RuneSeedCelebrations.resetForTest() }
    @After fun clear() { RuneVfxPreview.reset(); RuneSeedCelebrations.resetForTest(); RuneSeedCelebrations.clock = { System.nanoTime() / 1_000_000 } }

    private val ready = RuneVisualTarget(RuneVisualKind.Ready, 360.0)
    private val dormant = RuneVisualTarget(RuneVisualKind.Dormant, 0.0)

    // ---------------------------------------------------------------- halo
    @Test fun readyHasBreathingHaloAddedToASteadyCrispGlow() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        val f = p.frame(0)
        assertTrue(f.shimmer)
        assertEquals(0.50f, f.haloOpacity, 1e-6f); assertEquals(0.40f, f.haloBreath, 1e-6f)
        assertEquals(0.39f, f.overlayOpacity, 1e-6f); assertEquals(0.03f, f.overlayBreath, 1e-6f)
        assertTrue(f.overlayBreath < f.haloBreath)
        assertFalse(f.animating); assertEquals(f, p.frame(9_000))
    }

    @Test fun haloIsReadyOnly() {
        for (t in listOf(RuneVisualTarget(RuneVisualKind.Partial, 126.0), dormant, RuneVisualTarget(RuneVisualKind.Complete, 360.0),
            RuneVisualTarget(RuneVisualKind.Unavailable, 126.0))) {
            val p = RuneVfxPlanner(); p.retarget(t, 0)
            val f = p.frame(0)
            assertEquals("$t", 0f, f.haloOpacity, 0f); assertEquals(0f, f.haloBreath, 0f); assertEquals(0f, f.overlayBreath, 0f)
        }
        // While the sweep is still closing toward Ready there is no halo yet.
        val p = RuneVfxPlanner(); p.retarget(RuneVisualTarget(RuneVisualKind.Partial, 324.0), 0); p.retarget(ready, 0)
        assertEquals(0f, p.frame(100).haloOpacity, 0f)
        assertEquals(0.50f, p.frame(1_000).haloOpacity, 1e-6f)
    }

    @Test fun tuningProviderDrivesTheHalo() {
        var tuning = RuneHaloTuning(0.45f, 0.05f)
        val p = RuneVfxPlanner(tuningProvider = { tuning }); p.retarget(ready, 0)
        assertEquals(0.45f, p.frame(0).haloOpacity, 1e-6f); assertEquals(0.05f, p.frame(0).haloBreath, 1e-6f)
        tuning = RuneHaloTuning(0.20f, 0f)
        assertEquals(0.20f, p.frame(1).haloOpacity, 1e-6f); assertEquals(0f, p.frame(1).haloBreath, 0f)
        assertEquals(0f, RuneHaloTuning(0.05f, 0.10f).low, 0f)
    }

    // ---------------------------------------------------------------- release
    @Test fun readyDropFadesTheFullRingOutThenSettles() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        p.retarget(dormant, 100)
        assertTrue(p.active(100))
        val start = p.frame(100)
        assertTrue(start.lit!!.closed); assertEquals(1f, start.litOpacity, 1e-6f); assertFalse(start.shimmer)
        assertEquals(0f, start.haloBreath, 0f); assertEquals(0.50f, start.haloOpacity, 1e-6f)
        val frames = (100L until 100 + RuneVfxPlanner.RELEASE_MS step 30).map { p.frame(it) }
        assertTrue(frames.zipWithNext().all { (a, b) -> b.litOpacity <= a.litOpacity + 1e-6f && b.haloOpacity <= a.haloOpacity + 1e-6f })
        assertTrue(frames.all { it.sparkDeg == null && it.pulseDeg == null })
        val end = p.frame(100 + RuneVfxPlanner.RELEASE_MS)
        assertNull(end.lit); assertEquals(0f, end.haloOpacity, 0f); assertEquals(0f, end.overlayOpacity, 0f)
        assertFalse(p.active(101 + RuneVfxPlanner.RELEASE_MS))
    }

    @Test fun visibilitySnapSkipsTheRelease() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        p.retarget(dormant, 50, snap = true)
        assertNull(p.frame(50).lit); assertFalse(p.active(50))
    }

    // ---------------------------------------------------------------- celebration
    @Test fun celebrationFlashesTheHaloAndRaisesTheSeed() {
        // Without a hover (e.g. a DEV replay outside Ready) the seed still emerges from inside the hollow.
        val p = RuneVfxPlanner(); p.retarget(dormant, 0)
        assertNull(p.frame(0).seed)
        p.celebrate(1_000, fromHover = false)
        assertTrue(p.active(1_000))
        assertNull(p.frame(1_000).seed) // Appears after the flash starts.
        val peak = p.frame(1_000 + RuneSeedMotion.FLASH_PEAK_MS)
        assertEquals(RuneSeedMotion.FLASH_PEAK, peak.haloOpacity, 1e-6f); assertEquals(0f, peak.haloBreath, 0f)
        val early = p.frame(1_200).seed!!; val out = p.frame(1_000 + RuneSeedMotion.EMERGE_END_MS).seed!!
        val high = p.frame(1_000 + RuneSeedMotion.RISE_END_MS).seed!!
        assertTrue(early.z < out.z); assertEquals(RuneSeedMotion.OUT_Z_M, out.z, 1e-6f)
        assertEquals(RuneSeedMotion.RISE_M, high.y, 1e-5f); assertTrue(high.y > out.y)
        assertTrue(high.coreOpacity < 1f && high.coreOpacity > 0f)
        assertEquals(0f, p.frame(1_000 + RuneSeedMotion.FLASH_END_MS).haloOpacity, 0f)
        // Rise is monotonic and the seed stays on the outward side once emerged.
        val ys = (1_000L + RuneSeedMotion.EMERGE_END_MS..1_000L + RuneSeedMotion.RISE_END_MS step 25).map { p.frame(it).seed!! }
        assertTrue(ys.zipWithNext().all { (a, b) -> b.y >= a.y - 1e-6f }); assertTrue(ys.all { it.z > 0f })
        assertNull(p.frame(1_000 + RuneSeedMotion.DURATION_MS).seed)
        assertFalse(p.active(1_000 + RuneSeedMotion.DURATION_MS))
    }

    @Test fun celebrationDuringReadyResumesBreathingAfterTheFlash() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0); p.celebrate(0)
        assertEquals(0f, p.frame(RuneSeedMotion.FLASH_PEAK_MS).haloBreath, 0f)
        val after = p.frame(RuneSeedMotion.FLASH_END_MS + 10)
        assertEquals(0.50f, after.haloOpacity, 1e-6f); assertEquals(0.40f, after.haloBreath, 1e-6f)
    }

    @Test fun framesCarryOneShotTimelineStartsForTheNativeRig() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        assertNull(p.frame(0).celebrationStartMs); assertNull(p.frame(0).releaseStartMs)
        p.retarget(dormant, 100); p.celebrate(105)
        val f = p.frame(110)
        assertEquals(100L, f.releaseStartMs); assertEquals(105L, f.celebrationStartMs)
        assertEquals(105L, p.frame(2_000).celebrationStartMs) // Stable start value: the rig starts once.
        assertNull(p.frame(100 + RuneVfxPlanner.RELEASE_MS).releaseStartMs)
        assertNull(p.frame(105 + RuneSeedMotion.DURATION_MS).celebrationStartMs)
    }

    @Test fun seedMotionIsBoundedAndClear() {
        for (t in 0L until RuneSeedMotion.DURATION_MS step 10) for (fromHover in listOf(true, false)) {
            val s = RuneSeedMotion.seed(t, fromHover = fromHover) ?: continue
            assertTrue(s.scale in 0f..(if (fromHover) RuneSeedMotion.HOVER_POP else 1.15f) + 1e-6f)
            assertTrue(s.coreOpacity in 0f..1f); assertTrue(s.glowOpacity in 0f..1f)
            assertTrue(abs(s.x) <= RuneSeedMotion.SWAY_M + 1e-6f)
            assertTrue(s.z >= RuneSeedMotion.START_Z_M - 1e-6f && s.z <= RuneSeedMotion.OUT_Z_M + 1e-6f)
            assertTrue(RuneSeedMotion.flash(t) in 0f..RuneSeedMotion.FLASH_PEAK)
        }
        assertEquals(0f, RuneSeedMotion.flash(-1), 0f)
    }

    // ---------------------------------------------------------------- once per stage
    @Test fun eachGrantedStageCelebratesOnceOnOneRig() {
        assertTrue(RuneSeedCelebrations.granted("owner", "stage_a"))
        assertFalse(RuneSeedCelebrations.granted("owner", "stage_a"))
        val e = RuneSeedCelebrations.events.value!!
        assertTrue(RuneSeedCelebrations.take(e, previewAllowed = false, epoch = "x"))
        assertFalse(RuneSeedCelebrations.take(e, previewAllowed = false, epoch = "x")) // Second rig.
        assertTrue(RuneSeedCelebrations.granted("other-profile", "stage_a"))
    }

    @Test fun oldEventsDoNotReplayWhenARigAppearsLater() {
        RuneSeedCelebrations.granted("owner", "stage_b")
        now += RuneSeedCelebrations.MAX_AGE_MS + 1
        assertFalse(RuneSeedCelebrations.take(RuneSeedCelebrations.events.value!!, false, "x"))
    }

    @Test fun previewReplayNeedsAnAllowedMatchingEpoch() {
        RuneSeedCelebrations.preview("e1")
        val e = RuneSeedCelebrations.events.value!!
        assertFalse(RuneSeedCelebrations.take(e, previewAllowed = false, epoch = "e1"))
        assertFalse(RuneSeedCelebrations.take(e, previewAllowed = true, epoch = "e2"))
        assertTrue(RuneSeedCelebrations.take(e, previewAllowed = true, epoch = "e1"))
    }

    @Test fun onlyAGrantedClaimEmitsAndRewardsAreUnchanged() = runBlocking {
        val owner = ProductivityRewards()
        val controller = NourishmentController(owner)
        val stage = owner.state.value.currentStage!!.id
        assertEquals(PlantRewardClaimResult.NotFull, controller.claim(stage))
        assertNull(RuneSeedCelebrations.events.value)
        owner.accept(ProductivityRewardEvent.TaskCompleted("t"))
        val before = owner.state.value
        val result = controller.claim(stage)
        assertTrue(result is PlantRewardClaimResult.Granted)
        val event = RuneSeedCelebrations.events.value!!
        assertEquals(stage, event.stageId); assertFalse(event.preview)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed, controller.claim(stage))
        assertSame(event, RuneSeedCelebrations.events.value) // No second celebration for the same stage.
        // The celebration path adds nothing: grants equal a direct claim on an identical owner.
        val twin = ProductivityRewards(); twin.accept(ProductivityRewardEvent.TaskCompleted("t")); twin.claimReward(stage)
        assertEquals(twin.state.value.seedQuantities, owner.state.value.seedQuantities)
        assertEquals(twin.state.value.unlockedPlants, owner.state.value.unlockedPlants)
        assertNotEquals(before, owner.state.value)
    }

    // ---------------------------------------------------------------- DEV tuning
    @Test fun halotuningIsDevOnlyClampedAndEpochScoped() {
        RuneVfxPreview.adjustHalo(RuneVfxPreview.HALO_STEP, 0f, "e1")
        val s = RuneVfxPreview.state.value
        assertEquals(0.60f, RuneVfxPreview.halo(s, true, "e1").opacity, 1e-6f) // Coarse QA step 0.10 from 0.50.
        assertEquals(RuneHaloTuning(), RuneVfxPreview.halo(s, false, "e1"))
        assertEquals(RuneHaloTuning(), RuneVfxPreview.halo(s, true, "e2"))
        assertEquals(RuneVfxPreview.Mode.Ready, s.mode) // QA fix: tuning switches the preview to Ready.
        repeat(40) { RuneVfxPreview.adjustHalo(RuneVfxPreview.HALO_STEP, RuneVfxPreview.BREATH_STEP, "e1") }
        val max = RuneVfxPreview.halo(RuneVfxPreview.state.value, true, "e1")
        assertEquals(RuneHaloTuning.MAX_OPACITY, max.opacity, 1e-6f); assertEquals(RuneHaloTuning.MAX_BREATH, max.breath, 1e-6f)
        assertEquals(1.0f, RuneHaloTuning.MAX_OPACITY, 0f); assertEquals(0.4f, RuneHaloTuning.MAX_BREATH, 0f)
        assertEquals(1.0f, max.high, 1e-6f) // Tween range never exceeds full opacity.
        assertEquals(0.6f, max.low, 1e-6f)
        repeat(40) { RuneVfxPreview.adjustHalo(-RuneVfxPreview.HALO_STEP, -RuneVfxPreview.BREATH_STEP, "e1") }
        val min = RuneVfxPreview.halo(RuneVfxPreview.state.value, true, "e1")
        assertEquals(0f, min.opacity, 0f); assertEquals(0f, min.breath, 0f)
        RuneVfxPreview.set(RuneVfxPreview.Mode.Live, "e1")
        assertEquals(min, RuneVfxPreview.halo(RuneVfxPreview.state.value, true, "e1")) // "Live" keeps tuning.
    }

    // ---------------------------------------------------------------- QA fix: pacing and status
    @Test fun defaultTimelineMatchesTheApprovedConstants() {
        val t = RuneSeedMotion.Timeline.Default
        assertEquals(RuneSeedMotion.DURATION_MS, t.duration); assertEquals(RuneSeedMotion.FADE_START_MS, t.fadeStart)
        assertEquals(RuneSeedMotion.RISE_END_MS, t.riseEnd); assertEquals(RuneSeedMotion.FLASH_END_MS, t.flashEnd)
        assertEquals(RuneSeedMotion.APPEAR_MS, t.appear); assertEquals(RuneSeedMotion.APPEAR_FADE_MS, t.appearFade)
        assertTrue(t.fadeStart - t.appear - t.appearFade > 0 && t.hold > 0)
    }

    @Test fun slowMotionStretchesEveryPhaseAndHoldKeepsTheSeedAtTheTop() {
        val d = RuneSeedMotion.Timeline.Default
        val slow = RuneSeedMotion.Timeline.of(RuneSeedPacing(slow = 3f))
        assertEquals(d.duration * 3, slow.duration); assertEquals(d.riseEnd * 3, slow.riseEnd); assertEquals(d.flashPeak * 3, slow.flashPeak)
        val hold = RuneSeedMotion.Timeline.of(RuneSeedPacing(holdMs = 3_000))
        assertEquals(d.riseEnd + 3_000, hold.fadeStart)
        assertEquals(hold.fadeStart + (d.duration - d.fadeStart), hold.duration)
        // During the hold the seed sits at the top of its rise at full opacity.
        for (t in listOf(hold.riseEnd + 10, hold.riseEnd + 1_500, hold.fadeStart - 10)) {
            val f = RuneSeedMotion.seed(t, hold)!!
            assertEquals(RuneSeedMotion.RISE_M, f.y, 1e-4f); assertEquals(1f, f.coreOpacity, 1e-3f)
        }
        assertNull(RuneSeedMotion.seed(hold.duration, hold))
        val both = RuneSeedMotion.Timeline.of(RuneSeedPacing(3f, 3_000))
        assertEquals(d.riseEnd * 3 + 3_000, both.fadeStart)
    }

    @Test fun pacingIsDevOnlyAndTogglesOnOff() {
        RuneVfxPreview.toggleSlow("e1"); RuneVfxPreview.toggleHold("e1")
        val s = RuneVfxPreview.state.value
        assertEquals(RuneSeedPacing(RuneSeedPacing.SLOW, RuneSeedPacing.HOLD_MS), RuneVfxPreview.pacing(s, true, "e1"))
        assertEquals(RuneSeedPacing(), RuneVfxPreview.pacing(s, false, "e1")) // Player: always 1x, no hold.
        assertEquals(RuneSeedPacing(), RuneVfxPreview.pacing(s, true, "e2"))
        RuneVfxPreview.toggleSlow("e1"); RuneVfxPreview.toggleHold("e1")
        assertEquals(RuneSeedPacing(), RuneVfxPreview.pacing(RuneVfxPreview.state.value, true, "e1"))
    }

    @Test fun plannerCelebrationLastsForThePacedTimeline() {
        val p = RuneVfxPlanner()
        p.retarget(RuneVisualTarget(RuneVisualKind.Ready, 360.0), 0, snap = true)
        val tl = RuneSeedMotion.Timeline.of(RuneSeedPacing(3f, 3_000))
        p.celebrate(1_000, tl)
        assertTrue(p.active(1_000 + tl.duration - 1)); assertFalse(p.active(1_000 + tl.duration))
        assertEquals(RuneSeedMotion.RISE_M, p.frame(1_000 + tl.riseEnd + 1_000).seed!!.y, 1e-4f)
        assertNull(p.frame(1_000 + tl.duration).seed)
    }

    @Test fun statusReportsWhatTheRigsRender() {
        RuneVfxStatus.clear("Shared"); RuneVfxStatus.clear("Full")
        val p = RuneVfxPlanner()
        p.retarget(RuneVisualTarget(RuneVisualKind.Ready, 360.0), 0, snap = true)
        assertTrue(RuneVfxStatus.isReady(p.frame(0)))
        RuneVfxStatus.report("Shared", RuneVfxStatus.isReady(p.frame(0)))
        assertEquals(mapOf("Shared" to true), RuneVfxStatus.ready.value)
        p.retarget(RuneVisualTarget(RuneVisualKind.Partial, 126.0), 10, snap = true)
        RuneVfxStatus.report("Shared", RuneVfxStatus.isReady(p.frame(10)))
        assertEquals(mapOf("Shared" to false), RuneVfxStatus.ready.value)
        RuneVfxStatus.clear("Shared")
        assertTrue(RuneVfxStatus.ready.value.isEmpty())
    }

    @Test fun orbIsLargerThanTheFirstPhaseDVersion() {
        assertTrue(RuneSeedMotion.CORE_RADIUS_M >= 0.02f); assertTrue(RuneSeedMotion.GLOW_SIZE_M >= 0.12f)
    }

    // ---------------------------------------------------------------- hover redesign (2026-11-15)
    @Test fun finalHaloDefaultsAreTheTunedValues() {
        val d = RuneHaloTuning()
        assertEquals(0.50f, d.opacity, 0f); assertEquals(0.40f, d.breath, 0f)
        assertEquals(0.10f, d.low, 1e-6f); assertEquals(0.90f, d.high, 1e-6f)
        assertEquals(d, RuneVfxPreview.halo(RuneVfxPreview.state.value, false, "e1")) // Player uses the defaults.
    }

    @Test fun seedHoversOnlyWhileReady() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        assertTrue(p.frame(0).seedHover); assertTrue(p.frame(60_000).seedHover)
        for (t in listOf(RuneVisualTarget(RuneVisualKind.Partial, 126.0), dormant, RuneVisualTarget(RuneVisualKind.Complete, 360.0),
            RuneVisualTarget(RuneVisualKind.Unavailable, 126.0))) {
            val q = RuneVfxPlanner(); q.retarget(t, 0)
            assertFalse("$t", q.frame(0).seedHover)
        }
        // Not while the sweep is still closing toward Ready.
        val closing = RuneVfxPlanner(); closing.retarget(RuneVisualTarget(RuneVisualKind.Partial, 324.0), 0); closing.retarget(ready, 0)
        assertFalse(closing.frame(100).seedHover); assertTrue(closing.frame(1_000).seedHover)
        // After a claim (Ready drops): no hover, during the release fade or after it.
        p.retarget(dormant, 100); p.celebrate(105)
        assertFalse(p.frame(110).seedHover); assertFalse(p.frame(10_000).seedHover)
        // A restart / space switch snaps straight back to the hover while still Ready.
        val restored = RuneVfxPlanner(); restored.retarget(ready, 0, snap = true)
        assertTrue(restored.frame(0).seedHover); assertFalse(restored.frame(0).animating)
    }

    @Test fun hoverBobsAndPulsesInPhaseWithTheHaloBreath() {
        val half = (RuneVfxStyle.ShimmerHalfPeriodSec * 1000).toLong()
        val tuning = RuneHaloTuning()
        val low = RuneSeedMotion.hover(0); val high = RuneSeedMotion.hover(half)
        assertEquals(-RuneSeedMotion.BOB_M, low.y, 1e-6f); assertEquals(RuneSeedMotion.BOB_M, high.y, 1e-6f)
        assertEquals(RuneSeedMotion.HOVER_GLOW_LOW, low.glowOpacity, 1e-6f); assertEquals(RuneSeedMotion.HOVER_GLOW_HIGH, high.glowOpacity, 1e-6f)
        assertEquals(tuning.low, RuneSeedMotion.haloBreath(0, tuning), 1e-6f); assertEquals(tuning.high, RuneSeedMotion.haloBreath(half, tuning), 1e-6f)
        for (t in 0L..4 * half step 50) {
            val h = RuneSeedMotion.hover(t)
            assertEquals(RuneSeedMotion.HOVER_Z_M, h.z, 0f); assertEquals(1f, h.scale, 0f); assertEquals(1f, h.coreOpacity, 0f); assertEquals(0f, h.x, 0f)
            assertTrue(abs(h.y) <= RuneSeedMotion.BOB_M + 1e-6f)
            // Same phase: the normalized bob, glow and halo values coincide at every instant.
            val k = (RuneSeedMotion.haloBreath(t, tuning) - tuning.low) / (tuning.high - tuning.low)
            assertEquals(k, (h.y + RuneSeedMotion.BOB_M) / (2 * RuneSeedMotion.BOB_M), 1e-4f)
            assertEquals(k, (h.glowOpacity - RuneSeedMotion.HOVER_GLOW_LOW) / (RuneSeedMotion.HOVER_GLOW_HIGH - RuneSeedMotion.HOVER_GLOW_LOW), 1e-4f)
        }
        assertEquals(RuneSeedMotion.hover(0), RuneSeedMotion.hover(2 * half)) // Periodic.
    }

    @Test fun hoverPoseMatchesTheBlenderClearanceCheck() {
        // artifacts hover check: z 0..25 mm, bob +/-8 mm, radius at the 1.2 pop -> unoccluded, >= 60 mm from bark.
        assertTrue(RuneSeedMotion.HOVER_Z_M in 0f..0.025f); assertTrue(RuneSeedMotion.BOB_M <= 0.008f)
        assertTrue(RuneSeedMotion.HOVER_POP <= 1.2f)
        assertTrue(RuneSeedMotion.HOVER_GRACE_MS > RuneVfxPlanner.RELEASE_MS)
    }

    @Test fun celebrationFromTheHoverStartsWhereTheHoverIs() {
        val tl = RuneSeedMotion.Timeline.Default
        val first = RuneSeedMotion.seed(0, tl, fromHover = true)!!
        assertEquals(RuneSeedMotion.HOVER_Z_M, first.z, 1e-6f); assertEquals(0f, first.y, 0f); assertEquals(1f, first.scale, 1e-6f)
        assertEquals(1f, first.coreOpacity, 0f); assertEquals(RuneSeedMotion.HOVER_GLOW_MID, first.glowOpacity, 1e-6f)
        assertNull(RuneSeedMotion.seed(0, tl, fromHover = false)) // The old path appears later, from inside the hollow.
        val frames = (0L until tl.duration step 10).map { RuneSeedMotion.seed(it, tl, true)!! }
        assertTrue(frames.all { it.z >= RuneSeedMotion.HOVER_Z_M - 1e-6f && it.z <= RuneSeedMotion.OUT_Z_M + 1e-6f })
        assertEquals(RuneSeedMotion.HOVER_POP, frames.maxOf { it.scale }, 0.01f)
        assertTrue(frames.filter { it.coreOpacity < 1f }.all { it.y > 0.1f }) // Fully lit until it has risen.
        assertEquals(RuneSeedMotion.OUT_Z_M, RuneSeedMotion.seed(tl.emergeEnd, tl, true)!!.z, 1e-6f)
        assertEquals(RuneSeedMotion.RISE_M, RuneSeedMotion.seed(tl.riseEnd, tl, true)!!.y, 1e-5f)
        assertNull(RuneSeedMotion.seed(tl.duration, tl, true))
        // Same pacing for both origins (slow / hold apply unchanged).
        val slow = RuneSeedMotion.Timeline.of(RuneSeedPacing(3f, 3_000))
        assertEquals(RuneSeedMotion.RISE_M, RuneSeedMotion.seed(slow.riseEnd + 1_000, slow, true)!!.y, 1e-4f)
    }

    @Test fun plannerKeepsTheCelebrationOrigin() {
        val p = RuneVfxPlanner(); p.retarget(ready, 0)
        p.celebrate(1_000, fromHover = true)
        assertEquals(RuneSeedMotion.HOVER_Z_M, p.frame(1_000).seed!!.z, 1e-6f)
        val q = RuneVfxPlanner(); q.retarget(dormant, 0)
        q.celebrate(1_000, fromHover = false)
        assertNull(q.frame(1_000).seed)
    }

    // ---------------------------------------------------------------- geometry and asset
    @Test fun haloAnnulusMatchesTheTextureManifest() {
        val halo = RuneRingGeometry.haloAnnulus()
        assertTrue(halo.closed); assertTrue(halo.alphas.all { it == 1f })
        val hw = RuneRingGeometry.HALF_WIDTH_M; val e = RuneRingGeometry.HALO_EXTENT
        for (i in 0 until halo.vertexCount) {
            val (x, y, _) = halo.position(i); val (u, v) = halo.uv(i)
            val r = hypot(x, y) / hw
            assertTrue(abs(r - 0.44f) < 1e-4f || abs(r - 1.12f) < 1e-4f)
            assertEquals(0.5f + (x / hw) / (2 * e), u, 1e-5f); assertEquals(0.5f + (y / hw) / (2 * e), v, 1e-5f)
            assertTrue(u in 0f..1f && v in 0f..1f)
        }
        val (bx, by, _) = RuneRingGeometry.haloBoundsHalfExtent
        assertEquals(1.12f * hw, bx, 1e-6f); assertEquals(bx, by, 0f)
    }

    @Test fun seedSphereIsClosedAndBrightestFacingOut() {
        val s = RuneSeedGeometry.sphere()
        assertEquals(11 * 17, s.vertexCount); assertEquals(10 * 16 * 2, s.triangleCount)
        assertTrue(s.indices.all { it in 0 until s.vertexCount })
        for (i in 0 until s.vertexCount) {
            val r = hypot(hypot(s.positions[3 * i], s.positions[3 * i + 1]), s.positions[3 * i + 2])
            assertEquals(RuneSeedMotion.CORE_RADIUS_M, r, 1e-6f)
        }
        val front = (0 until s.vertexCount).maxBy { s.normals[3 * it + 2] }
        assertEquals(1f, s.brightness[front], 1e-3f); assertTrue(s.brightness.all { it in 0.6f..1f })
    }

    @Test fun packagedHaloTextureMatchesTheApprovedDerivedTexture() {
        val file = File("src/main/assets/textures/magictree/MagicTree_RuneRing_halo.runtime.512.png")
        assertTrue(file.isFile); assertEquals(73_012L, file.length())
        val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        assertEquals("329fd73dc45716b2f09aa2fa0452a0167639c3669bef6685af24a86e7e60b981", hash)
        val bytes = file.readBytes()
        fun int(o: Int) = ((bytes[o].toInt() and 255) shl 24) or ((bytes[o + 1].toInt() and 255) shl 16) or ((bytes[o + 2].toInt() and 255) shl 8) or (bytes[o + 3].toInt() and 255)
        assertEquals(512, int(16)); assertEquals(512, int(20))
        assertEquals(6, bytes[25].toInt()) // RGBA
        // The bw ring texture is unchanged.
        val ring = File("src/main/assets/textures/magictree/MagicTree_RuneRing_bw.runtime.1024.png")
        assertEquals(863_112L, ring.length())
    }
}
