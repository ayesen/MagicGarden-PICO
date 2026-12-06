package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.text.Str
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1 enter-garden transition (option A): every duration, size and count in one place. Presentation only;
 * changing a value here never changes navigation rules, placement, rewards or a saved file.
 */
object GardenArrivalTuning {
    // --- Workspace, after Enter Garden is pressed ---
    /** Time the Workspace stays visible with rising stars before the garden is requested, in milliseconds. */
    const val SEND_OFF_HOLD_MS = 600L
    /** Label of the menu button during the hold. */
    val SEND_OFF_LABEL: String get() = Str.OPENING_GARDEN.text()
    const val SEND_OFF_STARS = 6
    /** Tip-to-tip star size in metres (Workspace). */
    const val SEND_OFF_SIZE_M = 0.026f
    /** How far a star rises, in metres. */
    const val SEND_OFF_RISE_M = 0.20f
    /** Rise and fade time of one star, in milliseconds (the Workspace is hidden before it ends). */
    const val SEND_OFF_MS = 1000L

    // --- Garden, while the plants are not there yet (the entry portal is shown meanwhile, see GardenPortalTuning) ---
    /** The hint appears when the wait has lasted this long, in milliseconds. */
    const val WAIT_HINT_AFTER_MS = 2000L
    val WAIT_HINT_LABEL: String get() = Str.GROWING_GARDEN.text()
    /** The hint never stays longer than this, whatever happens to loading. */
    const val WAIT_MAX_MS = 30_000L

    // --- Garden: each plant grows in ---
    /** Size of a plant before it grows, as a fraction of its full size. */
    const val GROW_START_SCALE = 0.06f
    /** The plant grows a little past its size, then settles. 1 = no overshoot. */
    const val GROW_OVERSHOOT = 1.05f
    /** Growth time in milliseconds, including the settle. */
    const val GROW_MS = 700L
    /** Shortest time between the starts of two plants, so they appear one after another. */
    const val GROW_STAGGER_MS = 350L
    const val BURST_STARS = 5
    /** Workspace plants are small and close: the star size and rise are multiplied by this there. */
    const val SHARED_BURST_SCALE = 0.45f
    /** Tip-to-tip star size in metres (garden). */
    const val BURST_SIZE_M = 0.035f
    const val BURST_RISE_M = 0.22f
    const val BURST_MS = 1000L
    const val STAR_OPACITY = 0.9f
    /** Clear distance between a plant's bounds and a star, in metres. */
    const val STAR_GAP_M = 0.03f
}

/** Pure timing and layout for the arrival. */
object GardenArrivalPlan {
    /** New entities must be part of the enabled scene for a moment before a tween is started on them. */
    const val SETTLE_MS = 150L

    /** When a plant that became ready at [readyAt] starts growing; [previousStart] is the plant before it. */
    fun startAt(readyAt: Long, previousStart: Long?): Long =
        maxOf(readyAt + SETTLE_MS, (previousStart ?: Long.MIN_VALUE / 2) + GardenArrivalTuning.GROW_STAGGER_MS)

    /** Whether the garden is still waiting for its first plant, and whether the hint is wanted. [waitedMs] counts from the start of the wait. */
    fun waiting(sceneReady: Boolean, shown: Boolean, painting: Boolean, failed: Boolean, begun: Boolean, settled: Boolean, waitedMs: Long): Boolean =
        sceneReady && shown && !painting && !failed && !begun && !settled && waitedMs < GardenArrivalTuning.WAIT_MAX_MS
    fun hint(waiting: Boolean, waitedMs: Long): Boolean = waiting && waitedMs >= GardenArrivalTuning.WAIT_HINT_AFTER_MS

    /** [angleDeg] around the plant's vertical axis; [height] 0 = bottom, 1 = top; [delay] 0..1 of the stagger window. */
    data class Spot(val angleDeg: Float, val height: Float, val delay: Float)

    /** Stars spread evenly around the plant, at alternating heights in its lower two thirds. */
    fun spots(count: Int): List<Spot> = List(count.coerceIn(0, 12)) {
        Spot(25f + 360f * it / count.coerceAtLeast(1), if (it % 2 == 0) 0.15f + 0.05f * (it % 3) else 0.45f + 0.08f * (it % 3),
            it.toFloat() / count.coerceAtLeast(1))
    }

    /** Horizontal offset of a spot from the plant's axis, for half extents [halfX], [halfZ] and a clear [gap]. */
    fun offset(spot: Spot, halfX: Float, halfZ: Float, gap: Float): Pair<Float, Float> {
        val a = spot.angleDeg * PI / 180
        return (cos(a) * (halfX + gap)).toFloat() to (sin(a) * (halfZ + gap)).toFloat()
    }
}
