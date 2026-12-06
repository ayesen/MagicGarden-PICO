package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.decor.*
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * `garden-decorations-v1.properties`: strict, checksummed text. Unknown, damaged or future content is
 * rejected, never guessed. One line per placed item; numbers are written in their shortest exact form.
 */
object DecorCodec {
    const val HEADER = "magic-garden-decorations-v1"
    const val MAX_BYTES = 16 * 1024

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun encode(snapshot: DecorSnapshot): ByteArray {
        DecorRules.validate(snapshot)
        val body = buildString {
            append(HEADER).append("\n")
            append("next=").append(snapshot.nextOrder).append("\n")
            append("count=").append(snapshot.records.size).append("\n")
            for (r in snapshot.records) {
                val (p, q, s) = r.transform
                append("item=").append(listOf(r.id, r.type.key, r.order.toString(), p.x, p.y, p.z, q.x, q.y, q.z, q.w, s.x, s.y, s.z)
                    .joinToString("|")).append("\n")
            }
        }
        return (body + "sha256=" + hash(body) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): DecorSnapshot {
        require(bytes.size <= MAX_BYTES) { "Decorations file too large" }
        val lines = String(bytes, Charsets.UTF_8).split("\n")
        require(lines.size >= 5 && lines.last().isEmpty() && lines[0] == HEADER) { "Invalid decorations file" }
        val body = lines.dropLast(2).joinToString("\n") + "\n"
        require(lines[lines.size - 2] == "sha256=" + hash(body)) { "Decorations checksum mismatch" }
        fun whole(text: String): Long = text.toLong().also { require(it.toString() == text) { "Invalid decorations number" } }
        fun field(line: String, key: String): Long {
            require(line.startsWith("$key=")) { "Invalid decorations field" }
            return whole(line.removePrefix("$key="))
        }
        val next = field(lines[1], "next")
        val count = field(lines[2], "count")
        require(count in 0..DecorRules.MAX_RECORDS && lines.size == count.toInt() + 5) { "Invalid decorations count" }
        fun real(text: String): Float = text.toFloat().also { require(it.isFinite() && it.toString() == text) { "Invalid decorations value" } }
        val records = lines.subList(3, 3 + count.toInt()).map { line ->
            require(line.startsWith("item=")) { "Invalid decorations record" }
            val f = line.removePrefix("item=").split("|")
            require(f.size == 13) { "Invalid decorations record" }
            val type = DecorType.of(f[1]) ?: throw IllegalArgumentException("Unknown decoration type")
            val v = f.drop(3).map(::real)
            DecorRecord(f[0], type, whole(f[2]), PotTransform(PotVector(v[0], v[1], v[2]), PotRotation(v[3], v[4], v[5], v[6]), PotVector(v[7], v[8], v[9])))
        }
        return DecorSnapshot(next, records)
    }
}

/**
 * Called on an IO worker. fsync, then atomic rename. The last readable file is kept as `.bak` before it is
 * replaced; a backup is never restored automatically.
 */
class FileDecorRepository(private val file: File) : DecorRepository {
    @Synchronized override fun load(): DecorSnapshot? {
        if (!file.exists()) return null
        require(file.isFile && file.length() <= DecorCodec.MAX_BYTES) { "Decorations file too large" }
        return DecorCodec.decode(file.readBytes())
    }

    @Synchronized override fun save(snapshot: DecorSnapshot) {
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Cannot create decorations directory" } }
        val bytes = DecorCodec.encode(snapshot)
        if (file.exists()) {
            // Never replace a file this version cannot read.
            val old = file.readBytes()
            DecorCodec.decode(old)
            write(File(file.path + ".bak"), old)
        }
        write(file, bytes)
    }

    private fun write(target: File, bytes: ByteArray) {
        val temporary = File(target.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    companion object { const val NAME = "garden-decorations-v1.properties" }
}
