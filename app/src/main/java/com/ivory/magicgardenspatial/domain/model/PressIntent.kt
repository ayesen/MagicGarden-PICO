package com.ivory.magicgardenspatial.domain.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v1.1 edit interaction: one rule for "tap or drag" on every native target (system button, plants, items,
 * rotate bars). A press becomes a drag once it has travelled [DISTANCE_M] or lasted [HOLD_MS]; before that
 * nothing moves. A press released earlier is a tap. Pure: the caller supplies the time and the travel.
 */
class PressIntent(private val distance: Float = DISTANCE_M, private val holdMs: Long = HOLD_MS) {
    private var startedAt = 0L
    private var x = 0f; private var y = 0f; private var z = 0f
    var active = false; private set
    /** The press has become a drag. Never goes back to false within one press. */
    var dragging = false; private set

    fun begin(now: Long) { active = true; dragging = false; startedAt = now; x = 0f; y = 0f; z = 0f }

    /**
     * A movement report of this press ([dx],[dy],[dz] in metres since the last report).
     * @return true when the press is a drag (now or already); the report that crosses the line is the first to move anything.
     */
    fun travel(dx: Float, dy: Float, dz: Float, now: Long): Boolean {
        if (!active) return false
        if (dragging) return true
        if (dx.isFinite() && dy.isFinite() && dz.isFinite()) { x += dx; y += dy; z += dz }
        if (sqrt(x * x + y * y + z * z) > distance || now - startedAt > holdMs) dragging = true
        return dragging
    }

    /** Ends the press. @return true when it was a tap: it never became a drag and was not held too long. */
    fun end(now: Long): Boolean {
        if (!active) return false
        val tap = !dragging && now - startedAt <= holdMs
        active = false; dragging = false
        return tap
    }

    fun cancel() { active = false; dragging = false }

    companion object {
        const val DISTANCE_M = 0.01f
        const val HOLD_MS = 250L
    }
}

/**
 * v1.1 edit interaction: turning a plant or an item about the vertical axis in steps of [STEP_DEG].
 * The turn is part of the saved rotation that every placed object already has, so no save format changes
 * and an older save simply keeps its orientation. Pure quaternion arithmetic (x, y, z, w; y is up).
 */
object PlantYaw {
    const val STEP_DEG = 10
    /** Steps one drag of the rotate handle can reach to each side. */
    const val MAX_HANDLE_STEPS = 9

    private fun multiply(a: PotRotation, b: PotRotation) = PotRotation(
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z)

    private fun normalized(q: PotRotation): PotRotation {
        val n = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (!n.isFinite() || n < 1e-6f) PotRotation() else PotRotation(q.x / n, q.y / n, q.z / n, q.w / n)
    }

    /** A turn about the vertical axis. Positive is counter-clockwise seen from above. */
    fun about(radians: Float) = PotRotation(0f, sin(radians / 2), 0f, cos(radians / 2))

    /** [rotation] turned by [steps] steps about the world's vertical axis. Positive = counter-clockwise from above. */
    fun turned(rotation: PotRotation, steps: Int): PotRotation =
        if (steps == 0) rotation else normalized(multiply(about((steps * STEP_DEG * PI / 180).toFloat()), rotation))

    /** How far [rotation] is turned about the vertical axis, in radians (its twist). 0 for an unturned object. */
    fun yaw(rotation: PotRotation): Float = if (rotation.y == 0f && rotation.w == 0f) 0f else 2 * atan2(rotation.y, rotation.w)

    /**
     * The rotation that undoes the turn of [rotation] for something attached to the object (its panels):
     * with it the attachment keeps the direction it had before the object was turned.
     */
    fun counter(rotation: PotRotation): PotRotation = yaw(rotation).let { if (it == 0f) PotRotation() else about(-it) }

    /** [first] applied in the frame that [outer] turned: the rotation "outer, then first inside it". Exactly [first] or [outer] when the other is the identity. */
    fun compose(outer: PotRotation, first: PotRotation): PotRotation = when {
        outer == PotRotation() -> first
        first == PotRotation() -> outer
        else -> normalized(multiply(outer, first))
    }

    /** [v] rotated by [q]. */
    fun rotate(q: PotRotation, v: PotVector): PotVector {
        val p = multiply(multiply(q, PotRotation(v.x, v.y, v.z, 0f)), PotRotation(-q.x, -q.y, -q.z, q.w))
        return PotVector(p.x, p.y, p.z)
    }

    /**
     * Steps for a handle pulled [offset] metres along its bar, one step per [notch] metres. Pulling to the right
     * is positive: the side of the object that faces the player follows the handle.
     */
    fun handleSteps(offset: Float, notch: Float): Int =
        if (!offset.isFinite() || notch <= 0f) 0 else (offset / notch).roundToInt().coerceIn(-MAX_HANDLE_STEPS, MAX_HANDLE_STEPS)
}
