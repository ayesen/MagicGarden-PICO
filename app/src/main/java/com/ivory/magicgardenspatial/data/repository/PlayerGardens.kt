package com.ivory.magicgardenspatial.data.repository

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 1.1.0 "Start over" (2026-12-06). Where the player's garden is saved, and its backups. Plain files; no Android.
 *
 * The first garden lives in [root] itself (every save of 1.0.0 and of 1.1.0 before this). "Start over" never moves,
 * rewrites or deletes it: it copies the garden's files into a new folder under [backups], checks every copy by
 * hash, creates an empty folder under [gardens] for the new garden and names that folder in the pointer file.
 * From then on the app reads and writes only the new folder. The earlier garden's files stay where they were.
 *
 * A pointer that is missing, unreadable or names a folder that is not there means [root]: an earlier garden is
 * shown rather than an empty one (the pointer file is kept as it is).
 */
class PlayerGardens(val root: File, private val now: () -> Long = System::currentTimeMillis) {
    val gardens = File(root, GARDENS)
    val backups = File(root, BACKUPS)
    private val pointer = File(root, POINTER)

    data class Backup(val folder: File, val files: Map<String, String>)

    /** The folder of the garden in use. Never throws. */
    fun current(): File = try {
        if (!pointer.isFile || pointer.length() > 256) root else {
            val lines = pointer.readText().split('\n')
            val name = lines.getOrNull(1).orEmpty()
            if (lines.size != 3 || lines[0] != HEADER || lines[2].isNotEmpty() || !NAME.matches(name)) root
            else File(gardens, name).canonicalFile.takeIf { it.isDirectory && it.parentFile == gardens.canonicalFile } ?: root
        }
    } catch (e: Exception) { root }

    /** Whether [name] is a save of a garden kept in [root] (not this class's own files, not a DEV tool's). */
    private fun saved(file: File) = file.isFile && file.name != POINTER && !file.name.startsWith("developer-") && !file.name.endsWith(".tmp")

    /**
     * Copies every file of [garden] (its own level only) into a new backup folder and checks each copy by hash.
     * Throws when a copy cannot be made or does not match; the garden is untouched either way.
     */
    fun backup(garden: File): Backup {
        val folder = unique(backups)
        val hashes = sortedMapOf<String, String>()
        for (file in garden.listFiles().orEmpty().filter(::saved).sortedBy { it.name }) {
            val bytes = file.readBytes()
            val copy = File(folder, file.name)
            FileOutputStream(copy).use { it.write(bytes); it.fd.sync() }
            val hash = sha256(bytes)
            check(sha256(copy.readBytes()) == hash) { "Backup copy differs: ${file.name}" }
            hashes[file.name] = hash
        }
        val manifest = buildString { append(MANIFEST_HEADER).append('\n'); hashes.forEach { (name, hash) -> append(hash).append("  ").append(name).append('\n') } }
        FileOutputStream(File(folder, MANIFEST)).use { it.write(manifest.toByteArray()); it.fd.sync() }
        return Backup(folder, hashes)
    }

    /** Creates an empty folder for a new garden and makes it the garden in use. Returns the folder. */
    fun fresh(): File {
        val folder = unique(gardens)
        val temporary = File(root, "$POINTER.tmp")
        FileOutputStream(temporary).use { it.write("$HEADER\n${folder.name}\n".toByteArray()); it.fd.sync() }
        java.nio.file.Files.move(temporary.toPath(), pointer.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        check(current() == folder.canonicalFile) { "The new garden was not selected" }
        return folder.canonicalFile
    }

    private fun unique(parent: File): File {
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create ${parent.name}" }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(now()))
        for (n in 0 until 1000) {
            val folder = File(parent, if (n == 0) "g-$stamp" else "g-$stamp-$n")
            if (folder.mkdir()) return folder
        }
        error("Cannot create a new folder in ${parent.name}")
    }

    companion object {
        const val GARDENS = "gardens-v1"
        const val BACKUPS = "garden-backups-v1"
        const val POINTER = "active-garden-v1.txt"
        const val MANIFEST = "manifest-v1.txt"
        private const val HEADER = "active-garden-v1"
        private const val MANIFEST_HEADER = "garden-backup-v1"
        private val NAME = Regex("g-[0-9]{8}-[0-9]{6}(-[0-9]{1,3})?")
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
