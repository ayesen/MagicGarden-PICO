package com.ivory.magicgardenspatial.domain.model

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** v1.1 movable panels. Pure rules: no entities, no storage. */
enum class PanelSpace(val key: String) { Shared("shared"), Full("full") }

/** The three plant panels. Expanded and compact forms of one plant share one offset. */
enum class PanelKey(val key: String) {
    Magic("magic"), Todo("todo"), Timer("timer");
    companion object {
        fun of(type: SpatialObjectType): PanelKey? = when (type) {
            SpatialObjectType.MAGIC_TREE -> Magic
            SpatialObjectType.TODO_TREE -> Todo
            SpatialObjectType.TOMATO_CLOCK -> Timer
            else -> null
        }
    }
}

/**
 * Where the player dragged a plant panel, as a distance from the panel's default place on its plant
 * (metres, plant axes). The panel is still a child of its plant, so it follows the plant.
 */
data class PanelOffset(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    val finite get() = x.isFinite() && y.isFinite() && z.isFinite()
    val zero get() = x == 0f && y == 0f && z == 0f
    operator fun plus(o: PanelOffset) = PanelOffset(x + o.x, y + o.y, z + o.z)
    companion object {
        val Zero = PanelOffset()
        /** Storage and drag range: a panel can never be dragged out of reach of its plant. */
        const val LIMIT = 1.5f
        fun limited(o: PanelOffset): PanelOffset = if (!o.finite) Zero else
            PanelOffset(o.x.coerceIn(-LIMIT, LIMIT), o.y.coerceIn(-LIMIT, LIMIT), o.z.coerceIn(-LIMIT, LIMIT))
    }
}

/** Every saved panel offset. A missing entry is the default place. Each space has its own entries. */
data class PanelOffsets(val values: Map<Pair<PanelSpace, PanelKey>, PanelOffset> = emptyMap()) {
    operator fun get(space: PanelSpace, key: PanelKey): PanelOffset = values[space to key] ?: PanelOffset.Zero
    fun with(space: PanelSpace, key: PanelKey, offset: PanelOffset): PanelOffsets {
        val limited = PanelOffset.limited(offset)
        return PanelOffsets(if (limited.zero) values - (space to key) else values + ((space to key) to limited))
    }
    /** "Reset layout": default places for this space's panels. The other space is untouched. */
    fun reset(space: PanelSpace): PanelOffsets = PanelOffsets(values.filterKeys { it.first != space })
}

/** Keeps a panel rectangle (with its grab bar) inside the Workspace volume on one axis. */
object PanelBounds {
    /**
     * @param centre current centre on this axis, [halfSize] half of the panel on this axis, [half] the volume's
     * half extent. @return the correction to add so that the panel is inside, or 0. A panel larger than the
     * volume is centred.
     */
    fun correction(centre: Float, halfSize: Float, half: Float, margin: Float = 0.008f): Float {
        val room = half - margin - halfSize
        if (room <= 0f) return -centre
        return centre.coerceIn(-room, room) - centre
    }
}

/**
 * v1.1: which way a garden panel looks. A panel's direction is never read from a save and never kept from an
 * earlier place: it is worked out from where the panel is and where the player's head is. Turn about the
 * vertical axis toward the head, a limited lean toward the eyes, no roll.
 */
object PanelFacing {
    /** The lean toward the eyes never exceeds this. */
    const val MAX_PITCH_DEG = 30f
    /** A panel that moved less than this keeps its direction (metres). */
    const val MOVED_M = 0.001f

    /** [yaw]: turn about the vertical axis, radians, 0 faces +z. [pitch]: the face tips up by this much, radians. */
    data class Turn(val yaw: Float = 0f, val pitch: Float = 0f) {
        /** Yaw first, then the lean about the panel's own horizontal axis: the panel's edges stay level. */
        val rotation: PotRotation get() {
            if (yaw == 0f && pitch == 0f) return PotRotation()
            val sy = sin(yaw / 2); val cy = cos(yaw / 2); val sx = sin(-pitch / 2); val cx = cos(-pitch / 2)
            return PotRotation(cy * sx, sy * cx, -sy * sx, cy * cx)
        }
    }

    /**
     * The turn of a panel at [panel] that looks at [head] (same coordinates). No head, a value that is not
     * finite, or a head directly above or below the panel: straight ahead (+z), as before this rule.
     */
    fun toward(panel: PotVector, head: PotVector?, maxPitchDeg: Float = MAX_PITCH_DEG): Turn {
        head ?: return Turn()
        val dx = head.x - panel.x; val dy = head.y - panel.y; val dz = head.z - panel.z
        val flat = sqrt(dx * dx + dz * dz)
        if (!flat.isFinite() || !dy.isFinite() || flat < 0.05f) return Turn()
        val limit = (maxPitchDeg * PI / 180).toFloat()
        return Turn(atan2(dx, dz), atan2(dy, flat).coerceIn(-limit, limit))
    }
}

/**
 * v1.1 headset round (2026-12-03): a movable garden panel stays within the player's reach, and a panel that
 * is not within reach, or whose place is not a number, goes back to its default place. Pure rules; the scenes
 * apply them. Places and the head are in the same coordinates (metres).
 *
 * The reachable range is [NEAR_M]..[FAR_M] from the head. A default place can itself be further away (a plant
 * panel sits on its plant, wherever the plant stands), so a moved panel may be as far as its default place plus
 * [SLACK_M]: moving a panel never puts it much further away than it would be without the move.
 */
/**
 * Round 8 (2026-12-05): a plant's panel stays near its plant. Its place may be at most [LIMIT_M] from the plant's
 * own box (any side, above included); dragged further it stops at that distance, and a panel found further away
 * (a saved place, a plant that was moved) is brought back to it. Coordinates: any frame in which the box is
 * axis-aligned (the plant's own).
 */
object PanelTether {
    /** Final tweak 2026-12-06 (owner): 0.3 m; it was 0.6 m. */
    const val LIMIT_M = 0.3f
    private fun near(v: Float, lo: Float, hi: Float) = v.coerceIn(minOf(lo, hi), maxOf(lo, hi))
    /** The distance from [p] to the box; 0 inside it. */
    fun distance(p: PotVector, min: PotVector, max: PotVector): Float =
        PanelReach.distance(p, PotVector(near(p.x, min.x, max.x), near(p.y, min.y, max.y), near(p.z, min.z, max.z)))
    /** [p], or the point at [limit] from the box on the line from the box to [p]. [p] itself when a value is not a number. */
    fun clamp(p: PotVector, min: PotVector, max: PotVector, limit: Float = LIMIT_M): PotVector {
        if (!PanelReach.finite(p) || !PanelReach.finite(min) || !PanelReach.finite(max) || !limit.isFinite() || limit < 0f) return p
        val q = PotVector(near(p.x, min.x, max.x), near(p.y, min.y, max.y), near(p.z, min.z, max.z))
        val d = PanelReach.distance(p, q)
        if (d <= limit) return p
        val k = limit / d
        return PotVector(q.x + (p.x - q.x) * k, q.y + (p.y - q.y) * k, q.z + (p.z - q.z) * k)
    }
}

object PanelReach {
    const val NEAR_M = 0.35f
    const val FAR_M = 1.6f
    const val SLACK_M = 0.30f
    /** One drag report that moves a panel further than this is not a hand movement (the ray met another surface): it is dropped. */
    const val MAX_STEP_M = 0.5f
    private const val EPSILON_M = 0.01f

    fun finite(v: PotVector?): Boolean = v != null && v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    fun distance(a: PotVector, b: PotVector): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
    /** Whether one drag report is a plausible hand movement. */
    fun step(dx: Float, dy: Float, dz: Float): Boolean {
        val length = sqrt(dx * dx + dy * dy + dz * dz)
        return length.isFinite() && length <= MAX_STEP_M
    }
    /** The furthest a moved panel may be from [head]. */
    fun far(head: PotVector, default: PotVector?): Float =
        if (finite(default)) maxOf(FAR_M, distance(default!!, head) + SLACK_M) else FAR_M
    /** The nearest a moved panel may be to [head]: [NEAR_M], or its default place when that is nearer. */
    fun near(head: PotVector, default: PotVector?): Float =
        if (finite(default)) minOf(NEAR_M, distance(default!!, head)) else NEAR_M

    /**
     * Where a dragged panel may go: [wanted], pulled along the line from the head onto the reachable range.
     * Null when [wanted] is not a number (the caller keeps the place it had). Without a head: [wanted].
     */
    fun clamp(wanted: PotVector, head: PotVector?, default: PotVector?): PotVector? {
        if (!finite(wanted)) return null
        if (!finite(head)) return wanted
        val h = head!!
        val d = distance(wanted, h)
        val low = near(h, default); val high = far(h, default)
        if (d in low..high) return wanted
        if (d < 1e-4f) {
            // On the head itself there is no direction: straight ahead (-z), at the nearest allowed distance.
            return PotVector(h.x, h.y, h.z - low)
        }
        val k = (if (d < low) low else high) / d
        return PotVector(h.x + (wanted.x - h.x) * k, h.y + (wanted.y - h.y) * k, h.z + (wanted.z - h.z) * k)
    }

    /**
     * A moved panel at [place] must go back to its default place: its place is not a number, or it is outside
     * the reachable range. Without a head only the number check applies.
     */
    fun lost(place: PotVector?, head: PotVector?, default: PotVector?): Boolean {
        if (!finite(place)) return true
        if (!finite(head)) return false
        val d = distance(place!!, head!!)
        return d > far(head, default) + EPSILON_M || d < near(head, default) - EPSILON_M
    }
}

/**
 * v1.1 headset round: where a plant's rotate bar sits. At the front edge of the plant's footprint (its bounds,
 * as turned), on the side that faces the player, plus a margin, so the bar is never inside the model.
 */
object RotateBarPlace {
    /** Clear distance between the footprint's front edge and the bar's centre line (metres), garden and Workspace. */
    const val FULL_MARGIN_M = 0.05f
    const val SHARED_MARGIN_M = 0.025f

    data class Place(val position: PotVector, /** The bar's turn about the vertical axis: it faces [toward]. 0 faces +z. */ val yaw: Float)

    /**
     * @param position the object's root position; [rotation] its rotation (only the turn about the vertical axis
     * is used); [min], [max] its visual bounds in its own axes; [scale] its root scale.
     * @param toward where the player is (same coordinates as [position]); null, not finite or straight above
     * the object: the front (+z).
     * @return null when the bounds are not usable.
     */
    fun at(position: PotVector, rotation: PotRotation, min: PotVector, max: PotVector, scale: PotVector, toward: PotVector?,
        lift: Float, margin: Float): Place? {
        if (!PanelReach.finite(position) || !PanelReach.finite(min) || !PanelReach.finite(max) || !PanelReach.finite(scale)) return null
        if (max.x < min.x || max.y < min.y || max.z < min.z) return null
        var dx = 0f; var dz = 1f
        if (toward != null && PanelReach.finite(toward)) {
            val tx = toward.x - position.x; val tz = toward.z - position.z
            val flat = sqrt(tx * tx + tz * tz)
            if (flat.isFinite() && flat >= 0.05f) { dx = tx / flat; dz = tz / flat }
        }
        // The direction in the object's own axes (the turn about the vertical axis undone).
        val yaw = PlantYaw.yaw(rotation)
        val c = cos(yaw); val s = sin(yaw)
        val lx = dx * c - dz * s; val lz = dx * s + dz * c
        // How far the turned footprint rectangle reaches in that direction, from the root.
        val sx = kotlin.math.abs(scale.x); val sz = kotlin.math.abs(scale.z)
        val edge = (if (lx >= 0f) max.x else min.x) * sx * lx + (if (lz >= 0f) max.z else min.z) * sz * lz
        val reach = maxOf(edge, 0f) + margin
        return Place(PotVector(position.x + dx * reach, position.y + min.y * kotlin.math.abs(scale.y) + lift, position.z + dz * reach), atan2(dx, dz))
    }

    /** How far [point] is outside the object's footprint rectangle as it is turned (metres, level); negative: inside it. */
    fun outside(point: PotVector, position: PotVector, rotation: PotRotation, min: PotVector, max: PotVector, scale: PotVector): Float {
        val yaw = PlantYaw.yaw(rotation); val c = cos(yaw); val s = sin(yaw)
        val wx = point.x - position.x; val wz = point.z - position.z
        val lx = wx * c - wz * s; val lz = wx * s + wz * c
        val sx = kotlin.math.abs(scale.x); val sz = kotlin.math.abs(scale.z)
        return maxOf(lx - max.x * sx, min.x * sx - lx, lz - max.z * sz, min.z * sz - lz)
    }

    /**
     * Workspace: the bar place [front] (from [at]) kept inside the volume of half size [half]. A plant that stands
     * at the front of the volume has no room in front of it; the bar then goes beside it (the side nearer the
     * middle of the volume that has room), level with its front, so it is never inside the model. With no room on
     * either side the bar stays in front, held inside the volume.
     * @param halfWidth half the bar's width plus its padding; [margin] the clear distance wanted.
     */
    fun inVolume(front: PotVector, position: PotVector, rotation: PotRotation, min: PotVector, max: PotVector, scale: PotVector,
        half: PotVector, halfWidth: Float, margin: Float): PotVector {
        val edge = 0.008f
        val limitX = maxOf(half.x - halfWidth - edge, 0f); val limitY = maxOf(half.y - 0.02f, 0f); val limitZ = maxOf(half.z - edge, 0f)
        fun held(p: PotVector) = PotVector(p.x.coerceIn(-limitX, limitX), p.y.coerceIn(-limitY, limitY), p.z.coerceIn(-limitZ, limitZ))
        val inFront = held(front)
        if (outside(inFront, position, rotation, min, max, scale) >= margin - 0.001f) return inFront
        // The turned footprint's reach to each side and to the front, from the root.
        val yaw = PlantYaw.yaw(rotation); val c = cos(yaw); val s = sin(yaw)
        val sx = kotlin.math.abs(scale.x); val sz = kotlin.math.abs(scale.z)
        var lowX = Float.MAX_VALUE; var highX = -Float.MAX_VALUE; var highZ = -Float.MAX_VALUE
        for (lx in listOf(min.x * sx, max.x * sx)) for (lz in listOf(min.z * sz, max.z * sz)) {
            val wx = lx * c + lz * s; val wz = -lx * s + lz * c
            lowX = minOf(lowX, wx); highX = maxOf(highX, wx); highZ = maxOf(highZ, wz)
        }
        val beside = listOf(position.x + highX + margin + halfWidth, position.x + lowX - margin - halfWidth)
            .filter { kotlin.math.abs(it) <= limitX }.minByOrNull { kotlin.math.abs(it) } ?: return inFront
        return held(PotVector(beside, front.y, position.z + highZ))
    }
}

/** Reward popup in the garden: in front of where the player is looking, turned to face the player. */
object PopupPlacement {
    data class Pose(val x: Float, val y: Float, val z: Float, /** Turn about the vertical axis, radians. 0 faces +z. */ val yaw: Float)

    /**
     * @param forward the looking direction; only its horizontal part is used, so looking up or down does not
     * lift or sink the popup. A direction that is nearly vertical or not finite falls back to straight ahead (-z).
     */
    fun inFront(head: PotVector, forward: PotVector?, distance: Float, belowEye: Float): Pose {
        var fx = forward?.x ?: 0f; var fz = forward?.z ?: -1f
        val length = sqrt(fx * fx + fz * fz)
        if (!length.isFinite() || length < 0.2f) { fx = 0f; fz = -1f } else { fx /= length; fz /= length }
        // The panel's face (+z at yaw 0) turns back toward the player.
        return Pose(head.x + fx * distance, head.y - belowEye, head.z + fz * distance, atan2(-fx, -fz))
    }
}
