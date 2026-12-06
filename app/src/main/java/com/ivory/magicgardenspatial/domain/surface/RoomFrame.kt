package com.ivory.magicgardenspatial.domain.surface

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v1.1 (2026-12-05, round 7): the room garden's own coordinates.
 *
 * The headset puts the Stage's origin at the player's head, turned the way they look, every time the garden
 * opens. A pose saved in Stage coordinates is therefore only "in front of where I stood and looked last time":
 * after a look behind and a switch, everything was laid out again round the new facing.
 *
 * Saved poses of the room garden are in ROOM coordinates: the Stage coordinates of the session in which the
 * room's reference anchor was made. A [RoomFrame] takes them to this session's Stage coordinates ([toStage]) and
 * back ([toRoom]). It is upright: a turn by [yaw] about the vertical axis, then a move. The identity frame
 * returns its argument unchanged (the Immersive Garden, the emulator without anchors, a room whose anchor was
 * made in this session), so nothing is rounded where nothing has to be converted.
 */
data class RoomFrame(val yaw: Float = 0f, val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    val identity: Boolean get() = yaw == 0f && x == 0f && y == 0f && z == 0f

    fun toStage(p: PotVector): PotVector {
        if (identity) return p
        val c = cos(yaw); val s = sin(yaw)
        return PotVector(p.x * c + p.z * s + x, p.y + y, -p.x * s + p.z * c + z)
    }

    fun toRoom(p: PotVector): PotVector {
        if (identity) return p
        val c = cos(yaw); val s = sin(yaw)
        val dx = p.x - x; val dz = p.z - z
        return PotVector(dx * c - dz * s, p.y - y, dx * s + dz * c)
    }

    fun toStage(t: PotTransform): PotTransform = if (identity) t else t.copy(position = toStage(t.position), rotation = turned(t.rotation, yaw))
    fun toRoom(t: PotTransform): PotTransform = if (identity) t else t.copy(position = toRoom(t.position), rotation = turned(t.rotation, -yaw))

    /** Where a world-fixed point is: [yaw] is the heading of its own front (+z) about the vertical axis. */
    data class Mark(val x: Float, val y: Float, val z: Float, val yaw: Float) {
        val finite: Boolean get() = x.isFinite() && y.isFinite() && z.isFinite() && yaw.isFinite()
    }

    companion object {
        val Identity = RoomFrame()
        /** A frame this close to "no change" is the identity: under 0.03 degrees and 1 mm. */
        const val SNAP_YAW = 0.0005f
        const val SNAP_M = 0.001f

        /**
         * The frame in which a world-fixed mark saved at [room] (room coordinates) is at [stage] now (Stage
         * coordinates). Null when either is not a number.
         */
        fun between(room: Mark, stage: Mark): RoomFrame? {
            if (!room.finite || !stage.finite) return null
            val yaw = wrap(stage.yaw - room.yaw)
            val c = cos(yaw); val s = sin(yaw)
            val frame = RoomFrame(yaw, stage.x - (room.x * c + room.z * s), stage.y - room.y, stage.z - (-room.x * s + room.z * c))
            return if (abs(frame.yaw) < SNAP_YAW && abs(frame.x) < SNAP_M && abs(frame.y) < SNAP_M && abs(frame.z) < SNAP_M) Identity else frame
        }

        /** [stage] (a mark seen now) in the room coordinates of [frame]. */
        fun markInRoom(frame: RoomFrame, stage: Mark): Mark {
            val p = frame.toRoom(PotVector(stage.x, stage.y, stage.z))
            return Mark(p.x, p.y, p.z, wrap(stage.yaw - frame.yaw))
        }

        /** The heading of a rotation's front (+z) about the vertical axis; null when the front points straight up or down. */
        fun heading(q: PotRotation): Float? {
            val fx = 2f * (q.x * q.z + q.w * q.y); val fz = 1f - 2f * (q.x * q.x + q.y * q.y)
            val level = sqrt(fx * fx + fz * fz)
            return if (level.isFinite() && level > 0.2f) atan2(fx, fz) else null
        }

        fun wrap(a: Float): Float {
            var r = a % (2 * Math.PI.toFloat())
            if (r > Math.PI) r -= 2 * Math.PI.toFloat()
            if (r < -Math.PI) r += 2 * Math.PI.toFloat()
            return r
        }

        /** [q] turned by [yaw] about the vertical axis of the frame it is in (applied after [q]). */
        private fun turned(q: PotRotation, yaw: Float): PotRotation {
            val a = PotRotation(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))
            val r = PotRotation(
                a.w * q.x + a.x * q.w + a.y * q.z - a.z * q.y,
                a.w * q.y - a.x * q.z + a.y * q.w + a.z * q.x,
                a.w * q.z + a.x * q.y - a.y * q.x + a.z * q.w,
                a.w * q.w - a.x * q.x - a.y * q.y - a.z * q.z)
            val n = sqrt(r.x * r.x + r.y * r.y + r.z * r.z + r.w * r.w)
            return if (!n.isFinite() || n < 1e-6f) q else PotRotation(r.x / n, r.y / n, r.z / n, r.w / n)
        }
    }
}

/** The room's reference anchor: its system ID and where it is in room coordinates. */
data class RoomFrameRecord(val anchorId: String, val mark: RoomFrame.Mark)
