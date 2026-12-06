package com.ivory.magicgardenspatial.ui.onboarding

import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingStep
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1 guide attention cues: every strength, duration and size in one place. Presentation only; changing a
 * value here never changes the guide's steps, flags, rewards or saved files.
 */
object GuideAttentionTuning {
    // --- Panel pulse (Magic Tree guide card, or its compact summary while collapsed) ---
    /** Number of soft pulses after a new step; the panel then settles. */
    const val PULSE_COUNT = 3
    /** One pulse (dark to bright to dark), in milliseconds. Total time = PULSE_COUNT x PULSE_PERIOD_MS. */
    const val PULSE_PERIOD_MS = 1200L
    /** Peak opacity of the gold border glow (0..1). */
    const val PULSE_BORDER_ALPHA = 0.90f
    /** Width of the brightest glow band at the panel edge, in dp; the soft falloff reaches about 3x this. */
    const val PULSE_BORDER_DP = 6f
    /** Peak opacity of the faint gold wash over the whole panel (keep low: text sits on it). */
    const val PULSE_WASH_ALPHA = 0.08f

    // --- Target glow (Claim Seed, Add task, the task checkbox): same gold border, repeats while the step waits ---
    /** One soft pulse (dark to bright to dark), in milliseconds. */
    const val TARGET_GLOW_PERIOD_MS = 1600L
    /** Peak opacity of the gold border (0..1). */
    const val TARGET_GLOW_ALPHA = 0.75f
    /** Width of the brightest band in dp; the soft falloff reaches 3x this outside the control. */
    const val TARGET_GLOW_DP = 3f

    // --- Sparkles around a plant to open (To-Do Tree, Pomodoro Plant) ---
    /** Number of small four-point stars (1..[GuideSparkleLayout.MAX]). */
    const val SPARKLE_COUNT = 4
    /** Tip-to-tip size of one star in metres in Shared Space. */
    const val SPARKLE_SIZE_M = 0.018f
    /** Full Space plants are seen from further away: size, gap and drift are multiplied by this. */
    const val SPARKLE_FULL_SCALE = 1.5f
    /** Clear distance between the plant's visual bounds and a star, in metres. */
    const val SPARKLE_GAP_M = 0.015f
    /** Vertical drift (each way) in metres. */
    const val SPARKLE_DRIFT_M = 0.012f
    /** Half of one drift cycle in seconds; each star is a little slower than the one before, so they never move in step. */
    const val SPARKLE_DRIFT_HALF_PERIOD_S = 1.4f
    /** Twinkle: a star shrinks to this fraction of its size and grows back. */
    const val SPARKLE_TWINKLE_MIN_SCALE = 0.55f
    /** Half of one twinkle cycle in seconds. */
    const val SPARKLE_TWINKLE_HALF_PERIOD_S = 0.9f
    const val SPARKLE_OPACITY = 0.85f
}

/**
 * What the current step asks the player to act on. A target with a [plant] gets sparkles around that plant;
 * the others are controls inside an open panel and get a pulsing gold border.
 */
enum class GuideTarget(val plant: SpatialObjectType?) {
    ClaimSeed(null),
    TodoTree(SpatialObjectType.TODO_TREE),
    AddTask(null),
    TickTask(null),
    PomodoroPlant(SpatialObjectType.TOMATO_CLOCK),
    /** v1.1: the system button (and, in its open menu, the garden entry). */
    GardenButton(null),
    /** v1.1: the system (star) button and, in its open menu, the Inventory entry. */
    InventoryButton(null),
}

/** Pure projections for the attention cues. They read the step and panel states; they never write anything. */
object GuideAttention {
    /**
     * Steps that need an action on another object highlight it; the highlight follows the player (a closed
     * panel highlights its plant, an open one the control). Steps answered on the guide card itself
     * (Next, Begin, Got it, Done) have none. A collapsed Magic Tree panel has none either: its compact summary
     * already carries the panel pulse. The Ivy card points to the system button, where the garden and the
     * Inventory are.
     */
    fun target(step: OnboardingStep, magicExpanded: Boolean, todoExpanded: Boolean, timerExpanded: Boolean,
        allTasksTicked: Boolean): GuideTarget? = when (step) {
        OnboardingStep.GiftSeed, OnboardingStep.Claim -> if (magicExpanded) GuideTarget.ClaimSeed else null
        OnboardingStep.MeetTodo -> if (todoExpanded) GuideTarget.AddTask else GuideTarget.TodoTree
        OnboardingStep.AddTask -> if (todoExpanded) GuideTarget.AddTask else GuideTarget.TodoTree
        OnboardingStep.CompleteTask -> when {
            !todoExpanded -> GuideTarget.TodoTree
            allTasksTicked -> GuideTarget.AddTask
            else -> GuideTarget.TickTask
        }
        OnboardingStep.MeetPomodoro -> if (timerExpanded) null else GuideTarget.PomodoroPlant
        OnboardingStep.DrawIvy -> GuideTarget.GardenButton
        OnboardingStep.MeetInventory -> GuideTarget.InventoryButton
        OnboardingStep.Welcome, OnboardingStep.WhatsNext, OnboardingStep.Done -> null
    }

    /** Total pulse time; after it the strength is exactly 0. */
    val pulseDurationMs: Long get() = GuideAttentionTuning.PULSE_COUNT * GuideAttentionTuning.PULSE_PERIOD_MS

    /**
     * Pulse strength 0..1 at [elapsedMs] since the trigger: smooth rises and falls, 0 at the start, between
     * pulses and from the end on. Time based, so a slow or sparse frame clock only makes it coarser; it
     * cannot leave the panel lit.
     */
    fun pulse(elapsedMs: Long): Float {
        if (elapsedMs <= 0 || elapsedMs >= pulseDurationMs) return 0f
        return wave(elapsedMs, GuideAttentionTuning.PULSE_PERIOD_MS)
    }

    /** Target glow strength 0..1: the same soft wave, repeating for as long as the target is shown. */
    fun glow(elapsedMs: Long): Float = if (elapsedMs <= 0) 0f else wave(elapsedMs, GuideAttentionTuning.TARGET_GLOW_PERIOD_MS)

    private fun wave(elapsedMs: Long, periodMs: Long): Float =
        (0.5 * (1.0 - cos(2.0 * PI * (elapsedMs % periodMs).toDouble() / periodMs))).toFloat()
}

/**
 * Four-point star, the sparkle shape of the launcher icon and the rune ring. Unit size: tip to tip 1, centred
 * on the origin, tips on the axes. Vertex [CENTRE] is the centre; [triangles] is a fan around it.
 */
object GuideStarGeometry {
    /** Radius of the waist between two tips, as a fraction of the tip radius. */
    const val WAIST = 0.24f
    const val CENTRE = 8
    /** x, y pairs: tip, waist, tip, ... counter-clockwise from the +X tip, then the centre. */
    val points: FloatArray = FloatArray(18).also {
        for (i in 0 until 8) {
            val radius = if (i % 2 == 0) 0.5f else 0.5f * WAIST
            val angle = i * PI / 4
            it[2 * i] = (radius * cos(angle)).toFloat(); it[2 * i + 1] = (radius * sin(angle)).toFloat()
        }
    }
    /** Counter-clockwise seen from +Z. */
    val triangles: IntArray = IntArray(24).also { for (i in 0 until 8) { it[3 * i] = CENTRE; it[3 * i + 1] = i; it[3 * i + 2] = (i + 1) % 8 } }
    val vertexCount: Int get() = points.size / 2
}

/** Where the stars float around a plant: spread around it and over its height, never two close together. */
object GuideSparkleLayout {
    /** [angleDeg] around the plant's vertical axis (0 = +X, 90 = +Z); [height] 0 = bottom of the plant, 1 = top. */
    data class Spot(val angleDeg: Float, val height: Float, val slower: Float)
    private val angles = floatArrayOf(35f, 205f, 130f, 310f, 80f, 260f)
    private val heights = floatArrayOf(0.80f, 0.50f, 0.95f, 0.30f, 0.65f, 0.40f)
    val MAX: Int get() = angles.size
    fun spots(count: Int): List<Spot> = List(count.coerceIn(0, MAX)) { Spot(angles[it], heights[it], 1f + 0.17f * it) }
}

/** DEV-only, display-only triggers for the attention cues. Never writes a file, the ledger or a task. */
object GuideAttentionPreview {
    /** Incremented by the DEV panel; the visible Magic Tree panel replays its pulse. */
    val pulse = androidx.compose.runtime.mutableIntStateOf(0)
    fun replayPulse() { pulse.intValue++ }
}

/** Instrumentation-facing evidence that a cue was started. */
object GuideAttentionDiagnostics {
    /** Pulses started, per space ("Shared", "Full"). */
    val pulses = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    /** The target the guide currently asks for, per space (absent = none). */
    val targets = java.util.concurrent.ConcurrentHashMap<String, GuideTarget>()
    /** Controls currently drawing the target glow, by [GuideTarget] name. */
    val glows = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
}
