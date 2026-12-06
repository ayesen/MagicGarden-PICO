package com.ivory.magicgardenspatial.domain.model

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Round 7 (2026-12-05): an open panel (the Inventory tray, the menu) lazily follows the player's view. Pure.
 *
 * The panel keeps an [Offset] from the head in the head's own level frame (to the right, up, ahead; the looking
 * direction's height is ignored). While the place that offset asks for is within [START_M] of where the panel is,
 * nothing moves (no jitter from small head movements). When it has been further for [DELAY_MS], the panel glides
 * there ([TAU_MS]) and stops. A drag by the player sets a new offset: the host calls [Follower.reset] while the
 * panel is dragged, and the next [Follower.step] takes the offset of where it was left. A panel that anything else
 * moved between two steps (brought in front, reset) is treated the same way.
 */
object ViewFollow {
    const val START_M = 0.30f
    const val DELAY_MS = 450L
    const val TAU_MS = 220f
    const val ARRIVE_M = 0.015f

    data class Offset(val right: Float, val up: Float, val ahead: Float)

    // Round 8 (2026-12-05): a following panel stays where the player can see it. Its offset is held within
    // [MAX_SIDE_DEG] to either side of straight ahead, [MAX_UP_DEG] above or below eye level and between [NEAR_M]
    // and [FAR_M] from the head. A drag (or a place kept from before) outside that is brought back inside.
    // Final tweak 2026-12-06 (owner): half the range. It was 30 / 20 degrees and 0.4 to 1.2 m.
    const val MAX_SIDE_DEG = 15f
    const val MAX_UP_DEG = 10f
    const val NEAR_M = 0.5f
    const val FAR_M = 0.9f
    /** Round 8: the Ivy tool panel follows the view too ([TOOLS] is where it appears when painting starts). */
    const val TOOLS_FOLLOW = true
    val TOOLS = Offset(0f, -0.14f, 0.85f) // 2026-12-06: was 0.25 m below eye level; that is outside the halved range

    /** [o] brought inside the visible range; [o] itself when it is inside. Straight ahead at [NEAR_M] when it is not a number or at the head. */
    fun limit(o: Offset): Offset {
        val d = sqrt(o.right * o.right + o.up * o.up + o.ahead * o.ahead)
        if (!d.isFinite() || d < 1e-4f) return Offset(0f, 0f, NEAR_M)
        val side = Math.toDegrees(kotlin.math.atan2(o.right.toDouble(), o.ahead.toDouble())).toFloat()
        val up = Math.toDegrees(kotlin.math.asin((o.up / d).coerceIn(-1f, 1f).toDouble())).toFloat()
        if (d in NEAR_M..FAR_M && kotlin.math.abs(side) <= MAX_SIDE_DEG && kotlin.math.abs(up) <= MAX_UP_DEG) return o
        val r = d.coerceIn(NEAR_M, FAR_M)
        val a = Math.toRadians(side.coerceIn(-MAX_SIDE_DEG, MAX_SIDE_DEG).toDouble()); val e = Math.toRadians(up.coerceIn(-MAX_UP_DEG, MAX_UP_DEG).toDouble())
        val level = r * kotlin.math.cos(e)
        return Offset((level * kotlin.math.sin(a)).toFloat(), (r * kotlin.math.sin(e)).toFloat(), (level * kotlin.math.cos(a)).toFloat())
    }
    /** Whether [o] is inside the visible range (with a little slack for rounding). */
    fun visible(o: Offset): Boolean = limit(o).let { l -> kotlin.math.abs(l.right - o.right) < 0.005f && kotlin.math.abs(l.up - o.up) < 0.005f && kotlin.math.abs(l.ahead - o.ahead) < 0.005f }

    /** The level unit direction of [forward] as (x, z); straight ahead (-z) when it is missing or nearly vertical. */
    fun level(forward: PotVector?): Pair<Float, Float> {
        val x = forward?.x ?: 0f; val z = forward?.z ?: -1f
        val n = sqrt(x * x + z * z)
        return if (!n.isFinite() || n < 0.2f) 0f to -1f else x / n to z / n
    }

    fun offset(head: PotVector, forward: PotVector?, place: PotVector): Offset {
        val (fx, fz) = level(forward); val dx = place.x - head.x; val dz = place.z - head.z
        return Offset(dx * -fz + dz * fx, place.y - head.y, dx * fx + dz * fz)
    }

    fun place(head: PotVector, forward: PotVector?, offset: Offset): PotVector {
        val (fx, fz) = level(forward)
        return PotVector(head.x - fz * offset.right + fx * offset.ahead, head.y + offset.up, head.z + fx * offset.right + fz * offset.ahead)
    }

    private fun finite(v: PotVector) = v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    internal fun dist(a: PotVector, b: PotVector): Float = distance(a, b)
    private fun distance(a: PotVector, b: PotVector): Float { val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z; return sqrt(x * x + y * y + z * z) }

    class Follower {
        var offset: Offset? = null; private set
        var moving = false; private set
        private var awaySince: Long? = null
        /** Where this follower last saw or put the panel: a panel found elsewhere was moved by someone else (a drag, a call, a reset). */
        private var seen: PotVector? = null

        /** The panel was closed, is being dragged or the view is unknown: the next step starts from where the panel is then. */
        fun reset() { offset = null; moving = false; awaySince = null; seen = null }

        /**
         * @param current where the panel is. @return where it is to be put now, or null when it stays.
         * [dtMs] is the time since the last step (held to 100 ms, so a pause does not make it jump).
         */
        fun step(current: PotVector, head: PotVector, forward: PotVector?, nowMs: Long, dtMs: Long): PotVector? {
            if (!finite(current) || !finite(head)) return null
            // Moved by someone else since the last step: where it is now is where it is wanted.
            if (seen?.let { distance(it, current) > 1e-4f } == true) offset = null
            seen = current
            val kept = offset ?: run {
                // Round 8: the offset is taken from where the panel is, brought inside the visible range. A panel
                // found outside it glides in at once (no waiting for the view to move away first).
                val raw = offset(head, forward, current); val inside = limit(raw)
                offset = inside; awaySince = null
                moving = inside != raw && distance(place(head, forward, inside), current) >= ARRIVE_M
                if (!moving) return null
                inside
            }
            val target = place(head, forward, kept)
            if (!finite(target)) return null
            val away = distance(target, current)
            if (!moving) {
                if (away <= START_M) { awaySince = null; return null }
                val since = awaySince ?: nowMs.also { awaySince = it }
                if (nowMs - since < DELAY_MS) return null
                moving = true
            }
            val k = 1f - exp(-dtMs.coerceIn(0L, 100L) / TAU_MS)
            val next = PotVector(current.x + (target.x - current.x) * k, current.y + (target.y - current.y) * k, current.z + (target.z - current.z) * k)
            if (distance(target, next) < ARRIVE_M) { moving = false; awaySince = null; seen = target; return target }
            seen = next
            return next
        }
    }
}
