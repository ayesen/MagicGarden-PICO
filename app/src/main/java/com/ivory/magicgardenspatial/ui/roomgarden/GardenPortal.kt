package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.PotVector
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v1.1 portal for entering and leaving the garden: every duration, size and count in one place. Presentation
 * only; a value here never changes navigation rules, placement, rewards or a saved file.
 */
object GardenPortalTuning {
    /** The portal is a vertical disc this wide, this far in front of the player. */
    const val DIAMETER_M = 1.2f
    const val DISTANCE_M = 1.5f
    /** Its centre is this far below the eyes (between chest and eye height). */
    const val BELOW_EYE_M = 0.15f
    /** Eye height used when the measured one is not plausible, and the plausible range. */
    const val NOMINAL_EYE_M = 1.5f
    const val EYE_MIN_M = 0.9f
    const val EYE_MAX_M = 2.1f
    /** The swirl is a little smaller than the rim around it. */
    const val SWIRL_FRACTION = 0.93f
    const val SWIRL_OPACITY = 0.95f

    // --- Entering: the portal opens, then the plants grow in while it passes the player and fades ---
    /** New entities are part of the enabled scene for this long before a tween is started on them. */
    const val SETTLE_MS = 150L
    /** Growing from a point to its size. */
    const val OPEN_MS = 1200L
    /** The plants' arrival waits for the portal at most this long after the portal was made (the added wait). */
    const val ENTER_GATE_MS = 1150L
    /** Passing the player and fading. */
    const val PASS_MS = 700L
    /** Size at the end of the pass, as a multiple of the open size, and how far behind the player it ends. */
    const val PASS_SCALE = 2.6f
    const val PASS_BEYOND_M = 0.5f
    /** One turn of the swirl while it is open, in seconds, and how many turns are prepared. */
    const val TURN_S = 3.2f
    const val TURNS = 10
    /** The rim turns the other way, this many times slower. */
    const val RIM_SLOWER = 3f
    /** The portal never stays longer than this, whatever happens to loading. */
    const val MAX_MS = 30_000L
    /** How long the portal waits for its textures before the entry goes on without it. */
    const val TEXTURE_WAIT_MS = 600L

    // --- Sparkles drifting out of the rim ---
    const val SPARKS = 8
    const val SPARK_SIZE_M = 0.07f
    /** A sparkle drifts this far outward and this far toward the player, in this time, again and again. */
    const val SPARK_DRIFT_M = 0.22f
    const val SPARK_FORWARD_M = 0.10f
    const val SPARK_S = 1.4f

    // --- Leaving: the portal appears, spins faster, shrinks to a point and ends in a small flash ---
    const val LEAVE_SETTLE_MS = 100L
    const val LEAVE_APPEAR_MS = 120L
    const val LEAVE_CLOSE_MS = 760L
    /** The flash grows and shrinks in this time, centred on the moment the portal has closed. */
    const val FLASH_MS = 160L
    const val FLASH_SIZE_M = 0.45f
    /** Turns of the swirl while it closes; the last part of a turn is this many times faster than the first. */
    const val LEAVE_TURNS = 2.5f
    const val LEAVE_ACCELERATION = 4f
    /** From the press to the space switch: the whole added wait when leaving. */
    const val LEAVE_TOTAL_MS = LEAVE_SETTLE_MS + LEAVE_APPEAR_MS + LEAVE_CLOSE_MS + FLASH_MS / 2
}

/** Pure placement and timing of the portal. */
object GardenPortalPlan {
    /** Centre of the disc and its turn about the vertical axis (0 faces +z); it faces the player. */
    data class Place(val centre: PotVector, val yaw: Float)

    fun eye(height: Float): Float =
        if (height.isFinite() && height in GardenPortalTuning.EYE_MIN_M..GardenPortalTuning.EYE_MAX_M) height else GardenPortalTuning.NOMINAL_EYE_M

    /**
     * In front of [head]: toward [toward] when it is given (level direction only), else straight ahead (-z).
     * A head that is not a number is replaced by the origin at the nominal eye height.
     */
    fun place(head: PotVector?, toward: PotVector?): Place {
        val t = GardenPortalTuning
        val ok = head != null && head.x.isFinite() && head.y.isFinite() && head.z.isFinite()
        val hx = if (ok) head!!.x else 0f; val hz = if (ok) head!!.z else 0f
        val y = eye(if (ok) head!!.y else Float.NaN) - t.BELOW_EYE_M
        var dx = 0f; var dz = -1f
        if (toward != null && toward.x.isFinite() && toward.z.isFinite()) {
            val x = toward.x - hx; val z = toward.z - hz
            val n = sqrt(x * x + z * z)
            if (n.isFinite() && n >= 0.05f) { dx = x / n; dz = z / n }
        }
        return Place(PotVector(hx + dx * t.DISTANCE_M, y, hz + dz * t.DISTANCE_M), atan2(-dx, -dz))
    }

    /** One part of a spin: from and to an angle in degrees, in [seconds]. No part is longer than a third of a turn. */
    data class Segment(val fromDeg: Float, val toDeg: Float, val seconds: Float)

    /**
     * [turns] turns in [seconds], split into parts of at most 120 degrees (a rotation between two directions
     * always takes the short way, so a longer part would turn backwards). With [acceleration] above 1 the last
     * part is that many times faster than the first.
     */
    fun spin(turns: Float, seconds: Float, acceleration: Float = 1f, clockwise: Boolean = false): List<Segment> {
        if (!(turns > 0f) || !(seconds > 0f) || !turns.isFinite() || !seconds.isFinite()) return emptyList()
        val total = turns * 360f
        val count = kotlin.math.ceil(total / 120f).toInt().coerceIn(1, 120)
        val step = total / count
        val a = if (acceleration.isFinite() && acceleration > 1f) acceleration else 1f
        // Durations fall geometrically from 1 to 1/a.
        val weights = List(count) { if (count == 1) 1f else a.pow(-it.toFloat() / (count - 1)) }
        val sum = weights.sum()
        val sign = if (clockwise) -1f else 1f
        return List(count) { Segment(sign * step * it, sign * step * (it + 1), seconds * weights[it] / sum) }
    }

    /** One sparkle: where on the rim (degrees), and when in the cycle it starts (0..1). */
    data class Spark(val angleDeg: Float, val delay: Float)
    fun sparks(count: Int): List<Spark> = List(count.coerceIn(0, 16)) { Spark(20f + 360f * it / count.coerceAtLeast(1), ((it * 5) % count.coerceAtLeast(1)).toFloat() / count.coerceAtLeast(1)) }

    /** A point on the rim of a disc of [radius], and the same direction as a unit vector. */
    fun rim(angleDeg: Float, radius: Float): Pair<Float, Float> {
        val a = angleDeg * PI / 180
        return (cos(a) * radius).toFloat() to (sin(a) * radius).toFloat()
    }

    /** The pass may start: something of the garden is there (or will not come), and the portal has been open long enough. */
    fun pass(openForMs: Long, gardenReady: Boolean, livedMs: Long): Boolean =
        livedMs >= GardenPortalTuning.MAX_MS || (gardenReady && openForMs >= GardenPortalTuning.ENTER_GATE_MS - GardenPortalTuning.SETTLE_MS)
}
