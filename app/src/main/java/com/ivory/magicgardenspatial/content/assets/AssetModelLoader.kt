package com.ivory.magicgardenspatial.content.assets

import android.content.Context
import com.ivory.magicgardenspatial.platform.StartupTrace
import com.ivory.magicgardenspatial.data.assets.AssetCache
import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import com.pico.spatial.core.ecs.Entity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Shared asset pipeline: APK stream -> verified private cache file -> official asynchronous SDK loader. */
internal class AssetModelLoader(context: Context) {
    private val application = context.applicationContext
    suspend fun load(asset: SpatialAssetDefinition): Entity {
        val start=StartupTrace.now()
        StartupTrace.mark("ASSET_CACHE_BEGIN")
        val file = withContext(Dispatchers.IO) {
            AssetCache(File(application.cacheDir, "spatial-models")).prepare(asset) {
                application.assets.open(asset.assetPath)
            }
        }
        StartupTrace.mark("ASSET_CACHE_END","durationMs=${StartupTrace.now()-start}")
        // Official synchronous worker-loading path: parsing never holds the UI coroutine's dispatcher.
        val nativeStart=StartupTrace.now()
        StartupTrace.mark("GLB_LOAD_BEGIN")
        val owned=AtomicReference<Entity?>()
        try {
            val entity=withContext(Dispatchers.IO) {
                StartupTrace.mark("GLB_WORKER_BEGIN","asset=${asset.id} bytes=${file.length()}")
                val workerStart=StartupTrace.now()
                Entity.load(file).also {
                    owned.set(it)
                    StartupTrace.mark("GLB_WORKER_END","asset=${asset.id} durationMs=${StartupTrace.now()-workerStart}")
                }
            }
            StartupTrace.mark("GLB_LOAD_END","mode=worker durationMs=${StartupTrace.now()-nativeStart}")
            return entity
        } catch(e: CancellationException) {
            // withContext may discard a completed result when its caller is cancelled.
            withContext(NonCancellable+Dispatchers.Main.immediate) { owned.getAndSet(null)?.destroy() }
            throw e
        }
    }
}
