package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.domain.decor.WallAnchorRecord
import com.ivory.magicgardenspatial.domain.decor.WallAnchorStore
import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.ivy.IvyWallPose
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.world.WorldAnchor
import com.pico.spatial.sense.world.WorldTrackingManager
import com.pico.spatial.sense.world.WorldTrackingResult
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Instrumentation-facing evidence. */
internal object WallAnchorDiagnostics {
    val created = AtomicInteger()
    val createFailed = AtomicInteger()
    val stored = AtomicInteger()
    val applied = AtomicInteger()
    @Volatile var lastCreated: String? = null
}

/**
 * v1.1 wall items: a world anchor for each released item, so it stays on its wall when the Stage's own
 * coordinates differ in a later session (the same public anchor calls Ivy uses; nothing of Ivy is touched).
 * Full Space only. Only this profile's own anchor IDs are loaded; app-wide anchors are never listed or deleted.
 *
 * Everything here may fail without harm: an item without a resolved anchor hangs at its saved Stage pose.
 */
internal class WallDecorAnchors(private val scope: CoroutineScope, private val store: WallAnchorStore) {
    private val poses = mutableMapOf<String, IvyWallPose>()
    private val records = linkedMapOf<String, WallAnchorRecord>()
    private var cancel: (() -> Unit)? = null
    private var loadJob: Job? = null
    private var generation = 0
    /** Changes whenever an anchor pose or a record changes. */
    @Volatile var revision = 0L; private set

    fun start() {
        close(); val token = generation
        for (r in store.load()) records[r.decorId] = r
        runCatching {
            val sub = WorldTrackingManager.subscribeAnchorUpdate { update -> scope.launch {
                if (token != generation) return@launch
                val id = update.anchor.anchorUUID.toString()
                if (records.values.none { it.anchorId == id }) return@launch
                when (update.event) {
                    AnchorUpdate.Event.ADDED, AnchorUpdate.Event.UPDATED, AnchorUpdate.Event.LOADED -> accept(update.anchor)
                    else -> { poses.remove(id); revision++ }
                }
            } }
            cancel = sub::cancel
        }.onFailure { Log.w(TAG, "WALL_ANCHOR_SUBSCRIBE_UNAVAILABLE", it) }
        val ids = records.values.map { it.anchorId }.distinct()
        if (ids.isEmpty()) return
        loadJob = scope.launch {
            repeat(3) { attempt ->
                for (id in ids) {
                    if (token != generation) return@launch
                    if (id in poses) continue
                    try {
                        when (val result = withTimeout(5000) { WorldTrackingManager.loadAnchor(arrayOf(UUID.fromString(id))) }) {
                            is WorldTrackingResult.Success -> if (token == generation) result.data?.forEach(::accept)
                            is WorldTrackingResult.Error -> Log.w(TAG, "WALL_ANCHOR_LOAD_UNRESOLVED id=$id attempt=$attempt code=${result.errorCode}")
                        }
                    } catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e }
                    catch (e: Exception) { Log.w(TAG, "WALL_ANCHOR_LOAD_UNRESOLVED id=$id attempt=$attempt", e) }
                }
                if (ids.all { it in poses }) return@launch
                if (attempt < 2) delay(1000L * (attempt + 1))
            }
        }
    }

    private fun accept(a: WorldAnchor) {
        val id = a.anchorUUID.toString()
        val p = a.transform.position; val q = a.transform.rotation.toQuat()
        if (listOf(p.x, p.y, p.z, q.x, q.y, q.z, q.w).all { it.isFinite() } && abs(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w - 1f) < 0.001f) {
            val pose = IvyWallPose(SurfacePoint(p.x, p.y, p.z), PotRotation(q.x, q.y, q.z, q.w))
            if (poses[id] != pose) { poses[id] = pose; revision++ }
        } else { poses.remove(id); revision++ }
    }

    /**
     * Where the item [decorId] hangs according to its anchor, in Stage metres: null without a record or while
     * its anchor is not resolved. Always upright: only the turn about the vertical axis is taken from the anchor.
     */
    fun pose(decorId: String): PotTransform? {
        val record = records[decorId] ?: return null
        val anchor = poses[record.anchorId] ?: return null
        val at = anchor.toStage(SurfacePoint(record.position.x, record.position.y, record.position.z))
        val front = anchor.directionToStage(rotate(record.rotation, SurfacePoint(0f, 0f, 1f)))
        val level = SurfacePoint(front.x, 0f, front.z)
        if (!at.finite() || !level.finite() || level.length() < 0.2f) return null
        return PotTransform(PotVector(at.x, at.y, at.z), WallMount.rotation(level * (1f / level.length())))
    }

    /** An anchor at the released pose. The reference is stored in its own file; a failure leaves the Stage pose in charge. */
    suspend fun attach(decorId: String, transform: PotTransform): Boolean {
        val token = generation
        val p = transform.position
        val anchor = try {
            when (val result = withTimeout(5000) { WorldTrackingManager.createAnchor(Vector3(p.x, p.y, p.z), EulerAngles(0f, 0f, 0f), "MagicGardenWall-$decorId") }) {
                is WorldTrackingResult.Success -> result.data
                is WorldTrackingResult.Error -> { Log.w(TAG, "WALL_ANCHOR_CREATE_UNRESOLVED id=$decorId code=${result.errorCode} ${result.errorMessage}"); null }
            }
        } catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e; null }
        catch (e: Exception) { Log.w(TAG, "WALL_ANCHOR_CREATE_UNRESOLVED id=$decorId", e); null }
        if (anchor == null || token != generation) { WallAnchorDiagnostics.createFailed.incrementAndGet(); return false }
        val id = anchor.anchorUUID.toString()
        accept(anchor)
        val pose = poses[id] ?: run { WallAnchorDiagnostics.createFailed.incrementAndGet(); return false }
        // The item's pose in the anchor's own frame.
        val local = pose.toLocal(SurfacePoint(p.x, p.y, p.z))
        val inverse = pose.rotation.copy(x = -pose.rotation.x, y = -pose.rotation.y, z = -pose.rotation.z)
        val record = WallAnchorRecord(decorId, id, PotVector(local.x, local.y, local.z), multiply(inverse, transform.rotation))
        records[decorId] = record; revision++
        WallAnchorDiagnostics.created.incrementAndGet(); WallAnchorDiagnostics.lastCreated = decorId
        val saved = runCatching { store.put(record) }.getOrDefault(false)
        if (saved) WallAnchorDiagnostics.stored.incrementAndGet()
        Log.i(TAG, "WALL_ANCHOR_CREATED decor=$decorId anchor=$id stored=$saved")
        return true
    }

    /** The item was taken back: its reference is forgotten. The system anchor itself is left alone. */
    fun forget(decorId: String) {
        if (records.remove(decorId) != null) revision++
        runCatching { store.remove(decorId) }
    }

    fun close() {
        generation++; revision++
        loadJob?.cancel(); loadJob = null
        runCatching { cancel?.invoke() }.onFailure { Log.w(TAG, "WALL_ANCHOR_UNSUBSCRIBE_FAILED", it) }
        cancel = null; poses.clear(); records.clear()
    }

    private fun rotate(q: PotRotation, v: SurfacePoint): SurfacePoint {
        val u = SurfacePoint(q.x, q.y, q.z)
        return v + u.cross(v) * (2f * q.w) + u.cross(u.cross(v)) * 2f
    }
    private fun multiply(a: PotRotation, b: PotRotation) = PotRotation(
        a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
        a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x,
        a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w,
        a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z)

    private companion object { const val TAG = "MagicGardenDecor" }
}
