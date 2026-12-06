package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.audio.AudioSettings
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * v1.1 player sound setting (`audio-settings-v1.properties`): sound on/off, volume and music on/off, for the whole device
 * (not per profile). A new, separate file; no existing save changes.
 *
 * - Missing file: defaults (sound on). The file is first written when the setting is changed.
 * - Unreadable, unsupported or future file: defaults for this run, and the file is **kept as it is**; changes
 *   then apply until the app closes and are not saved.
 * - Written atomically (temporary file, then move).
 */
class AudioSettingsFile(private val file: File) {
    sealed interface Loaded {
        val settings: AudioSettings
        /** False when an existing file could not be understood: it is preserved and never overwritten. */
        val writable: Boolean
        data class Saved(override val settings: AudioSettings) : Loaded { override val writable get() = true }
        data object Missing : Loaded { override val settings = AudioSettings(); override val writable get() = true }
        data class Unreadable(val reason: String) : Loaded { override val settings = AudioSettings(); override val writable get() = false }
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
    @Synchronized fun save(settings: AudioSettings): Boolean {
        if (writable ?: load().writable != true) return false
        return try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(settings), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: Exception) { false }
    }

    companion object {
        const val FILE = "audio-settings-v1.properties"
        private const val VERSION = "1"

        fun encode(settings: AudioSettings): String =
            "version=$VERSION\nmuted=${settings.muted}\nvolume=${Math.round(settings.volume * 100)}\nmusic=${settings.music}\n"

        /**
         * Strict: only known keys, version 1, volume a whole percentage 0..100. `music` may be absent (a file
         * written before the Music setting existed): music is then on. Throws otherwise.
         */
        fun decode(text: String): AudioSettings {
            val lines = text.lines().filter { it.isNotEmpty() }
            val map = lines.associate { line ->
                val at = line.indexOf('=')
                require(at > 0) { "malformed line" }
                line.substring(0, at) to line.substring(at + 1)
            }
            require(map.size == lines.size && (map.keys - "music") == setOf("version", "muted", "volume")) { "unexpected keys" }
            require(map["version"] == VERSION) { "unsupported version" }
            val muted = when (map["muted"]) { "true" -> true; "false" -> false; else -> throw IllegalArgumentException("muted") }
            val percent = map.getValue("volume").toInt()
            require(percent in 0..100) { "volume" }
            val music = when (map["music"]) { null, "true" -> true; "false" -> false; else -> throw IllegalArgumentException("music") }
            return AudioSettings(muted, percent / 100f, music)
        }
    }
}
