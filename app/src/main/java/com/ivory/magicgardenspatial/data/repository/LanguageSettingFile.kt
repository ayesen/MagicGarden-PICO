package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.text.AppLanguageChoice
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * v1.1 language choice (`app-language-v1.properties`), for the whole device, not per profile. A new, separate
 * file; no existing save changes. Same rules as the sound setting:
 *
 * - Missing file: Follow system. The file is first written when the choice is changed.
 * - Unreadable, unsupported or future file: Follow system for this run, and the file is **kept as it is**; a
 *   change then applies until the app closes and is not saved.
 * - Written atomically (temporary file, then move).
 */
class LanguageSettingFile(private val file: File) {
    sealed interface Loaded {
        val choice: AppLanguageChoice
        val writable: Boolean
        data class Saved(override val choice: AppLanguageChoice) : Loaded { override val writable get() = true }
        data object Missing : Loaded { override val choice = AppLanguageChoice.System; override val writable get() = true }
        data class Unreadable(val reason: String) : Loaded { override val choice = AppLanguageChoice.System; override val writable get() = false }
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
    @Synchronized fun save(choice: AppLanguageChoice): Boolean {
        if (writable ?: load().writable != true) return false
        return try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(choice), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: Exception) { false }
    }

    companion object {
        const val FILE = "app-language-v1.properties"
        private const val VERSION = "1"

        fun encode(choice: AppLanguageChoice): String = "version=$VERSION\nlanguage=${choice.id}\n"

        /** Strict: exactly the keys `version` (1) and `language` (system, en or zh). Throws otherwise. */
        fun decode(text: String): AppLanguageChoice {
            val lines = text.lines().filter { it.isNotEmpty() }
            val map = lines.associate { line ->
                val at = line.indexOf('=')
                require(at > 0) { "malformed line" }
                line.substring(0, at) to line.substring(at + 1)
            }
            require(map.size == lines.size && map.keys == setOf("version", "language")) { "unexpected keys" }
            require(map["version"] == VERSION) { "unsupported version" }
            return requireNotNull(AppLanguageChoice.of(map["language"])) { "language" }
        }
    }
}
