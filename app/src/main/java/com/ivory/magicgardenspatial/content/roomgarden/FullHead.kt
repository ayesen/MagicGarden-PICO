package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PanelFacing
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider

/**
 * v1.1 panel facing: the newest head position while the garden is shown (HMD tracking exists only in Full
 * Space). Read-only and display-only: panels use it to turn toward the player when they open or are moved.
 * Nothing follows the head on its own.
 */
internal object FullHead {
    private var hmd: HMDTrackingProvider? = null
    private var listener: DataProvider.DataListener<HMDTrackingData>? = null
    /** Newest head position in world space; null before the first sample or when tracking is unavailable. */
    @Volatile var world: Vector3? = null; private set
    /** Round 7: the newest looking direction in world space; null before the first sample. */
    @Volatile var forward: Vector3? = null; private set
    /** Tests only (the emulator's head does not move): the head and the looking direction in world space. */
    @Volatile internal var testView: Pair<Vector3, Vector3>? = null

    /**
     * Round 7: the head and the looking direction in the coordinates of [frame]; null without a sample. Main thread.
     */
    fun viewIn(frame: Entity?): Pair<PotVector, PotVector>? {
        val test = testView
        val at = test?.first ?: world ?: return null
        val ahead = test?.second ?: forward ?: return null
        val owner = frame ?: return null
        return try {
            val h = owner.convertPositionFrom(at, null); val t = owner.convertPositionFrom(Vector3(at.x + ahead.x, at.y + ahead.y, at.z + ahead.z), null)
            if (listOf(h.x, h.y, h.z, t.x, t.y, t.z).all { it.isFinite() }) PotVector(h.x, h.y, h.z) to PotVector(t.x - h.x, t.y - h.y, t.z - h.z) else null
        } catch (e: Exception) { null }
    }

    /** Main thread. Idempotent. */
    fun start() {
        if (hmd != null) return
        try {
            val provider = HMDTrackingProvider()
            val added = DataProvider.DataListener<HMDTrackingData> { data ->
                val p = data.hmdPose.position
                if ((p.x != 0f || p.y != 0f || p.z != 0f) && p.x.isFinite() && p.y.isFinite() && p.z.isFinite()) {
                    if (world == null) Log.i(TAG, "FULL_HEAD first=$p")
                    world = Vector3(p.x, p.y, p.z)
                    // Round 7: where the player looks, for the panels that follow the view.
                    val f = try { data.hmdPose.rotation.rotateVector(Vector3.BACK) } catch (e: Exception) { null }
                    if (f != null && f.x.isFinite() && f.y.isFinite() && f.z.isFinite()) forward = Vector3(f.x, f.y, f.z)
                }
            }
            provider.addListener(added); provider.start()
            hmd = provider; listener = added
            Log.i(TAG, "FULL_HEAD started support=${provider.supportState}")
        } catch (e: Exception) { Log.w(TAG, "FULL_HEAD unavailable=${e.javaClass.simpleName}") }
    }

    fun stop() {
        val provider = hmd ?: return
        runCatching { listener?.let(provider::removeListener) }; runCatching { provider.stop() }
        hmd = null; listener = null; world = null; forward = null
        Log.i(TAG, "FULL_HEAD stopped")
    }

    /**
     * The head in the coordinates of [frame] (the parent of the panel that asks). Without a sample: [fallback],
     * the place the app assumes for the player (the Stage origin at eye height).
     */
    fun inFrameOf(frame: Entity?, fallback: PotVector?): PotVector? {
        val at = world ?: return fallback
        val local = try { frame?.convertPositionFrom(at, null) } catch (e: Exception) { null } ?: return fallback
        return if (local.x.isFinite() && local.y.isFinite() && local.z.isFinite()) PotVector(local.x, local.y, local.z) else fallback
    }

    private const val TAG = "MagicGardenRoom"
}

/**
 * The direction of one movable panel. It is worked out again when the panel is shown and whenever its place
 * changes (a drag, a restored place, a reset); between those moments it is kept, so a panel does not swing
 * while the player only moves their head.
 */
internal class PanelFacingHold {
    private var at: Vector3? = null
    private var shown = false
    /** Whether [turn] was worked out from a real head sample (not from the assumed place). */
    private var sampled = false
    var turn = PanelFacing.Turn(); private set

    /** [position] and [head] in the same coordinates. Returns the turn to apply now. */
    fun update(position: Vector3, visible: Boolean, head: PotVector?): PanelFacing.Turn {
        val before = at
        val moved = before == null || maxOf(kotlin.math.abs(position.x - before.x), kotlin.math.abs(position.y - before.y),
            kotlin.math.abs(position.z - before.z)) > PanelFacing.MOVED_M
        // A panel that was shown before the first head sample arrived is turned once more when there is one.
        val real = FullHead.world != null
        if (visible && head != null && (!shown || moved || (real && !sampled))) {
            turn = PanelFacing.toward(PotVector(position.x, position.y, position.z), head); at = position; sampled = real
        }
        shown = visible
        return turn
    }
    fun forget() { at = null; shown = false; sampled = false; turn = PanelFacing.Turn() }
}

internal fun PanelFacing.Turn.quat(): Quat = rotation.let { Quat(it.x, it.y, it.z, it.w) }
