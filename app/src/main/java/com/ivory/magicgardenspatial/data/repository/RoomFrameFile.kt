package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.surface.RoomFrame
import com.ivory.magicgardenspatial.domain.surface.RoomFrameRecord
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs

/**
 * `room-frame-v1.properties` (v1.1, 2026-12-05, new and separate): the ID of the room garden's reference world
 * anchor and where that anchor is in room coordinates. Strict, checksummed text; unknown, damaged or future
 * content is rejected, never guessed. No other save file is changed by it: the plants' and decorations' files keep
 * their format and their numbers.
 */
object RoomFrameCodec {
    const val HEADER = "magic-garden-room-frame-v1"
    const val MAX_BYTES = 1024

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun validate(record: RoomFrameRecord) {
        require(UUID.fromString(record.anchorId).toString() == record.anchorId) { "Invalid room anchor ID" }
        val m = record.mark
        require(m.finite) { "Invalid room anchor pose" }
        require(listOf(m.x, m.y, m.z).all { abs(it) <= 50f } && abs(m.yaw) <= 3.2f) { "Room anchor pose out of range" }
    }

    fun encode(record: RoomFrameRecord): ByteArray {
        validate(record)
        val m = record.mark
        val body = "$HEADER\nanchor=${record.anchorId}\npose=${listOf(m.x, m.y, m.z, m.yaw).joinToString("|")}\n"
        return (body + "sha256=" + hash(body) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): RoomFrameRecord {
        require(bytes.size <= MAX_BYTES) { "Room frame file too large" }
        val lines = String(bytes, Charsets.UTF_8).split("\n")
        require(lines.size == 5 && lines.last().isEmpty() && lines[0] == HEADER) { "Invalid room frame file" }
        val body = lines.take(3).joinToString("\n") + "\n"
        require(lines[3] == "sha256=" + hash(body)) { "Room frame checksum mismatch" }
        require(lines[1].startsWith("anchor=") && lines[2].startsWith("pose=")) { "Invalid room frame field" }
        fun real(text: String): Float = text.toFloat().also { require(it.isFinite() && it.toString() == text) { "Invalid room frame value" } }
        val v = lines[2].removePrefix("pose=").split("|").also { require(it.size == 4) { "Invalid room frame pose" } }.map(::real)
        return RoomFrameRecord(lines[1].removePrefix("anchor="), RoomFrame.Mark(v[0], v[1], v[2], v[3])).also(::validate)
    }
}

/**
 * Profile-owned. Missing: no reference yet. Unreadable, unsupported or future: [blocked] is set, the file is kept
 * as it is and never overwritten, and the garden uses the Stage's own coordinates (as before this file existed).
 * fsync, then atomic rename.
 */
class RoomFrameStore(private val file: File, private val readOnly: Boolean = false) {
    @Volatile var blocked: String? = if (readOnly) "Read-only profile" else null; private set

    @Synchronized fun load(): RoomFrameRecord? {
        if (!file.exists()) return null
        return try {
            require(file.isFile && file.length() <= RoomFrameCodec.MAX_BYTES) { "Room frame file too large" }
            RoomFrameCodec.decode(file.readBytes())
        } catch (e: Exception) { blocked = e.message ?: "Room frame unreadable; file preserved"; null }
    }

    /** @return false when nothing was stored (the reference is then kept only until the garden closes). */
    @Synchronized fun save(record: RoomFrameRecord): Boolean {
        if (blocked != null) return false
        return try {
            file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Cannot create the room frame directory" } }
            val bytes = RoomFrameCodec.encode(record)
            val temporary = File(file.path + ".tmp")
            try {
                FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { temporary.delete() }
            true
        } catch (e: Exception) { false }
    }

    companion object { const val NAME = "room-frame-v1.properties" }
}
