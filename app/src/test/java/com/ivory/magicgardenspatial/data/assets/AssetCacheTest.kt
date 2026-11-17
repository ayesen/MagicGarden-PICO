package com.ivory.magicgardenspatial.data.assets

import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

class AssetCacheTest {
    private val bytes = "glTF-test-fixture".toByteArray()
    private fun asset() = SpatialAssetDefinition("test_model", "model.glb",
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }, bytes.size.toLong(),1f,0.28f)
    @Test fun verifiedCacheIsReusedWithoutReadingSourceAgain() {
        val dir=Files.createTempDirectory("asset-cache-test").toFile()
        try {
            val cache=AssetCache(dir); val first=cache.prepare(asset()) { bytes.inputStream() }
            val second=cache.prepare(asset()) { error("Should reuse verified file") }
            assertEquals(first,second); assertArrayEquals(bytes,second.readBytes())
        } finally { dir.deleteRecursively() }
    }
    @Test fun corruptCachedCopyIsRecoveredFromPackagedBytes() {
        val dir=Files.createTempDirectory("asset-cache-test").toFile()
        try {
            val cache=AssetCache(dir); val file=cache.prepare(asset()) { bytes.inputStream() }
            file.writeText("corrupted")
            assertArrayEquals(bytes,cache.prepare(asset()) { bytes.inputStream() }.readBytes())
        } finally { dir.deleteRecursively() }
    }
    @Test fun mismatchedPackagedBytesNeverBecomeAcceptedCache() {
        val dir=Files.createTempDirectory("asset-cache-test").toFile()
        try {
            assertTrue(runCatching { AssetCache(dir).prepare(asset()) { "wrong bytes".byteInputStream() } }.isFailure)
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
    @Test fun assetIdCannotEscapeCacheDirectory() {
        val dir=Files.createTempDirectory("asset-cache-test").toFile()
        try {
            assertTrue(runCatching { AssetCache(dir).prepare(asset().copy(id="../escape")) { bytes.inputStream() } }.isFailure)
        } finally { dir.deleteRecursively() }
    }
    @Test fun anotherCreatorWinningDirectoryRaceStillAllowsVerifiedPreparation() {
        val root=Files.createTempDirectory("asset-cache-create-race").toFile()
        val dir=object:java.io.File(root,"models") {
            override fun mkdirs():Boolean {
                assertTrue(java.io.File(absolutePath).mkdirs()) // Another worker wins after isDirectory.
                return false
            }
        }
        try {
            val file=AssetCache(dir).prepare(asset()) {bytes.inputStream()}
            assertArrayEquals(bytes,file.readBytes())
            assertTrue(java.io.File(dir.absolutePath).isDirectory)
        } finally {root.deleteRecursively()}
    }
}
