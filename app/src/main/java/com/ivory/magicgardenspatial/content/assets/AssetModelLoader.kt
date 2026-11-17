package com.ivory.magicgardenspatial.content.assets

import android.content.Context
import android.util.Log
import com.ivory.magicgardenspatial.platform.StartupTrace
import com.ivory.magicgardenspatial.data.assets.AssetCache
import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Shared asset pipeline: APK stream -> verified private cache file -> official asynchronous SDK loader. */
internal class AssetModelLoader(context: Context) {
    private val application = context.applicationContext

    private suspend fun prepareFile(asset: SpatialAssetDefinition): File {
        val start=StartupTrace.now()
        StartupTrace.mark("ASSET_CACHE_BEGIN")
        val file = withContext(Dispatchers.IO) {
            AssetCache(File(application.cacheDir, "spatial-models")).prepare(asset) {
                application.assets.open(asset.assetPath)
            }
        }
        StartupTrace.mark("ASSET_CACHE_END","durationMs=${StartupTrace.now()-start}")
        return file
    }

    suspend fun load(asset: SpatialAssetDefinition): Entity {
        val file=prepareFile(asset)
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

    /** Import [asset] into the process template slot if absent. No Entity is admitted to any scene. */
    suspend fun prefetch(asset: SpatialAssetDefinition) { CoreModelTemplates.template(this,asset) }

    /** Overlapped prefetch: failures are logged only; the later instantiate() reports them via existing paths. */
    suspend fun prefetchQuietly(asset: SpatialAssetDefinition) {
        try { prefetch(asset) }
        catch(e: CancellationException) { throw e }
        catch(e: Exception) { Log.w(TAG,"MODEL_TEMPLATE_PREFETCH_FAILED asset=${asset.id}",e) }
    }

    /**
     * Core-plant path (Performance B1). Returns a fresh, unparented, independently owned copy of a
     * pristine per-process template made with the public recursive [Entity.clone]. The caller owns
     * and mutates the copy exactly like a fresh import; the template is never parented or changed.
     * An invalid copy falls back to the original fresh worker import.
     */
    suspend fun instantiate(asset: SpatialAssetDefinition): Entity {
        val template=CoreModelTemplates.template(this,asset)
        val owned=AtomicReference<Entity?>()
        val copy=try {
            withContext(Dispatchers.Main.immediate) {CoreModelTemplates.copy(asset,template)?.also(owned::set)}
        } catch(e: CancellationException) {
            // Same ownership rule as load(): a discarded completed copy is destroyed, never leaked.
            withContext(NonCancellable+Dispatchers.Main.immediate) { owned.getAndSet(null)?.destroy() }
            throw e
        }
        return copy ?: run {
            Log.w(TAG,"MODEL_TEMPLATE_FALLBACK asset=${asset.id}")
            withContext(Dispatchers.Main.immediate) {CoreModelTemplates.discard(asset,template)}
            load(asset)
        }
    }

    /** Template import: a completed native import is retained even if the requesting caller was cancelled. */
    internal suspend fun importTemplate(asset: SpatialAssetDefinition, keep:(Entity)->Unit) {
        val file=prepareFile(asset)
        val start=StartupTrace.now()
        StartupTrace.mark("TEMPLATE_IMPORT_BEGIN","asset=${asset.id}")
        withContext(Dispatchers.IO) {
            StartupTrace.mark("GLB_WORKER_BEGIN","asset=${asset.id} bytes=${file.length()} template=true")
            val workerStart=StartupTrace.now()
            keep(Entity.load(file))
            StartupTrace.mark("GLB_WORKER_END","asset=${asset.id} durationMs=${StartupTrace.now()-workerStart} template=true")
        }
        StartupTrace.mark("TEMPLATE_IMPORT_END","asset=${asset.id} durationMs=${StartupTrace.now()-start}")
    }

    companion object { internal const val TAG="MagicGardenStartup" }
}

/**
 * Process-lifetime pristine core-plant imports (To-Do Tree, Pomodoro, Magic Tree) and, since
 * Performance B2, the Ivy heart-leaf LOD imports, keyed by asset identity and verified hash.
 * Templates are never parented, enabled into a scene or mutated; only
 * independently owned clones reach Shared/Full scenes, where the existing lease/generation admission
 * guards still decide whether a copy is admitted or destroyed.
 */
internal object CoreModelTemplates {
    private class Slot {
        val mutex=Mutex()
        @Volatile var template:Entity?=null
        var models=-1
    }
    private val slots=ConcurrentHashMap<String,Slot>()
    private fun slot(asset:SpatialAssetDefinition)=slots.getOrPut(asset.id+"@"+asset.sha256) {Slot()}

    suspend fun template(loader:AssetModelLoader,asset:SpatialAssetDefinition):Entity {
        val slot=slot(asset)
        slot.template?.let {StartupTrace.mark("TEMPLATE_HIT","asset=${asset.id}");return it}
        val waitStart=StartupTrace.now()
        return slot.mutex.withLock {
            slot.template?.also {StartupTrace.mark("TEMPLATE_HIT","asset=${asset.id} waitedMs=${StartupTrace.now()-waitStart}")}
                ?: run {
                    loader.importTemplate(asset) {slot.template=it}
                    checkNotNull(slot.template)
                }
        }
    }

    /** Main thread. Returns null when the public clone is unusable (caller falls back to a fresh import). */
    fun copy(asset:SpatialAssetDefinition,template:Entity):Entity? {
        val slot=slot(asset)
        val start=StartupTrace.now()
        if(slot.models<0) slot.models=modelCount(template)
        val clone:Entity?=try {template.clone(Entity.CloneOptions(true,false))} catch(e:Exception) {
            Log.w(AssetModelLoader.TAG,"MODEL_TEMPLATE_CLONE_FAILED asset=${asset.id}",e);null
        }
        if(clone==null) return null
        val models=modelCount(clone)
        if(slot.models<=0 || models!=slot.models || clone.getParent()!=null) {
            Log.w(AssetModelLoader.TAG,"MODEL_TEMPLATE_CLONE_INVALID asset=${asset.id} models=$models expected=${slot.models}")
            clone.destroy();return null
        }
        StartupTrace.mark("TEMPLATE_CLONE","asset=${asset.id} models=$models durationMs=${StartupTrace.now()-start}")
        return clone
    }

    /** Main thread. Drops an unusable template so the next request imports again. */
    fun discard(asset:SpatialAssetDefinition,template:Entity) {
        val slot=slot(asset)
        if(slot.template===template) {slot.template=null;slot.models=-1;template.destroy()}
    }

    private var markerTemplate:Entity?=null
    private fun newGrabMarker():Entity = ModelEntity(MeshResource.createSphere(0.008f), UnlitMaterial.create().apply {
        setBaseColor(Color4(1f, 0.78f, 0.08f, 1f))
    })

    /**
     * Main thread. The unchanged 8 mm gold grab marker for To-Do/Pomodoro. Native mesh creation blocks
     * Main for about 1 s on the emulator, so one unparented template is created per process and each
     * plant receives an independent public clone (own material instance). Falls back to a fresh marker.
     */
    fun grabMarker():Entity {
        val start=StartupTrace.now()
        val template=markerTemplate ?: newGrabMarker().also {markerTemplate=it}
        val clone:Entity?=try {template.clone(Entity.CloneOptions(true,false))} catch(e:Exception) {
            Log.w(AssetModelLoader.TAG,"GRAB_MARKER_CLONE_FAILED",e);null
        }
        if(clone==null || clone.components[ModelComponent::class.java]==null) {
            clone?.destroy();markerTemplate=null;template.destroy()
            return newGrabMarker()
        }
        StartupTrace.mark("GRAB_MARKER_CLONE","durationMs=${StartupTrace.now()-start}")
        return clone
    }

    private fun modelCount(entity:Entity):Int =
        (if(entity.components[ModelComponent::class.java]!=null) 1 else 0)+entity.getChildren().sumOf(::modelCount)
}
