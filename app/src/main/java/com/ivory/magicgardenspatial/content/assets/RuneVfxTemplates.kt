package com.ivory.magicgardenspatial.content.assets

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.platform.StartupTrace
import com.ivory.magicgardenspatial.ui.magictree.RuneSparkTexture
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureMipmapMode
import com.pico.spatial.core.ecs.resource.TextureResource
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Process-level rune VFX textures (proposal §5.3). The ring, spark and halo textures are `toGlobal()`
 * resources owned only by this object: they are never parented or mutated, each acquiring rig holds
 * one reference, and the last release closes them explicitly. Per-tree materials/meshes are separate.
 */
internal object RuneVfxTemplates {
    const val RING_ASSET = "textures/magictree/MagicTree_RuneRing_bw.runtime.1024.png"
    const val RING_SHA256 = "8caab00a7f9662f8fd24693baa4a63a1a1d53c5fb5d6a89236298f61196122c1"
    const val RING_BYTES = 863_112L
    /** Phase D soft halo (glow (c)), derived from the bw texture; RGB white, alpha = intensity. */
    const val HALO_ASSET = "textures/magictree/MagicTree_RuneRing_halo.runtime.512.png"
    const val HALO_SHA256 = "329fd73dc45716b2f09aa2fa0452a0167639c3669bef6685af24a86e7e60b981"
    const val HALO_BYTES = 73_012L
    private const val TAG = "MagicGardenRuneVfx"

    class Textures internal constructor(val ring: TextureResource, val spark: TextureResource, val halo: TextureResource) {
        /** Kotlin-side validity: only [RuneVfxTemplates] closes these resources. */
        @Volatile var closed = false; internal set
    }

    private val loadLock = Mutex()
    private var current: Textures? = null
    private var refs = 0
    /** Diagnostics for native tests. */
    @Volatile var loads = 0; private set
    @Volatile var closes = 0; private set
    val references get() = synchronized(this) { refs }

    /** Loads (IO worker) at most once per live reference set; call from Main. */
    suspend fun acquire(context: Context): Textures {
        synchronized(this) { current?.let { refs++; return it } }
        return loadLock.withLock {
            synchronized(this) { current?.let { refs++; return@withLock it } }
            val started = SystemClock.elapsedRealtime()
            // Native decode cannot be interrupted; NonCancellable guarantees the result is either
            // published or closed below, never dropped by a cancelled withContext.
            val loaded = withContext(Dispatchers.IO + NonCancellable) {
                val app = context.applicationContext
                fun load(asset: String, sha: String, bytes: Long, label: String) =
                    TextureResource.load(prepare(app, asset, sha, bytes, label).absolutePath, LoadType.FROM_STORAGE, TextureCreateOption().apply {
                        name = label; colorSpace = TextureColorSpace.SRGB
                        textureEncoding = TextureEncoding.SRGB; mipmapMode = TextureMipmapMode.GENERATE_ALL
                    })
                val ring = load(RING_ASSET, RING_SHA256, RING_BYTES, "MagicTree_RuneRing_bw")
                val spark = try {
                    val bmp = Bitmap.createBitmap(RuneSparkTexture.pixels(), RuneSparkTexture.SIZE, RuneSparkTexture.SIZE, Bitmap.Config.ARGB_8888)
                    try { TextureResource.create(bmp) } finally { bmp.recycle() }
                } catch (e: Throwable) { ring.close(); throw e }
                val halo = try { load(HALO_ASSET, HALO_SHA256, HALO_BYTES, "MagicTree_RuneRing_halo") }
                    catch (e: Throwable) { ring.close(); spark.close(); throw e }
                Textures(ring, spark, halo)
            }
            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                loaded.ring.toGlobal(); loaded.spark.toGlobal(); loaded.halo.toGlobal()
            } catch (e: Throwable) {
                withContext(NonCancellable) { loaded.ring.close(); loaded.spark.close(); loaded.halo.close() }
                throw e
            }
            synchronized(this) { current = loaded; refs = 1; loads++ }
            StartupTrace.mark("RUNE_VFX_TEXTURE_READY", "durationMs=${SystemClock.elapsedRealtime() - started} loads=$loads")
            loaded
        }
    }

    /** Main thread. The last reference closes both global textures explicitly. */
    fun release(textures: Textures) {
        val close = synchronized(this) {
            if (current !== textures || refs <= 0) { Log.w(TAG, "RUNE_VFX_TEMPLATE_RELEASE_STALE refs=$refs"); return }
            refs--
            if (refs == 0) { current = null; true } else false
        }
        if (close) {
            textures.closed = true
            try { textures.ring.close() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TEMPLATE_CLOSE_FAILED ring", e) }
            try { textures.spark.close() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TEMPLATE_CLOSE_FAILED spark", e) }
            try { textures.halo.close() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TEMPLATE_CLOSE_FAILED halo", e) }
            closes++
            Log.i(TAG, "RUNE_VFX_TEMPLATES_CLOSED closes=$closes")
        }
    }

    /** Extracts a packaged PNG to a fingerprinted cache file, verifying size and SHA-256. */
    private fun prepare(context: Context, asset: String, sha: String, bytes: Long, label: String): File {
        val directory = File(context.cacheDir, "spatial-textures")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Cannot create texture cache" }
        val target = File(directory, "$label-${sha.take(12)}.png")
        fun matches(f: File) = f.isFile && f.length() == bytes && digest(f) == sha
        if (matches(target)) return target
        val temporary = File(directory, "${target.name}.${android.os.Process.myPid()}.tmp")
        try {
            context.assets.open(asset).use { input -> FileOutputStream(temporary).use { input.copyTo(it); it.fd.sync() } }
            require(matches(temporary)) { "Packaged rune texture fingerprint mismatch" }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } catch (e: CancellationException) { throw e } finally { temporary.delete() }
    }

    private fun digest(file: File): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
        }
        return hash.digest().joinToString("") { "%02x".format(it) }
    }
}
