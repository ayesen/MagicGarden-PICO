package com.ivory.magicgardenspatial.content.roomgarden

import android.content.Context
import android.util.Log
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * v1.1 Immersive Garden: the sky pictures, decoded once in the background as soon as the app's first window is
 * up, made process-level (`toGlobal()`) and kept for the life of the process, so entering the Immersive Garden shows the painted sky at once
 * instead of the flat colour for seconds. Nothing here touches a save file.
 *
 * The sharp sky (Tools/Immersive/make_sky_band.py) is three pictures: the soft base for the whole sphere and
 * the two halves of the horizon band. All three must load; otherwise the old one-picture sky is used, then the
 * gradient, then (null) the flat colour.
 */
internal object ImmersiveSky {
    private const val TAG = "MagicGardenImmersive"
    const val BASE_ASSET = "textures/immersive/sky_base.jpg"
    const val BAND_FRONT_ASSET = "textures/immersive/sky_band_front.jpg"
    const val BAND_BACK_ASSET = "textures/immersive/sky_band_back.jpg"

    /** [name]: "band" (base + two band halves), "panorama" or "gradient" (one picture, no band). */
    class Pictures(val name: String, val base: TextureResource, val front: TextureResource?, val back: TextureResource?)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Deferred<Pictures?>? = null
    /** Diagnostics: how long the one decode took, and how many times it ran in this process. */
    @Volatile var loadMs = -1L
    @Volatile var loads = 0
    @Volatile var ready = false

    /** The soft base panorama when the decode has finished with one; null before that. Never waits. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Synchronized fun readyBase(): TextureResource? = job?.takeIf { ready && it.isCompleted }?.let { runCatching { it.getCompleted() }.getOrNull() }?.base

    /** Starts the decode if it has not started. Safe to call again. */
    @Synchronized fun preload(context: Context): Deferred<Pictures?> {
        job?.let { return it }
        val app = context.applicationContext
        return scope.async {
            val begin = android.os.SystemClock.uptimeMillis()
            val made = load(app)
            loadMs = android.os.SystemClock.uptimeMillis() - begin; loads++; ready = true
            Log.i(TAG, "IMMERSIVE_SKY_PRELOAD sky=${made?.name ?: "none"} loadMs=$loadMs")
            made
        }.also { job = it }
    }

    private fun load(context: Context): Pictures? {
        fun texture(asset: String) = TextureResource.load(cached(context, asset).absolutePath, LoadType.FROM_STORAGE, TextureCreateOption().apply {
            name = "ImmersiveGardenSky"; colorSpace = TextureColorSpace.SRGB; textureEncoding = TextureEncoding.SRGB
        }).also {
            // Process-level, like the meadow and portal textures: not tied to the garden that shows it first (a
            // garden's teardown would otherwise close it, and the next garden would have no sky).
            try { it.toGlobal() } catch (e: Throwable) { runCatching { it.close() }; throw e }
        }
        val opened = ArrayList<TextureResource>()
        try {
            val base = texture(BASE_ASSET).also(opened::add); val front = texture(BAND_FRONT_ASSET).also(opened::add); val back = texture(BAND_BACK_ASSET).also(opened::add)
            return Pictures("band", base, front, back)
        } catch (e: Exception) {
            Log.w(TAG, "IMMERSIVE_SKY_TEXTURE_FAILED asset=band", e)
            opened.forEach { runCatching { it.close() } }
        }
        for ((asset, name) in listOf(ImmersiveGardenTuning.SKY_ASSET to "panorama", ImmersiveGardenTuning.SKY_GRADIENT_ASSET to "gradient")) {
            try { return Pictures(name, texture(asset), null, null) }
            catch (e: Exception) { Log.w(TAG, "IMMERSIVE_SKY_TEXTURE_FAILED asset=$asset", e) }
        }
        return null
    }

    /** The packaged picture as a file (the texture loader reads files): written whole, then moved into place. */
    fun cached(context: Context, asset: String): File {
        val directory = File(context.cacheDir, "spatial-textures")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Cannot create texture cache" }
        val target = File(directory, "immersive-" + asset.substringAfterLast('/'))
        val temporary = File(directory, "${target.name}.${android.os.Process.myPid()}.${Thread.currentThread().id}.tmp")
        try {
            context.assets.open(asset).use { input -> FileOutputStream(temporary).use { input.copyTo(it); it.fd.sync() } }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally { temporary.delete() }
    }
}
