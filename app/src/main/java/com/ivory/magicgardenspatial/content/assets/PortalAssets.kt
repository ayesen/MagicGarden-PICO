package com.ivory.magicgardenspatial.content.assets

import android.content.Context
import android.util.Log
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * v1.1 portal textures (drawn by `Tools/Assets/make_portal_textures.py`, no outside artwork). Each packaged PNG is
 * copied to a fingerprinted cache file, verified by size and SHA-256, and decoded on an IO worker with mipmaps.
 *
 * Process-level `toGlobal()` textures owned only by this object (the rune textures' rule, see [RuneVfxTemplates]):
 * the Workspace host and each garden scene hold one reference; the last release closes them explicitly. No entity
 * owns them, so destroying a portal never closes them. Each portal quad has its own mesh and material.
 */
internal object PortalAssets {
    private class Source(val asset: String, val sha: String, val bytes: Long, val label: String)
    private val SWIRL = Source("textures/portal/PortalSwirl.512.png", "5b20ca3561973b3d09aa2cada00444ceaa21d293148941238cb7a0c92c06a23f", 119_869L, "GardenPortalSwirl")
    private val RIM = Source("textures/portal/PortalRim.512.png", "05f7c4ff8b8039c1205ec3251b9ae29272bdce617bcafc3ec332a56c218acf1c", 68_943L, "GardenPortalRim")
    private val SPARK = Source("textures/portal/PortalSpark.128.png", "a6af6735e68221b06959ec2f3a89282b93e953edcbaf259e87f643777fad9b94", 4_641L, "GardenPortalSpark")
    private val FLASH = Source("textures/portal/PortalFlash.256.png", "27a975b0f69af63003586784e81339cbe749dc87008782a0ca06b8fd95132f60", 18_681L, "GardenPortalFlash")
    private const val TAG = "MagicGardenPortal"

    class Textures internal constructor(val swirl: TextureResource, val rim: TextureResource, val spark: TextureResource, val flash: TextureResource) {
        /** Kotlin-side validity: only [PortalAssets] closes the textures. */
        @Volatile var closed = false; internal set
        internal val all get() = listOf(swirl, rim, spark, flash)
    }

    private val loadLock = Mutex()
    private var current: Textures? = null
    private var refs = 0
    /** Diagnostics for native tests. */
    @Volatile var loads = 0; private set
    @Volatile var closes = 0; private set
    val references get() = synchronized(this) { refs }

    /** Call from Main. The native decode cannot be interrupted: its result is published or closed, never dropped. */
    suspend fun acquire(context: Context): Textures {
        synchronized(this) { current?.let { refs++; return it } }
        return loadLock.withLock {
            synchronized(this) { current?.let { refs++; return@withLock it } }
            val loaded = withContext(Dispatchers.IO + NonCancellable) {
                val app = context.applicationContext
                val made = mutableListOf<TextureResource>()
                try {
                    for (source in listOf(SWIRL, RIM, SPARK, FLASH)) made += TextureResource.load(prepare(app, source).absolutePath, LoadType.FROM_STORAGE,
                        TextureCreateOption().apply {
                            name = source.label; colorSpace = TextureColorSpace.SRGB
                            textureEncoding = TextureEncoding.SRGB; mipmapMode = TextureMipmapMode.GENERATE_ALL
                        })
                    Textures(made[0], made[1], made[2], made[3])
                } catch (e: Throwable) { made.forEach { runCatching { it.close() } }; throw e }
            }
            try { currentCoroutineContext().ensureActive(); loaded.all.forEach { it.toGlobal() } }
            catch (e: Throwable) { withContext(NonCancellable) { loaded.all.forEach { runCatching { it.close() } } }; throw e }
            loaded.also { synchronized(this) { current = it; refs = 1; loads++ }; Log.i(TAG, "PORTAL_TEXTURES_READY loads=$loads") }
        }
    }

    /** Main thread, after every material that used the textures is gone. The last reference closes them. */
    fun release(textures: Textures) {
        val close = synchronized(this) {
            if (current !== textures || refs <= 0) { Log.w(TAG, "PORTAL_TEXTURES_RELEASE_STALE refs=$refs"); return }
            refs--
            if (refs == 0) { current = null; true } else false
        }
        if (close) {
            textures.closed = true
            textures.all.forEach { try { it.close() } catch (e: Exception) { Log.w(TAG, "PORTAL_TEXTURE_CLOSE_FAILED", e) } }
            closes++
            Log.i(TAG, "PORTAL_TEXTURES_CLOSED closes=$closes")
        }
    }

    private fun prepare(context: Context, source: Source): File {
        val directory = File(context.cacheDir, "spatial-textures")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Cannot create texture cache" }
        val target = File(directory, "${source.label}-${source.sha.take(12)}.png")
        fun matches(f: File) = f.isFile && f.length() == source.bytes && digest(f) == source.sha
        if (matches(target)) return target
        val temporary = File(directory, "${target.name}.${android.os.Process.myPid()}.tmp")
        try {
            context.assets.open(source.asset).use { input -> FileOutputStream(temporary).use { input.copyTo(it); it.fd.sync() } }
            require(matches(temporary)) { "Packaged portal texture fingerprint mismatch: ${source.asset}" }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally { temporary.delete() }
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
