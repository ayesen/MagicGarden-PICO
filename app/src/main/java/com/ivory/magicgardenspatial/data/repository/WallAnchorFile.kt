package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.decor.WallAnchorRecord
import com.ivory.magicgardenspatial.domain.decor.WallAnchorRepository
import com.ivory.magicgardenspatial.domain.decor.WallAnchorStore
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotVector
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.abs

/**
 * `wall-decor-anchors-v1.properties` (v1.1, new and separate): for each hung item the ID of its world anchor
 * and the item's pose in the anchor's frame. Strict, checksummed text; unknown, damaged or future content is
 * rejected, never guessed. The decorations file is not changed by it.
 */
object WallAnchorCodec {
    const val HEADER = "magic-garden-wall-anchors-v1"
    const val MAX_BYTES = 16 * 1024

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun validate(records: List<WallAnchorRecord>) {
        require(records.size <= WallAnchorStore.MAX_RECORDS) { "Too many wall anchors" }
        require(records.map { it.decorId }.distinct().size == records.size) { "Duplicate wall anchor" }
        for (r in records) {
            require(UUID.fromString(r.decorId).toString() == r.decorId && UUID.fromString(r.anchorId).toString() == r.anchorId) { "Invalid wall anchor ID" }
            val (p, q) = r.position to r.rotation
            require(listOf(p.x, p.y, p.z, q.x, q.y, q.z, q.w).all { it.isFinite() }) { "Invalid wall anchor pose" }
            require(listOf(p.x, p.y, p.z).all { abs(it) <= 20f }) { "Wall anchor pose out of range" }
            require(abs(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w - 1f) < 0.001f) { "Invalid wall anchor rotation" }
        }
    }

    fun encode(records: List<WallAnchorRecord>): ByteArray {
        validate(records)
        val body = buildString {
            append(HEADER).append("\n")
            append("count=").append(records.size).append("\n")
            for (r in records) append("anchor=").append(listOf(r.decorId, r.anchorId, r.position.x, r.position.y, r.position.z,
                r.rotation.x, r.rotation.y, r.rotation.z, r.rotation.w).joinToString("|")).append("\n")
        }
        return (body + "sha256=" + hash(body) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): List<WallAnchorRecord> {
        require(bytes.size <= MAX_BYTES) { "Wall anchors file too large" }
        val lines = String(bytes, Charsets.UTF_8).split("\n")
        require(lines.size >= 4 && lines.last().isEmpty() && lines[0] == HEADER) { "Invalid wall anchors file" }
        val body = lines.dropLast(2).joinToString("\n") + "\n"
        require(lines[lines.size - 2] == "sha256=" + hash(body)) { "Wall anchors checksum mismatch" }
        require(lines[1].startsWith("count=")) { "Invalid wall anchors field" }
        val count = lines[1].removePrefix("count=").let { text -> text.toInt().also { require(it.toString() == text) { "Invalid wall anchors number" } } }
        require(count in 0..WallAnchorStore.MAX_RECORDS && lines.size == count + 4) { "Invalid wall anchors count" }
        fun real(text: String): Float = text.toFloat().also { require(it.isFinite() && it.toString() == text) { "Invalid wall anchors value" } }
        val records = lines.subList(2, 2 + count).map { line ->
            require(line.startsWith("anchor=")) { "Invalid wall anchors record" }
            val f = line.removePrefix("anchor=").split("|")
            require(f.size == 9) { "Invalid wall anchors record" }
            val v = f.drop(2).map(::real)
            WallAnchorRecord(f[0], f[1], PotVector(v[0], v[1], v[2]), PotRotation(v[3], v[4], v[5], v[6]))
        }
        validate(records)
        return records
    }
}

/** fsync, then atomic rename. A file this version cannot read is never replaced. */
class FileWallAnchorRepository(private val file: File) : WallAnchorRepository {
    @Synchronized override fun load(): List<WallAnchorRecord> {
        if (!file.exists()) return emptyList()
        require(file.isFile && file.length() <= WallAnchorCodec.MAX_BYTES) { "Wall anchors file too large" }
        return WallAnchorCodec.decode(file.readBytes())
    }

    @Synchronized override fun save(records: List<WallAnchorRecord>) {
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Cannot create wall anchors directory" } }
        val bytes = WallAnchorCodec.encode(records)
        if (file.exists()) WallAnchorCodec.decode(file.readBytes())
        val temporary = File(file.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    companion object { const val NAME = "wall-decor-anchors-v1.properties" }
}
