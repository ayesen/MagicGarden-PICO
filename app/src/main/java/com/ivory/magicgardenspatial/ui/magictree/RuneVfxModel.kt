package com.ivory.magicgardenspatial.ui.magictree

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Pure RGBA material values (0..1); no SDK types. */
data class RuneRgba(val r: Float, val g: Float, val b: Float, val a: Float = 1f) {
    fun lerp(o: RuneRgba, t: Float) = RuneRgba(r + (o.r - r) * t, g + (o.g - g) * t, b + (o.b - b) * t, a + (o.a - a) * t)
}

/**
 * Dormant (unlit) ring candidates. The Phase B spike tint (`SpikeDark`) was nearly invisible on the
 * real bark; the others are the Phase C comparison set. Only the DEV preview can select a non-default.
 */
enum class RuneDormantStyle(val label: String, val tint: RuneRgba, val opacity: Float) {
    SpikeDark("Spike dark (Phase B)", RuneRgba(0.045f, 0.028f, 0.016f), 0.60f),
    FaintWhite("Faint white lines", RuneRgba(1f, 1f, 1f), 0.16f),
    WarmWhite("Pale warm white", RuneRgba(0.95f, 0.90f, 0.82f), 0.26f),
    BarkLight("Brightened bark", RuneRgba(0.42f, 0.33f, 0.24f), 0.55f),
    CoolFaint("Cool faint", RuneRgba(0.75f, 0.88f, 0.95f), 0.20f),
}

/** Colour scheme C (2026-11-12): warm-white lit band, pale-cyan additive glow. */
object RuneVfxStyle {
    val DefaultDormant = RuneDormantStyle.WarmWhite
    val Lit = RuneRgba(1.00f, 0.97f, 0.92f)
    val Glow = RuneRgba(0.55f, 0.88f, 1.00f)
    val Spark = RuneRgba(0.85f, 0.96f, 1.00f)
    /** D3: steady warm "completed" ring. */
    val Complete = RuneRgba(0.98f, 0.82f, 0.55f)
    const val CompleteOpacity = 0.85f
    /** Unavailable (storage error): frozen, dim and desaturated. */
    val Unavailable = RuneRgba(0.62f, 0.60f, 0.56f)
    const val UnavailableOpacity = 0.55f
    const val UnavailableBaseFactor = 0.40f / 0.55f
    /** D6: low-opacity additive overlay over the lit wedge. */
    const val OverlayOpacity = 0.22f
    /**
     * Ready crisp glow (Phase D decision 2026-11-14): steady 0.39 with only a slight shimmer; the
     * breathing lives on the halo. Both are runtime REVERSE tweens (no per-frame Kotlin).
     */
    const val ReadyOverlayOpacity = 0.39f
    const val ReadyOverlayBreath = 0.03f
    const val ShimmerHalfPeriodSec = 1.2f
    /**
     * Soft halo (glow (c)): Ready only, added on top of the crisp glow, scheme C tint. Final defaults from
     * QA round 2 tuning (2026-11-15): 0.50 +/- 0.40 (tween 0.10 <-> 0.90).
     */
    const val HaloOpacity = 0.50f
    const val HaloBreath = 0.40f
    const val SparkOpacity = 0.70f
    const val PulseOpacity = 0.85f
    /** Claim seed: warm core, cyan glow sprite. */
    val SeedCore = RuneRgba(1.00f, 0.90f, 0.62f)
    val SeedGlow = RuneRgba(0.70f, 0.92f, 1.00f)
}

/** Halo strength and breathing amplitude (opacity units). Defaults are the approved values. */
data class RuneHaloTuning(val opacity: Float = RuneVfxStyle.HaloOpacity, val breath: Float = RuneVfxStyle.HaloBreath) {
    /** Tween range; never below zero. */
    val low get() = (opacity - breath).coerceAtLeast(0f)
    val high get() = (opacity + breath).coerceAtMost(1f)
    companion object {
        /** DEV QA range (2026-11-14 QA feedback: widen first, then narrow down). */
        const val MAX_OPACITY = 1.0f
        const val MAX_BREATH = 0.40f
        fun clamped(opacity: Float, breath: Float) = RuneHaloTuning(opacity.coerceIn(0f, MAX_OPACITY), breath.coerceIn(0f, MAX_BREATH))
    }
}

/** Seed pose in the rune-ring frame (metres; +Z outward from the trunk, +Y up the ring plane). */
data class RuneSeedFrame(val x: Float, val y: Float, val z: Float, val scale: Float, val coreOpacity: Float, val glowOpacity: Float)

/**
 * DEV-only QA pacing of the claim celebration (test profiles only; the Player always uses the default):
 * [slow] stretches every phase, [holdMs] keeps the seed at the top of its rise before it fades.
 */
data class RuneSeedPacing(val slow: Float = 1f, val holdMs: Long = 0L) {
    companion object {
        const val SLOW = 3f
        const val HOLD_MS = 3_000L
    }
}

/**
 * Claim celebration timeline (pure). After a Granted claim the halo flashes once and a procedural
 * glowing seed emerges from the hollow, rises along the ring plane and fades. Visual only.
 */
object RuneSeedMotion {
    /** Absolute phase times (ms after the native timeline starts) for one pacing. */
    data class Timeline(val appear: Long, val growEnd: Long, val emergeEnd: Long, val riseStart: Long, val riseEnd: Long,
        val fadeStart: Long, val duration: Long, val flashPeak: Long, val flashEnd: Long, val appearFade: Long) {
        /** Seed scale/opacity hold between the grow and the fade. */
        val hold get() = fadeStart - growEnd
        companion object {
            val Default = of(RuneSeedPacing())
            fun of(p: RuneSeedPacing): Timeline {
                val k = p.slow.coerceIn(1f, 10f)
                fun s(ms: Long) = (ms * k).roundToLong()
                val riseEnd = s(RISE_END_MS)
                val fadeStart = if (p.holdMs > 0) riseEnd + p.holdMs else s(FADE_START_MS)
                return Timeline(appear = s(APPEAR_MS), growEnd = s(GROW_END_MS), emergeEnd = s(EMERGE_END_MS), riseStart = s(RISE_START_MS),
                    riseEnd = riseEnd, fadeStart = fadeStart, duration = fadeStart + s(DURATION_MS - FADE_START_MS),
                    flashPeak = s(FLASH_PEAK_MS), flashEnd = s(FLASH_END_MS), appearFade = s(APPEAR_FADE_MS))
            }
        }
    }

    const val DURATION_MS = 2_400L
    const val FLASH_PEAK_MS = 120L
    const val FLASH_END_MS = 900L
    const val FLASH_PEAK = 0.85f
    const val APPEAR_MS = 80L
    const val GROW_END_MS = 480L
    const val EMERGE_END_MS = 700L
    const val RISE_START_MS = 350L
    const val RISE_END_MS = 2_100L
    const val FADE_START_MS = 1_900L
    /** Start inside the hollow mouth (behind the ring plane), emerge forward, then rise. */
    const val START_Z_M = -0.020f
    const val OUT_Z_M = 0.060f
    const val RISE_M = 0.170f
    const val SWAY_M = 0.004f
    /**
     * QA fix 2026-11-14: larger orb (was 16 mm radius / 85 mm glow), so it reads at 1–2 m on the 1.05 m tree.
     * The Blender seed-path check found no bark occlusion from front/±35°/down-15°/down-40° views.
     */
    const val CORE_RADIUS_M = 0.022f
    /** Hover redesign QA (2026-11-15): 13 cm read as a matte ball in captures; 20 cm spreads the soft falloff into a visible glow. */
    const val GLOW_SIZE_M = 0.20f
    /** Fade-in of the orb's opacity (ms at 1× pacing). */
    const val APPEAR_FADE_MS = 170L

    /**
     * Ready hover (2026-11-15 redesign): while Ready the orb floats in the hollow centre like a pickup
     * light, bobbing +/-[BOB_M] along the ring plane with its glow pulsing, both in phase with the halo
     * breath (same half period, started in the same native slice). Blender hover check: every pose
     * (z 0-25 mm, bob +/-8 mm, radius at the 1.2 pop) is unoccluded and >= 60 mm from bark.
     */
    const val HOVER_Z_M = 0.010f
    const val BOB_M = 0.008f
    const val HOVER_GLOW_LOW = 0.55f
    const val HOVER_GLOW_HIGH = 1.0f
    /** Core fade-in when the hover starts (bind, space switch, restart or reaching Ready). */
    const val HOVER_FADE_IN_MS = 400L
    /**
     * Ready can drop just before the Granted event arrives (the claim updates progression first), so the
     * hover is kept this long before it fades out on its own; a celebration in that window starts from it.
     */
    const val HOVER_GRACE_MS = 1_500L
    /** Fade-out of a hover that ends without a celebration (DEV preview change, reset). */
    const val HOVER_FADE_OUT_MS = 450L
    /** Celebration from the hover: a short pop before the existing hold, rise and fade. */
    const val HOVER_POP = 1.2f
    /** Glow value the celebration starts from (the pulse midpoint; the halo flash masks the step). */
    const val HOVER_GLOW_MID = 0.78f

    /** 0 at the halo breath's low, 1 at its high, [t] ms after the loops started (EASE_INOUT REVERSE). */
    fun breathPhase(t: Long): Double {
        val half = (RuneVfxStyle.ShimmerHalfPeriodSec * 1000).toLong()
        val p = (t.coerceAtLeast(0L) % (2 * half)).toDouble() / half
        return smooth(if (p <= 1.0) p else 2.0 - p)
    }

    /** Hover pose [t] ms after the hover loops started (pure mirror of the native REVERSE tweens). */
    fun hover(t: Long): RuneSeedFrame {
        val k = breathPhase(t)
        return RuneSeedFrame(0f, (-BOB_M + 2 * BOB_M * k).toFloat(), HOVER_Z_M, 1f, 1f,
            (HOVER_GLOW_LOW + (HOVER_GLOW_HIGH - HOVER_GLOW_LOW) * k).toFloat())
    }

    /** The halo breath value at the same phase; the hover peaks when the halo peaks. */
    fun haloBreath(t: Long, tuning: RuneHaloTuning): Float = (tuning.low + (tuning.high - tuning.low) * breathPhase(t)).toFloat()

    /** Additive halo flash opacity at [t] ms after the claim (0 outside the flash). */
    fun flash(t: Long, tl: Timeline = Timeline.Default): Float = when {
        t < 0 || t >= tl.flashEnd -> 0f
        t < tl.flashPeak -> FLASH_PEAK * smooth(t.toDouble() / tl.flashPeak).toFloat()
        else -> FLASH_PEAK * (1 - smooth((t - tl.flashPeak).toDouble() / (tl.flashEnd - tl.flashPeak))).toFloat()
    }

    /**
     * Celebration pose [t] ms after the native timeline starts. [fromHover] (the normal Ready case) starts at
     * the hover pose, fully lit: a short pop, then the existing rise, hold and fade. Otherwise (no hover was
     * showing, e.g. a DEV replay outside Ready) the orb grows from inside the hollow as before.
     */
    fun seed(t: Long, tl: Timeline = Timeline.Default, fromHover: Boolean = true): RuneSeedFrame? {
        if (t < 0 || t >= tl.duration || (!fromHover && t < tl.appear)) return null
        val fade = 1 - smooth((t - tl.fadeStart).toDouble() / (tl.duration - tl.fadeStart))
        val emergeT = RuneVfxPlanner.easeOutCubic(((t - tl.appear).toDouble() / (tl.emergeEnd - tl.appear)).coerceIn(0.0, 1.0)).toFloat()
        val riseT = ((t - tl.riseStart).toDouble() / (tl.riseEnd - tl.riseStart)).coerceIn(0.0, 1.0)
        val y = (RISE_M * (0.5 - 0.5 * kotlin.math.cos(PI * riseT))).toFloat()
        val x = (SWAY_M * sin(2 * PI * riseT)).toFloat()
        if (fromHover) {
            val mid = tl.appear + (tl.growEnd - tl.appear) / 2
            val pop = when {
                t < tl.appear -> 1.0
                t < mid -> 1 + (HOVER_POP - 1) * smooth((t - tl.appear).toDouble() / (mid - tl.appear))
                t < tl.growEnd -> HOVER_POP - (HOVER_POP - 1) * smooth((t - mid).toDouble() / (tl.growEnd - mid))
                else -> 1.0
            }
            val scale = (pop * (0.5 + 0.5 * fade)).toFloat()
            val z = HOVER_Z_M + (OUT_Z_M - HOVER_Z_M) * emergeT
            val g = smooth(t.toDouble() / (tl.appear + tl.appearFade))
            val glow = ((HOVER_GLOW_MID + (0.85 - HOVER_GLOW_MID) * g) * fade).toFloat()
            return RuneSeedFrame(x, y, z, scale, fade.toFloat(), glow)
        }
        val grow = easeOutBack(((t - tl.appear).toDouble() / (tl.growEnd - tl.appear)).coerceIn(0.0, 1.0))
        val scale = (grow * (0.5 + 0.5 * fade)).toFloat()
        val z = START_Z_M + (OUT_Z_M - START_Z_M) * emergeT
        val appear = smooth((t - tl.appear).toDouble() / tl.appearFade)
        val core = (appear * fade).toFloat()
        val glow = (0.85 * appear * fade * (0.9 + 0.1 * sin(2 * PI * t / 600.0))).toFloat()
        return RuneSeedFrame(x, y, z, scale, core, glow)
    }

    private fun smooth(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }
    private fun easeOutBack(t: Double): Double { val c1 = 1.70158; val c3 = c1 + 1; return 1 + c3 * (t - 1).pow(3) + c1 * (t - 1).pow(2) }
}

/**
 * Claim celebration events. [granted] is called only with a [com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted]
 * result and records each (owner, stage) once per process; the first visible rig to [take] an event plays it,
 * so a stage is celebrated at most once. Nothing here grants, spawns or persists anything.
 */
object RuneSeedCelebrations {
    data class Event(val sequence: Long, val stageId: String, val atMs: Long, val preview: Boolean, val epoch: String?)
    /** A rig that becomes visible later (space switch, restart) must not replay an old claim. */
    const val MAX_AGE_MS = 2_000L
    @Volatile var clock: () -> Long = { System.nanoTime() / 1_000_000 }
    private val mutable = MutableStateFlow<Event?>(null)
    val events: StateFlow<Event?> = mutable.asStateFlow()
    private val celebrated = mutableSetOf<String>()
    private var sequence = 0L
    private var consumed = 0L

    @Synchronized fun granted(ownerKey: String, stageId: String): Boolean {
        if (!celebrated.add("$ownerKey/$stageId")) return false
        mutable.value = Event(++sequence, stageId, clock(), false, null)
        return true
    }

    /** DEV-only visual replay; [take] ignores it outside an allowed preview epoch. */
    @Synchronized fun preview(epoch: String) { mutable.value = Event(++sequence, "preview", clock(), true, epoch) }

    @Synchronized fun take(event: Event, previewAllowed: Boolean, epoch: String): Boolean {
        if (event.sequence <= consumed) return false
        if (clock() - event.atMs !in 0..MAX_AGE_MS) return false
        if (event.preview && (!previewAllowed || event.epoch != epoch)) return false
        consumed = event.sequence
        return true
    }

    /** Tests only. */
    @Synchronized internal fun resetForTest() { celebrated.clear(); mutable.value = null; consumed = sequence }
}

enum class RuneVisualKind { Dormant, Partial, Ready, Complete, Unavailable }

/** What the ring should show; produced from [MagicTreePresentation] or the DEV-only preview. */
data class RuneVisualTarget(val kind: RuneVisualKind, val sweepDeg: Double) {
    companion object {
        /** Consumes only the presentation contract: segments and phase. Sweep = 36° × Σ fill. */
        fun from(p: MagicTreePresentation): RuneVisualTarget {
            val sweep = (360.0 / MagicTreePresentation.RUNE_SEGMENT_COUNT) * p.runeSegments.sumOf { it.fillFraction }
            return when (p.phase) {
                MagicTreePhase.Unavailable -> RuneVisualTarget(RuneVisualKind.Unavailable, sweep)
                MagicTreePhase.ProgressionComplete -> RuneVisualTarget(RuneVisualKind.Complete, 360.0)
                MagicTreePhase.RewardReady -> RuneVisualTarget(RuneVisualKind.Ready, 360.0)
                MagicTreePhase.Nourishing -> if (sweep <= 1e-9) RuneVisualTarget(RuneVisualKind.Dormant, 0.0)
                    else RuneVisualTarget(RuneVisualKind.Partial, sweep.coerceAtMost(360.0))
            }
        }
    }
}

/** One renderable state; the native rig diffs and writes only changed values. */
data class RuneFrame(
    val baseTint: RuneRgba, val baseOpacity: Float,
    val lit: RuneRingGeometry.LitRange?, val litTint: RuneRgba, val litOpacity: Float,
    val overlayOpacity: Float, val shimmer: Boolean,
    val sparkDeg: Double?, val sparkOpacity: Float, val sparkScale: Float,
    val pulseDeg: Double?, val pulseOpacity: Float,
    val animating: Boolean,
    /** Overlay tween is [overlayOpacity] ± [overlayBreath] while [shimmer]. */
    val overlayBreath: Float = 0f,
    /** Halo: static opacity, or the tween centre while [haloBreath] > 0. */
    val haloOpacity: Float = 0f, val haloBreath: Float = 0f,
    val seed: RuneSeedFrame? = null,
    /**
     * Start (planner clock, ms) of the claim celebration / Ready release. The native rig plays these as
     * runtime tweens once per start value, so they stay smooth even when Main ticks are sparse.
     */
    val celebrationStartMs: Long? = null, val releaseStartMs: Long? = null,
    /** Ready hover (2026-11-15): the seed floats in the hollow while Ready; not during progress or after a claim. */
    val seedHover: Boolean = false,
)

/**
 * Pure animation planner with an injected clock (ms). Snaps on bind/visibility/decrease, animates
 * increases with a 650 ms ease-out cubic (300 ms minimum for small gains), retargets from the
 * displayed value, quantizes the moving front to 5°, and schedules edge flashes (each 36° boundary)
 * and ornament pulses (sun first, moons, lotus, sun at 100%). Phase D: the Ready halo, a short release
 * fade when Ready drops (a claim), and the claim celebration timeline ([celebrate]).
 */
class RuneVfxPlanner(private val dormantProvider: () -> RuneDormantStyle = { RuneVfxStyle.DefaultDormant },
    private val tuningProvider: () -> RuneHaloTuning = { RuneHaloTuning() }) {
    private class Anim(val from: Double, val to: Double, val startMs: Long, val durationMs: Long)
    private data class Event(val startMs: Long, val angleDeg: Double, val pulse: Boolean)
    private class Fade(val fromBase: RuneRgba, val fromBaseOpacity: Float, val fromLit: RuneRgba, val fromLitOpacity: Float, val startMs: Long)

    var bound = false; private set
    var kind = RuneVisualKind.Dormant; private set
    private var settled = 0.0
    private var anim: Anim? = null
    private val events = mutableListOf<Event>()
    private var fade: Fade? = null
    /** Start of the Ready → lower release fade (the full ring fades out instead of vanishing). */
    private var releaseMs: Long? = null
    private var celebrationMs: Long? = null
    private var celebrationTl = RuneSeedMotion.Timeline.Default
    private var celebrationFromHover = true

    /**
     * Starts the claim celebration (halo flash + seed) at [nowMs], the moment the native timeline starts.
     * Callers gate it on a Granted claim (or the DEV replay); [timeline] carries the DEV QA pacing.
     */
    fun celebrate(nowMs: Long, timeline: RuneSeedMotion.Timeline = RuneSeedMotion.Timeline.Default, fromHover: Boolean = true) {
        celebrationMs = nowMs; celebrationTl = timeline; celebrationFromHover = fromHover
    }

    /** Exact displayed sweep (unquantized). */
    fun displayedDeg(nowMs: Long): Double {
        val a = anim ?: return settled
        val t = ((nowMs - a.startMs).toDouble() / a.durationMs).coerceIn(0.0, 1.0)
        return a.from + (a.to - a.from) * easeOutCubic(t)
    }

    fun retarget(target: RuneVisualTarget, nowMs: Long, snap: Boolean = false) {
        val current = displayedDeg(nowMs)
        if (!bound || snap) { snapTo(target); bound = true; return }
        when {
            target.kind == RuneVisualKind.Unavailable -> {
                // Frozen at the last displayed value; tints cross-fade.
                if (kind != RuneVisualKind.Unavailable) beginFade(nowMs)
                settled = current; anim = null; events.removeAll { it.startMs > nowMs }
                kind = RuneVisualKind.Unavailable
            }
            kind == RuneVisualKind.Unavailable || (target.kind == RuneVisualKind.Complete) != (kind == RuneVisualKind.Complete) -> {
                beginFade(nowMs); kind = target.kind; settled = target.sweepDeg; anim = null; events.clear()
            }
            // Ready dropping (a claim, or a DEV preview change): the full ring fades out briefly.
            kind == RuneVisualKind.Ready && anim == null && target.kind != RuneVisualKind.Ready && target.sweepDeg < current - EPS -> {
                snapTo(target); releaseMs = nowMs
            }
            target.sweepDeg < current - EPS -> snapTo(target) // Decrease without a claim (reset/profile): snap.
            target.sweepDeg > current + EPS -> {
                val delta = target.sweepDeg - current
                val duration = if (delta >= SEGMENT_DEG) DURATION_MS else (MIN_DURATION_MS + (DURATION_MS - MIN_DURATION_MS) * delta / SEGMENT_DEG).roundToLong()
                val a = Anim(current, target.sweepDeg, nowMs, duration)
                anim = a; kind = target.kind
                events.removeAll { it.startMs > nowMs }
                schedule(a)
            }
            else -> kind = target.kind
        }
    }

    /** True while any frame-driven animation is running (sweep, flash, pulse or tint fade). */
    fun active(nowMs: Long): Boolean {
        anim?.let { if (nowMs < it.startMs + it.durationMs) return true }
        if (events.any { nowMs < it.startMs + if (it.pulse) PULSE_MS else FLASH_MS }) return true
        fade?.let { if (nowMs < it.startMs + FADE_MS) return true }
        releaseMs?.let { if (nowMs < it + RELEASE_MS) return true }
        celebrationMs?.let { if (nowMs < it + celebrationTl.duration) return true }
        return false
    }

    fun frame(nowMs: Long): RuneFrame {
        anim?.let { if (nowMs >= it.startMs + it.durationMs) { settled = it.to; anim = null } }
        events.removeAll { nowMs >= it.startMs + if (it.pulse) PULSE_MS else FLASH_MS }
        val moving = anim != null
        val exact = displayedDeg(nowMs)
        // Quantize only while moving; never show "closed" or "empty" before the animation ends.
        val shown = if (moving) (floor(exact / QUANTUM_DEG + 0.5) * QUANTUM_DEG).coerceIn(QUANTUM_DEG, 360.0 - QUANTUM_DEG) else exact
        releaseMs?.let { if (nowMs >= it + RELEASE_MS) releaseMs = null }
        celebrationMs?.let { if (nowMs >= it + celebrationTl.duration) celebrationMs = null }
        // Release: 1 → 0 over RELEASE_MS (ease-out), drawn as the closed Ready ring.
        val release = releaseMs?.let { (1 - easeOutCubic(((nowMs - it).toDouble() / RELEASE_MS).coerceIn(0.0, 1.0))).toFloat() }
        val (baseTint, baseOpacity, litTint, styledLitOpacity) = styled(nowMs)
        val ready = kind == RuneVisualKind.Ready && !moving
        val lit = when {
            release != null -> RuneRingGeometry.litRange(360.0)
            kind == RuneVisualKind.Complete -> RuneRingGeometry.litRange(360.0)
            kind == RuneVisualKind.Dormant -> if (moving) RuneRingGeometry.litRange(shown) else null
            else -> RuneRingGeometry.litRange(shown)
        }
        val litOpacity = if (release != null) styledLitOpacity * release else styledLitOpacity
        val partial = lit != null && !lit.closed && kind != RuneVisualKind.Unavailable
        val flash = events.filter { !it.pulse && nowMs >= it.startMs }.maxByOrNull { it.startMs }
        val flashT = flash?.let { ((nowMs - it.startMs).toDouble() / FLASH_MS).coerceIn(0.0, 1.0) }
        val pulse = events.filter { it.pulse && nowMs >= it.startMs }.maxByOrNull { it.startMs }
        val pulseT = pulse?.let { ((nowMs - it.startMs).toDouble() / PULSE_MS).coerceIn(0.0, 1.0) }
        val tuning = tuningProvider()
        val celebrationT = celebrationMs?.let { nowMs - it }
        val haloFlash = celebrationT?.let { RuneSeedMotion.flash(it, celebrationTl) } ?: 0f
        val haloBase = when {
            ready -> tuning.opacity
            release != null -> tuning.opacity * release
            else -> 0f
        }
        return RuneFrame(
            baseTint, baseOpacity, lit, litTint, litOpacity,
            overlayOpacity = when {
                release != null -> RuneVfxStyle.ReadyOverlayOpacity * release
                ready -> RuneVfxStyle.ReadyOverlayOpacity
                partial || (moving && kind == RuneVisualKind.Ready) -> RuneVfxStyle.OverlayOpacity
                else -> 0f
            },
            overlayBreath = if (ready) RuneVfxStyle.ReadyOverlayBreath else 0f,
            haloOpacity = maxOf(haloBase, haloFlash),
            haloBreath = if (ready && haloFlash <= 0f) tuning.breath else 0f,
            seed = celebrationT?.let { RuneSeedMotion.seed(it, celebrationTl, celebrationFromHover) },
            celebrationStartMs = celebrationMs, releaseStartMs = releaseMs,
            seedHover = ready,
            shimmer = ready,
            sparkDeg = if (partial) lit!!.endDeg else null,
            sparkOpacity = if (flashT != null) (RuneVfxStyle.SparkOpacity + (1f - RuneVfxStyle.SparkOpacity) * (1 - flashT).toFloat()) else RuneVfxStyle.SparkOpacity,
            sparkScale = if (flashT != null) (1f + 0.8f * (1 - flashT).toFloat()) else 1f,
            pulseDeg = pulse?.angleDeg, pulseOpacity = pulseT?.let { (RuneVfxStyle.PulseOpacity * sin(PI * it)).toFloat() } ?: 0f,
            animating = active(nowMs),
        )
    }

    private fun snapTo(target: RuneVisualTarget) {
        kind = target.kind; settled = target.sweepDeg; anim = null; events.clear(); fade = null; releaseMs = null
    }

    private fun beginFade(nowMs: Long) {
        val (b, bo, l, lo) = styled(nowMs)
        fade = Fade(b, bo, l, lo, nowMs)
    }

    private data class Styled(val base: RuneRgba, val baseOpacity: Float, val lit: RuneRgba, val litOpacity: Float)

    private fun styleOf(k: RuneVisualKind): Styled {
        val d = dormantProvider()
        return when (k) {
            RuneVisualKind.Unavailable -> Styled(d.tint, d.opacity * RuneVfxStyle.UnavailableBaseFactor, RuneVfxStyle.Unavailable, RuneVfxStyle.UnavailableOpacity)
            RuneVisualKind.Complete -> Styled(d.tint, d.opacity, RuneVfxStyle.Complete, RuneVfxStyle.CompleteOpacity)
            else -> Styled(d.tint, d.opacity, RuneVfxStyle.Lit, 1f)
        }
    }

    private fun styled(nowMs: Long): Styled {
        val to = styleOf(kind)
        val f = fade ?: return to
        val t = ((nowMs - f.startMs).toDouble() / FADE_MS).coerceIn(0.0, 1.0).toFloat()
        if (t >= 1f) { fade = null; return to }
        return Styled(f.fromBase.lerp(to.base, t), f.fromBaseOpacity + (to.baseOpacity - f.fromBaseOpacity) * t,
            f.fromLit.lerp(to.lit, t), f.fromLitOpacity + (to.litOpacity - f.fromLitOpacity) * t)
    }

    /** Edge flashes at 36° boundaries and ornament pulses, timed where the eased value crosses them. */
    private fun schedule(a: Anim) {
        fun crossing(angle: Double): Long {
            val p = (angle - a.from) / (a.to - a.from)
            val t = 1 - (1 - p.coerceIn(0.0, 1.0)).pow(1.0 / 3.0)
            return a.startMs + (t * a.durationMs).roundToLong()
        }
        if (a.from <= EPS) events += Event(a.startMs, 0.0, true) // Sun lights as a whole: first milestone.
        for (b in BOUNDARIES) if (b > a.from + EPS && b <= a.to + EPS) {
            if (b < 360.0 - EPS) events += Event(crossing(b), b, false)
        }
        for (o in ORNAMENTS) if (o > a.from + EPS && o <= a.to + EPS) events += Event(crossing(o), o % 360.0, true)
    }

    companion object {
        const val SEGMENT_DEG = 36.0
        const val QUANTUM_DEG = 5.0
        const val DURATION_MS = 650L
        const val MIN_DURATION_MS = 300L
        const val FLASH_MS = 220L
        const val PULSE_MS = 300L
        const val FADE_MS = 300L
        const val RELEASE_MS = 450L
        /** Driver tick while active (≤ 30 Hz). */
        const val TICK_MS = 33L
        /** Moons at 25 % / 75 % (mid segments 3 and 8), lotus at 50 %, sun at 100 %. */
        val ORNAMENTS = listOf(90.0, 180.0, 270.0, 360.0)
        val BOUNDARIES = (1..10).map { it * SEGMENT_DEG }
        private const val EPS = 1e-6
        fun easeOutCubic(t: Double) = 1 - (1 - t).pow(3)
    }
}

/**
 * D8: DEV-only, visual-only, non-persistent rune preview. It only replaces the planner's input target;
 * it never calls rewards, claims or persistence. Effective only in debug builds for an isolated test
 * profile (or an instrumentation `ui-qa-` cache profile), and only for the epoch it was set in.
 * Closing DEV or changing profile clears it.
 */
object RuneVfxPreview {
    enum class Mode { Live, Dormant, Partial, Ready, Complete, Unavailable }
    data class State(val mode: Mode = Mode.Live, val fraction: Double = 0.35, val dormant: RuneDormantStyle = RuneVfxStyle.DefaultDormant,
        val epoch: String? = null, val halo: RuneHaloTuning = RuneHaloTuning(), val pacing: RuneSeedPacing = RuneSeedPacing())

    /** Coarse QA steps (2026-11-14 QA feedback): first make the difference visible, then narrow down. */
    const val HALO_STEP = 0.10f
    const val BREATH_STEP = 0.05f

    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    fun set(mode: Mode, epoch: String) = mutable.update { it.copy(mode = mode, epoch = epoch) }
    fun setPartial(fraction: Double, epoch: String) = mutable.update { it.copy(mode = Mode.Partial, fraction = fraction.coerceIn(0.0, 1.0), epoch = epoch) }
    /** Adds one segment (10 %) from the current preview value; at 100 % the preview becomes Ready. */
    fun stepSegment(epoch: String) = mutable.update {
        val from = if (it.mode == Mode.Partial) it.fraction else 0.0
        val next = (floor(from * 10 + 1e-6) + 1) / 10
        if (next >= 1.0 - 1e-9) it.copy(mode = Mode.Ready, fraction = 1.0, epoch = epoch) else it.copy(mode = Mode.Partial, fraction = next, epoch = epoch)
    }
    fun cycleDormant(epoch: String) = mutable.update {
        val all = RuneDormantStyle.entries
        it.copy(dormant = all[(all.indexOf(it.dormant) + 1) % all.size], epoch = epoch)
    }
    fun setDormant(style: RuneDormantStyle, epoch: String) = mutable.update { it.copy(dormant = style, epoch = epoch) }
    /**
     * QA tuning of the Ready halo (visual only, this epoch only). The halo only exists at Ready, so tuning
     * also switches the preview to Ready (QA feedback 2026-11-14: changes were invisible outside Ready).
     */
    fun adjustHalo(opacityDelta: Float, breathDelta: Float, epoch: String) = mutable.update {
        val base = if (it.epoch == epoch) it.halo else RuneHaloTuning()
        it.copy(halo = RuneHaloTuning.clamped(round2(base.opacity + opacityDelta), round2(base.breath + breathDelta)), epoch = epoch,
            mode = Mode.Ready, fraction = 1.0)
    }
    /** DEV QA: 3× slow motion of the claim celebration on/off. */
    fun toggleSlow(epoch: String) = mutable.update {
        val p = if (it.epoch == epoch) it.pacing else RuneSeedPacing()
        it.copy(pacing = p.copy(slow = if (p.slow > 1f) 1f else RuneSeedPacing.SLOW), epoch = epoch)
    }
    /** DEV QA: hold the seed at the top of its rise for a few seconds on/off. */
    fun toggleHold(epoch: String) = mutable.update {
        val p = if (it.epoch == epoch) it.pacing else RuneSeedPacing()
        it.copy(pacing = p.copy(holdMs = if (p.holdMs > 0) 0L else RuneSeedPacing.HOLD_MS), epoch = epoch)
    }
    fun reset() { mutable.value = State() }

    fun halo(preview: State, allowed: Boolean, epoch: String): RuneHaloTuning =
        if (allowed && preview.epoch == epoch) preview.halo else RuneHaloTuning()

    /** Celebration pacing: the DEV QA values only in an allowed test profile; the Player always gets 1×. */
    fun pacing(preview: State, allowed: Boolean, epoch: String): RuneSeedPacing =
        if (allowed && preview.epoch == epoch) preview.pacing else RuneSeedPacing()

    private fun round2(v: Float) = Math.round(v * 100f) / 100f

    /** Pure resolution of the planner input; [allowed] = debug build and test/QA profile. */
    fun resolve(live: RuneVisualTarget, preview: State, allowed: Boolean, epoch: String): RuneVisualTarget {
        if (!allowed || preview.epoch != epoch) return live
        return when (preview.mode) {
            Mode.Live -> live
            Mode.Dormant -> RuneVisualTarget(RuneVisualKind.Dormant, 0.0)
            Mode.Partial -> if (preview.fraction <= 0.0) RuneVisualTarget(RuneVisualKind.Dormant, 0.0)
                else RuneVisualTarget(RuneVisualKind.Partial, 360.0 * preview.fraction)
            Mode.Ready -> RuneVisualTarget(RuneVisualKind.Ready, 360.0)
            Mode.Complete -> RuneVisualTarget(RuneVisualKind.Complete, 360.0)
            Mode.Unavailable -> RuneVisualTarget(RuneVisualKind.Unavailable, if (preview.fraction in 0.0..1.0) 360.0 * preview.fraction else 0.0)
        }
    }

    fun dormant(preview: State, allowed: Boolean, epoch: String): RuneDormantStyle =
        if (allowed && preview.epoch == epoch) preview.dormant else RuneVfxStyle.DefaultDormant
}

internal fun RuneRgba.approxEquals(o: RuneRgba, tol: Float = 1e-4f) =
    abs(r - o.r) <= tol && abs(g - o.g) <= tol && abs(b - o.b) <= tol && abs(a - o.a) <= tol

/**
 * What each visible rig is actually rendering (DEV status line): true = Ready (closed ring with halo).
 * Written by the native driver after it applies a frame; a hidden rig removes its entry. Visual only.
 */
object RuneVfxStatus {
    private val mutable = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val ready: StateFlow<Map<String, Boolean>> = mutable.asStateFlow()
    fun report(space: String, ready: Boolean) { if (mutable.value[space] != ready) mutable.update { it + (space to ready) } }
    fun clear(space: String) { if (space in mutable.value) mutable.update { it - space } }
    /** Ready if a frame is the Ready look (shimmering closed ring). */
    fun isReady(frame: RuneFrame) = frame.shimmer
}
