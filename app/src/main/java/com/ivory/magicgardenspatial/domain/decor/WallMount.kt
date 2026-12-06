package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.domain.ivy.IvyWall
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v1.1 wall decorations: one detected wall as it was at one moment, in Stage metres. It is a copy: later
 * updates of the live wall do not change it, so an item that slides along it does not jump when the headset
 * re-estimates the wall (the lesson from Ivy painting). [normal] is level and points into the room.
 */
data class WallFace(val id: String, val vertices: List<SurfacePoint>, val indices: List<Int>, val normal: SurfacePoint) {
    val origin: SurfacePoint get() = vertices.first()
    val minY: Float get() = vertices.minOf { it.y }
    val maxY: Float get() = vertices.maxOf { it.y }
}

/**
 * Pure rules for items that hang on a wall. Only a detected wall is a mount (the Ivy wall rule: vertical, flat,
 * labelled WALL or unlabelled; never a floor, table, ceiling, door or window). An item is flush on the wall,
 * always upright, and faces out of it.
 */
object WallMount {
    /** A new item hangs this far below the eyes ("about eye height"). */
    const val EYE_DROP_M = 0.10f
    /** A new item is looked for on walls up to this far away. */
    const val MAX_REACH_M = 6f
    const val MIN_REACH_M = 0.30f
    /** An item belongs to a wall when it is within this distance of the wall's plane. */
    const val SEAT_M = 0.20f
    /** The item's root is this far in front of the wall, so its back does not shimmer against the wall overlay. */
    const val LIFT_M = 0.002f
    /** New items are hung at least this far apart. */
    const val MIN_GAP_M = 0.32f
    /** A new item is kept this far inside the wall's top and bottom edge. */
    const val EDGE_M = 0.25f
    /** Directions tried for a new item, in degrees left and right of where the player looks. */
    val FAN_DEG = listOf(0f, -15f, 15f, -30f, 30f, -45f, 45f)

    private fun unit(v: SurfacePoint): SurfacePoint? = v.length().takeIf { it > 1e-5f && it.isFinite() }?.let { v * (1f / it) }

    /**
     * A frozen copy of [wall], facing the side [toward] is on (the player's head); null for a plane that is
     * not a wall. Without [toward] the wall's own front is used.
     */
    fun face(wall: IvyWall, toward: SurfacePoint?): WallFace? {
        if (!wall.valid) return null
        val vertices = wall.local.vertices.map(wall.pose::toStage)
        if (vertices.size < 3 || vertices.any { !it.finite() }) return null
        val raw = wall.pose.directionToStage(wall.normal)
        // Level: an item on the wall is upright even when the wall estimate leans a little.
        var n = unit(SurfacePoint(raw.x, 0f, raw.z)) ?: return null
        if (toward != null && toward.finite() && (toward - vertices.first()).dot(n) < 0f) n = n * -1f
        return WallFace(wall.id, vertices, wall.local.indices, n)
    }

    /** Signed distance of [p] in front of the wall's plane. */
    fun distance(face: WallFace, p: SurfacePoint): Float = (p - face.origin).dot(face.normal)

    fun project(face: WallFace, p: SurfacePoint): SurfacePoint = p - face.normal * distance(face, p)

    /** [p], taken onto the wall's plane, lies on the wall itself (inside one of its triangles). */
    fun on(face: WallFace, p: SurfacePoint): Boolean {
        if (!p.finite() || face.indices.size % 3 != 0) return false
        val q = project(face, p)
        return face.indices.chunked(3).any { t ->
            val a = face.vertices[t[0]]; val b = face.vertices[t[1]]; val c = face.vertices[t[2]]
            val v0 = b - a; val v1 = c - a; val v2 = q - a
            val d00 = v0.dot(v0); val d01 = v0.dot(v1); val d11 = v1.dot(v1); val d20 = v2.dot(v0); val d21 = v2.dot(v1)
            val den = d00 * d11 - d01 * d01
            if (abs(den) < 1e-9f) false else {
                val v = (d11 * d20 - d01 * d21) / den; val w = (d00 * d21 - d01 * d20) / den
                v >= -1e-4f && w >= -1e-4f && v + w <= 1.0001f
            }
        }
    }

    /** Upright, facing out of the wall: a turn about the vertical axis that takes the item's front (+z) to the normal. */
    fun rotation(normal: SurfacePoint): PotRotation {
        val yaw = atan2(normal.x, normal.z)
        return PotRotation(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))
    }

    /** The saved pose of an item whose back-centre is at [p] on the wall. */
    fun pose(face: WallFace, p: SurfacePoint): PotTransform {
        val at = project(face, p) + face.normal * LIFT_M
        return PotTransform(PotVector(at.x, at.y, at.z), rotation(face.normal))
    }

    /**
     * Where an item at [from] is after a drag by [delta]: the movement along the wall only, never off the wall.
     * When the whole step would leave the wall, the sideways part alone, then the vertical part alone, is tried;
     * otherwise the item stays.
     */
    fun slide(face: WallFace, from: SurfacePoint, delta: SurfacePoint): SurfacePoint {
        val start = project(face, from) + face.normal * LIFT_M
        if (!delta.finite()) return start
        val along = delta - face.normal * delta.dot(face.normal)
        val up = SurfacePoint(0f, along.y, 0f)
        val side = SurfacePoint(along.x, 0f, along.z)
        for (step in listOf(along, side, up)) {
            val next = start + step
            if (on(face, next)) return next
        }
        return start
    }

    /** A hand point over two walls stays with the wall the item is on until the other is this much nearer. */
    const val SWITCH_MARGIN_M = 0.08f
    /** The hand point is never kept further than this from where the item is (so it comes back at once). */
    const val OVERSHOOT_M = 0.35f

    data class Glide(val face: WallFace, val point: SurfacePoint, val hand: SurfacePoint)

    /**
     * Round 7: a dragged item goes onto any wall. [hand] is where the drag has taken the item's free point (its
     * place plus every drag step, not held to a wall); the item is on the wall under that point: of the walls in
     * [faces] that cover it, the nearest, staying with [current] unless another is [SWITCH_MARGIN_M] nearer. Over
     * no wall the item slides along [current] as before ([slide]) and never leaves it. [last] is where the item is.
     * The returned hand point is the one to continue from (over no wall it is held within [OVERSHOOT_M] of the item).
     */
    fun glide(faces: Collection<WallFace>, current: WallFace, last: SurfacePoint, hand: SurfacePoint): Glide {
        val here = project(current, last) + current.normal * LIFT_M
        if (!hand.finite()) return Glide(current, here, here)
        val covering = (faces.filter { it.id != current.id } + current).filter { on(it, hand) }
        val best = covering.minByOrNull { abs(distance(it, hand)) }
        val stay = covering.firstOrNull { it === current }
        val face = when {
            best == null -> null
            stay != null && abs(distance(best, hand)) + SWITCH_MARGIN_M >= abs(distance(stay, hand)) -> stay
            else -> best
        }
        val point = if (face != null) project(face, hand) + face.normal * LIFT_M else slide(current, here, hand - here)
        // Over a wall the hand point is free (it may be anywhere in the room in front of that wall); over no wall
        // it is held near the item, so the item follows again as soon as the hand comes back.
        val off = hand - point; val far = off.length()
        val kept = if (face == null && far.isFinite() && far > OVERSHOOT_M) point + off * (OVERSHOOT_M / far) else hand
        return Glide(face ?: current, point, kept)
    }

    /** The wall an item at [position] hangs on: the nearest one whose plane is within [SEAT_M] and that covers the item. */
    fun seat(faces: Collection<WallFace>, position: SurfacePoint): WallFace? =
        faces.filter { abs(distance(it, position)) <= SEAT_M && on(it, position) }.minByOrNull { abs(distance(it, position)) }

    data class Spot(val face: WallFace, val point: SurfacePoint)

    /**
     * Where a new item hangs: on the nearest wall in front of the player, about eye height, clear of the items
     * in [taken]. Null when no wall is in front (the caller shows a hint and places nothing).
     */
    fun spot(faces: Collection<WallFace>, head: SurfacePoint, forward: SurfacePoint, taken: Collection<SurfacePoint> = emptyList()): Spot? {
        if (!head.finite() || faces.isEmpty()) return null
        val f = unit(SurfacePoint(forward.x, 0f, forward.z).takeIf { it.finite() } ?: SurfacePoint(0f, 0f, -1f)) ?: SurfacePoint(0f, 0f, -1f)
        val height = head.y - EYE_DROP_M
        for (angle in FAN_DEG) {
            val a = Math.toRadians(angle.toDouble()); val c = cos(a).toFloat(); val s = sin(a).toFloat()
            val d = SurfacePoint(f.x * c + f.z * s, 0f, -f.x * s + f.z * c)
            val origin = SurfacePoint(head.x, height, head.z)
            val hits = faces.mapNotNull { face ->
                val toward = d.dot(face.normal)
                if (toward > -0.2f) return@mapNotNull null // The player must look at the wall's room side.
                val t = (face.origin - origin).dot(face.normal) / toward
                if (!t.isFinite() || t < MIN_REACH_M || t > MAX_REACH_M) return@mapNotNull null
                val p = origin + d * t
                // A low or high wall: the item is kept inside its top and bottom edge.
                val low = face.minY + EDGE_M; val high = face.maxY - EDGE_M
                val y = if (low <= high) p.y.coerceIn(low, high) else (face.minY + face.maxY) / 2f
                free(face, SurfacePoint(p.x, y, p.z), taken)?.let { Triple(face, it, t) }
            }
            hits.minByOrNull { it.third }?.let { return Spot(it.first, it.second) }
        }
        return null
    }

    /** [p] itself, or the nearest place beside it on the wall that is [MIN_GAP_M] clear of every item in [taken]. */
    private fun free(face: WallFace, p: SurfacePoint, taken: Collection<SurfacePoint>): SurfacePoint? {
        val tangent = unit(SurfacePoint(face.normal.z, 0f, -face.normal.x)) ?: return null
        for (k in listOf(0, 1, -1, 2, -2, 3, -3, 4, -4)) {
            val q = project(face, p + tangent * (k * MIN_GAP_M))
            if (on(face, q) && taken.none { (project(face, it) - q).length() < MIN_GAP_M - 1e-4f && abs(distance(face, it)) <= SEAT_M }) return q
        }
        return null
    }

    /** How far a rotation is from upright, as the length of the tilt of its vertical axis (0 = upright). */
    fun tilt(q: PotRotation): Float {
        val x = 2f * (q.x * q.y - q.w * q.z); val z = 2f * (q.y * q.z + q.w * q.x)
        return sqrt(x * x + z * z)
    }
}

/**
 * The world anchor of one hung item: the anchor's ID and the item's pose in the anchor's own frame. Kept apart
 * from the decorations file (a new, separate file), so the decorations format is unchanged. An item without a
 * record, or whose anchor is not found, hangs at its saved Stage pose.
 */
data class WallAnchorRecord(val decorId: String, val anchorId: String, val position: PotVector, val rotation: PotRotation)

interface WallAnchorRepository {
    /** Empty when nothing was saved. Throws for an unreadable, unsupported or future file. */
    fun load(): List<WallAnchorRecord>
    fun save(records: List<WallAnchorRecord>)
}

/**
 * Profile-owned anchor references of hung items. An unreadable file is kept as it is and never overwritten:
 * the items then use their saved Stage poses and no new reference is stored.
 */
class WallAnchorStore(private val repository: WallAnchorRepository, private val readOnly: Boolean = false) {
    private var records: MutableMap<String, WallAnchorRecord>? = null
    @Volatile var blocked: String? = null; private set

    @Synchronized fun load(): List<WallAnchorRecord> {
        records?.let { return it.values.toList() }
        val loaded = try { repository.load() } catch (e: Exception) { blocked = e.message ?: "Wall anchors unreadable; file preserved"; emptyList() }
        if (readOnly && blocked == null) blocked = "Read-only profile"
        records = loaded.associateByTo(linkedMapOf()) { it.decorId }
        return loaded
    }

    /** @return false when nothing was stored (the reference is then only kept until the app closes). */
    @Synchronized fun put(record: WallAnchorRecord): Boolean {
        load(); val map = records!!
        val before = map[record.decorId]
        map[record.decorId] = record
        return write(map) { if (before == null) map.remove(record.decorId) else map[record.decorId] = before }
    }

    @Synchronized fun remove(decorId: String): Boolean {
        load(); val map = records!!
        val before = map.remove(decorId) ?: return true
        return write(map) { map[decorId] = before }
    }

    private fun write(map: Map<String, WallAnchorRecord>, undo: () -> Unit): Boolean {
        if (blocked != null) return false
        return try { repository.save(map.values.toList()); true } catch (e: Exception) { undo(); false }
    }

    companion object { const val MAX_RECORDS = DecorRules.MAX_RECORDS }
}
