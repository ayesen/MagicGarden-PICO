package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.PanelKey
import com.ivory.magicgardenspatial.domain.model.PanelOffset
import com.ivory.magicgardenspatial.domain.model.PanelOffsets
import com.ivory.magicgardenspatial.domain.model.PanelSpace
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * v1.1 plant panel positions (`panel-offsets-v1.properties`): where the player dragged each plant panel,
 * relative to its plant, per space, for the whole device (like the menu position). A new, separate file; no
 * existing save changes. It holds no plant pose and no progress.
 *
 * - Missing file or missing entry: the default place.
 * - Unreadable, unsupported or future file: defaults for this run, and the file is **kept as it is**; drags
 *   then apply until the app closes and are not saved.
 * - Written atomically (temporary file, then move).
 */
class PanelOffsetsFile(private val file: File) {
    sealed interface Loaded {
        val offsets: PanelOffsets
        val writable: Boolean
        data class Saved(override val offsets: PanelOffsets) : Loaded { override val writable get() = true }
        data object Missing : Loaded { override val offsets = PanelOffsets(); override val writable get() = true }
        data class Unreadable(val reason: String) : Loaded { override val offsets = PanelOffsets(); override val writable get() = false }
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
    @Synchronized fun save(offsets: PanelOffsets): Boolean {
        if (writable ?: load().writable != true) return false
        return try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(offsets), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            true
        } catch (e: Exception) { false }
    }

    companion object {
        const val FILE = "panel-offsets-v1.properties"
        private const val VERSION = "1"
        private val MM = Math.round(PanelOffset.LIMIT * 1000)

        /** Whole millimetres, fixed order, zero offsets left out. */
        fun encode(offsets: PanelOffsets): String = buildString {
            append("version=$VERSION\n")
            for (space in PanelSpace.entries) for (key in PanelKey.entries) {
                val o = PanelOffset.limited(offsets[space, key])
                if (!o.zero) append("${space.key}.${key.key}=${Math.round(o.x * 1000)},${Math.round(o.y * 1000)},${Math.round(o.z * 1000)}\n")
            }
        }

        /** Strict: version 1, only known panels, three whole millimetre values inside the drag range. Throws otherwise. */
        fun decode(text: String): PanelOffsets {
            val lines = text.lines().filter { it.isNotEmpty() }
            val map = lines.associate { line ->
                val at = line.indexOf('=')
                require(at > 0) { "malformed line" }
                line.substring(0, at) to line.substring(at + 1)
            }
            require(map.size == lines.size) { "duplicate keys" }
            require(map["version"] == VERSION) { "unsupported version" }
            var result = PanelOffsets()
            for ((name, value) in map - "version") {
                val space = PanelSpace.entries.singleOrNull { name.startsWith(it.key + ".") } ?: throw IllegalArgumentException("unexpected key")
                val key = PanelKey.entries.singleOrNull { name == space.key + "." + it.key } ?: throw IllegalArgumentException("unexpected key")
                val parts = value.split(',')
                require(parts.size == 3) { "offset" }
                val mm = parts.map { it.toInt() }
                require(mm.all { it in -MM..MM }) { "offset range" }
                result = result.with(space, key, PanelOffset(mm[0] / 1000f, mm[1] / 1000f, mm[2] / 1000f))
            }
            return result
        }
    }
}
