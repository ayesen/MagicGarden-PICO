package com.ivory.magicgardenspatial.data.repository

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * v1.1 "Room meadow" setting (`room-meadow-v1.properties`): whether the Magic Meadow round the Magic Tree is shown
 * in the ROOM garden (it can cover much of a real floor). For the whole device, not per profile. A new, separate
 * file; no existing save changes. Same rules as the language setting:
 *
 * - Missing file: On. The file is first written when the setting is changed.
 * - Unreadable, unsupported or future file: On for this run, and the file is **kept as it is**; a change then
 *   applies until the app closes and is not saved.
 * - Written atomically (temporary file, then move).
 *
 * Display only: the meadow's growth (reward stages) is not stored here and is not affected.
 */
class RoomMeadowSettingFile(private val file: File) {
    sealed interface Loaded {
        val on: Boolean
        val writable: Boolean
        data class Saved(override val on: Boolean) : Loaded { override val writable get() = true }
        data object Missing : Loaded { override val on = true; override val writable get() = true }
        data class Unreadable(val reason: String) : Loaded { override val on = true; override val writable get() = false }
    }

    private var writable: Boolean? = null

    @Synchronized fun load(): Loaded {
        val result = try {
            if (!file.exists()) Loaded.Missing else Loaded.Saved(decode(file.readText(Charsets.UTF_8)))
        } catch (e: Exception) { Loaded.Unreadable(e.message ?: e.javaClass.simpleName) }
        writable = result.writable
        return result
    }

    /** @return false when nothing was written: the existing file is unreadable, or the write failed. */
    @Synchronized fun save(on: Boolean): Boolean {
        if (writable ?: load().writable != true) return false
        return try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(on), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: Exception) { false }
    }

    companion object {
        const val FILE = "room-meadow-v1.properties"
        private const val VERSION = "1"

        fun encode(on: Boolean): String = "version=$VERSION\nmeadow=${if (on) "on" else "off"}\n"

        /** Strict: exactly the keys `version` (1) and `meadow` (on or off). Throws otherwise. */
        fun decode(text: String): Boolean {
            val lines = text.lines().filter { it.isNotEmpty() }
            val map = lines.associate { line ->
                val at = line.indexOf('=')
                require(at > 0) { "malformed line" }
                line.substring(0, at) to line.substring(at + 1)
            }
            require(map.size == lines.size && map.keys == setOf("version", "meadow")) { "unexpected keys" }
            require(map["version"] == VERSION) { "unsupported version" }
            return when (map["meadow"]) { "on" -> true; "off" -> false; else -> throw IllegalArgumentException("meadow") }
        }
    }
}
