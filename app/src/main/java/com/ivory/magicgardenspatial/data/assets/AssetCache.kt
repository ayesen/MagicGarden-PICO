package com.ivory.magicgardenspatial.data.assets

import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Extracts compressed or uncompressed APK assets to a fingerprinted file for the SDK File loader. */
class AssetCache(private val directory: File) {
    @Synchronized fun prepare(asset: SpatialAssetDefinition, open: () -> InputStream): File {
        require(asset.id.matches(Regex("[a-z0-9_]+")))
        require(asset.sha256.matches(Regex("[a-f0-9]{64}")))
        check(directory.isDirectory || directory.mkdirs()) { "Cannot create model cache" }
        val target = File(directory, "${asset.id}-${asset.sha256.take(12)}.glb")
        fun matches(file: File) = file.isFile && file.length() == asset.byteSize && digest(file) == asset.sha256
        if (matches(target)) return target
        val temporary = File(directory, "${target.name}.tmp")
        try {
            open().use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output); output.fd.sync()
                }
            }
            require(matches(temporary)) { "Packaged model fingerprint mismatch: ${asset.id}" }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally { temporary.delete() }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
