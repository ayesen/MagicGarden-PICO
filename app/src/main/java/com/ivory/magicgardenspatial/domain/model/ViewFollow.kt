package com.ivory.magicgardenspatial.domain.model

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Following panels (the Inventory tray, the star button with its menu, the Ivy tool panel). Pure.
 *
 * Last change for 1.1.0 (2026-12-06, owner): a following panel has a home place below the centre of the view
 * ([HOME]: about 27 degrees below eye level, 0.65 m away, like a tray at chest height) and stays where it is, or
 * where the player dragged it, while the player only looks around. It moves only on a real change of facing: when
 * the level direction from the head to the panel is more than [TURN_DEG] away from the direction to its home place
 * and has been for [HOLD_MS], it glides ([TAU_MS]) to the home place below the new view centre and stops.
 * There is no range a drag is held to. The host stops calling [Follower.step] (and calls [Follower.reset]) while
 * an Ivy tool is active or anything is dragged: then nothing moves and no time is counted.
 *
 * An [Offset] is a place in the head's own level frame (to the right, up, ahead; the looking direction's height
 * is ignored).
 */
object ViewFollow {
    const val TURN_DEG = 60f
    const val HOLD_MS = 500L
    const val TAU_MS = 220f
    const val ARRIVE_M = 0.015f

    data class Offset(val right: Float, val up: Float, val ahead: Float)

    /** The home place of the tray and the Ivy tool panel: 27.5 degrees below eye level, 0.65 m from the head. */
    val HOME = Offset(0f, -0.30f, 0.577f)
    /** The star button's home: the same height and distance, to the right of the tray's edge (the tray is 0.60 m wide). */
    val MENU_HOME = Offset(0.36f, -0.30f, 0.45f)
    /** The Ivy tool panel appears at [TOOLS] when painting starts. It does not move by itself while a tool is active. */
    const val TOOLS_FOLLOW = true
    val TOOLS = HOME

    /** Degrees between the level directions from [head] to [a] and to [b]; 0 when either is (nearly) above or below the head. */
    fun turn(head: PotVector, a: PotVector, b: PotVector): Float {
        val ax = a.x - head.x; val az = a.z - head.z; val bx = b.x - head.x; val bz = b.z - head.z
        val an = sqrt(ax * ax + az * az); val bn = sqrt(bx * bx + bz * bz)
        if (!an.isFinite() || !bn.isFinite() || an < 0.05f || bn < 0.05f) return 0f
        return Math.toDegrees(kotlin.math.acos(((ax * bx + az * bz) / (an * bn)).coerceIn(-1f, 1f).toDouble())).toFloat()
    }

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
        var moving = false; private set
        private var turnedSince: Long? = null

        /** The panel was closed, is being dragged, or following is paused: nothing is counted and nothing moves. */
        fun reset() { moving = false; turnedSince = null }

        /**
         * @param current where the panel is; [home] its home place as an offset. @return where it is to be put now, or
         * null when it stays. [dtMs] is the time since the last step (held to 100 ms, so a pause does not make it jump).
         */
        fun step(current: PotVector, head: PotVector, forward: PotVector?, nowMs: Long, dtMs: Long, home: Offset = HOME): PotVector? {
            if (!finite(current) || !finite(head)) return null
            // A view that is unknown or nearly straight up or down has no facing: nothing changes.
            val fx = forward?.x; val fz = forward?.z
            if (fx == null || fz == null || !(sqrt(fx * fx + fz * fz) >= 0.2f)) { if (!moving) turnedSince = null; return null }
            val target = place(head, forward, home)
            if (!finite(target)) return null
            if (!moving) {
                if (turn(head, current, target) <= TURN_DEG) { turnedSince = null; return null }
                val since = turnedSince ?: nowMs.also { turnedSince = it }
                if (nowMs - since < HOLD_MS) return null
                moving = true
            }
            val k = 1f - exp(-dtMs.coerceIn(0L, 100L) / TAU_MS)
            val next = PotVector(current.x + (target.x - current.x) * k, current.y + (target.y - current.y) * k, current.z + (target.z - current.z) * k)
            if (distance(target, next) < ARRIVE_M) { moving = false; turnedSince = null; return target }
            return next
        }
    }
}
