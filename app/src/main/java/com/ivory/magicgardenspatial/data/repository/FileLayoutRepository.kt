package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.FlowerpotData
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Called on an IO worker; fsync then atomic rename preserves the previous complete save. */
class FileLayoutRepository(private val file: File, private val codec: LayoutCodec = LayoutCodec()) : LayoutRepository {
    @Synchronized override fun load(): List<FlowerpotData>? {
        if (!file.exists()) return null
        require(file.length() <= 256_000L) { "Layout is too large" }
        return codec.decode(file.readText(Charsets.UTF_8))
    }

    @Synchronized override fun save(pots: List<FlowerpotData>) {
        val bytes = codec.encode(pots).toByteArray(Charsets.UTF_8)
        file.parentFile?.let { require(it.isDirectory || it.mkdirs()) { "Cannot create layout directory" } }
        val temporary = File(file.parentFile, "${file.name}.tmp")
        try {
            FileOutputStream(temporary).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }
}
