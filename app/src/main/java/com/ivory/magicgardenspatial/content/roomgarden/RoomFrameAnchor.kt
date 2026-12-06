package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.data.repository.RoomFrameStore
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.RoomFrame
import com.ivory.magicgardenspatial.domain.surface.RoomFrameRecord
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sense.world.WorldAnchor
import com.pico.spatial.sense.world.WorldTrackingManager
import com.pico.spatial.sense.world.WorldTrackingResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * v1.1 (2026-12-05, round 7): the real-room garden's one reference world anchor (see [RoomFrame]).
 *
 * [open] is called once when the garden opens, before any saved pose is shown; the [frame] it finds is kept until
 * the garden closes (nothing moves while the player is in the garden):
 *  - no reference yet: an anchor is made where the Stage's origin is now and saved. This session's Stage
 *    coordinates are the room's coordinates ([State.Created], identity frame).
 *  - a reference that the headset finds again in time: [State.Loaded], the frame from then to now.
 *  - a reference that is not found (another room, tracking not ready, no access): [State.Unresolved], identity
 *    frame: the garden is shown as it was before this file existed (relative to where the player stands and looks).
 *    The reference is kept, so the same room is found again later. Only when the player then moves, turns, places
 *    or takes back something ([edited]) a new reference is made for what they see now.
 *
 * Everything here may fail without harm: the frame is then the identity. Full Space, real-room garden only.
 * Only this profile's own anchor ID is loaded; no anchor is listed or deleted.
 *
 * @param toScene a point of the world in the garden scene's own coordinates (main thread).
 */
internal class RoomFrameAnchor(private val scope: CoroutineScope, private val store: RoomFrameStore,
    private val toScene: (Vector3) -> Vector3?) {
    enum class State { Idle, Created, Loaded, Unresolved }
    @Volatile var frame: RoomFrame = RoomFrame.Identity; private set
    @Volatile var state = State.Idle; private set
    private var generation = 0
    private var rebase: Job? = null
    /** The anchor this garden made itself: found again in the same visit (the load ran twice), it is still "made here". */
    private var madeHere: String? = null

    /** True when the frame came from a saved reference: every saved pose is then already where it belongs in the room. */
    val loaded: Boolean get() = state == State.Loaded

    suspend fun open(waitMs: Long = 2_500): RoomFrame {
        val token = ++generation
        frame = RoomFrame.Identity; state = State.Idle
        val record = withContext(Dispatchers.IO) { store.load() }
        if (store.blocked != null) { state = State.Unresolved; Log.w(TAG, "ROOM_FRAME state=Unresolved reason=file ${store.blocked}"); return frame }
        if (record == null) {
            val made = create()
            if (token != generation) return frame
            state = if (made != null) State.Created else State.Unresolved
            Log.i(TAG, "ROOM_FRAME state=$state reason=${if (made != null) "first_reference" else "no_anchor"} anchor=${made?.anchorId} mark=${made?.mark}")
            return frame
        }
        if (record.anchorId == madeHere) { state = State.Created; return frame }
        val now = withTimeoutOrNull(waitMs) { locate(record.anchorId) }
        if (token != generation) return frame
        val found = now?.let { RoomFrame.between(record.mark, it) }
        if (found == null) { state = State.Unresolved; Log.i(TAG, "ROOM_FRAME state=Unresolved reason=anchor_not_found anchor=${record.anchorId}") }
        else {
            frame = found; state = State.Loaded
            Log.i(TAG, "ROOM_FRAME state=Loaded anchor=${record.anchorId} saved=${record.mark} now=$now yawDeg=${Math.toDegrees(found.yaw.toDouble())} move=${found.x},${found.y},${found.z}")
        }
        return frame
    }

    /**
     * The player changed a saved pose. In a session whose reference was not found, what they see now becomes the
     * room's layout: a new reference is made (once). Otherwise nothing happens.
     */
    fun edited() {
        if (state != State.Unresolved || rebase?.isActive == true || store.blocked != null) return
        val token = generation
        rebase = scope.launch {
            val made = create()
            if (token == generation && made != null) { state = State.Created; Log.i(TAG, "ROOM_FRAME state=Created reason=edited_unresolved anchor=${made.anchorId} mark=${made.mark}") }
        }
    }

    fun close() { generation++; rebase?.cancel(); rebase = null; frame = RoomFrame.Identity; state = State.Idle; madeHere = null }

    /** A new anchor at the Stage's origin; its record (this session's coordinates are the room's). */
    private suspend fun create(): RoomFrameRecord? {
        val test = testAnchor
        val record = if (test != null) test()?.let { RoomFrameRecord(UUID.randomUUID().toString(), it) } else {
            val anchor = try {
                when (val result = withTimeout(5_000) { WorldTrackingManager.createAnchor(Vector3(0f, 0f, 0f), EulerAngles(0f, 0f, 0f), "MagicGardenRoom") }) {
                    is WorldTrackingResult.Success -> result.data
                    is WorldTrackingResult.Error -> { Log.w(TAG, "ROOM_FRAME_CREATE_UNRESOLVED code=${result.errorCode} ${result.errorMessage}"); null }
                }
            } catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e; null }
            catch (e: Exception) { Log.w(TAG, "ROOM_FRAME_CREATE_UNRESOLVED", e); null }
            anchor?.let { a -> mark(a)?.let { RoomFrameRecord(a.anchorUUID.toString(), it) } }
        } ?: return null
        val saved = withContext(Dispatchers.IO) { runCatching { store.save(record) }.getOrDefault(false) }
        if (saved) madeHere = record.anchorId
        return record.takeIf { saved }
    }

    /** Where the saved anchor is now, in the scene's coordinates. Tried again until it is found; the caller sets the time limit. */
    private suspend fun locate(id: String): RoomFrame.Mark? {
        testAnchor?.let { return it() }
        var attempt = 0
        while (true) {
            try {
                when (val result = withTimeout(2_000) { WorldTrackingManager.loadAnchor(arrayOf(UUID.fromString(id))) }) {
                    is WorldTrackingResult.Success -> result.data?.firstOrNull { it.anchorUUID.toString() == id }?.let { mark(it) }?.let { return it }
                    is WorldTrackingResult.Error -> Log.w(TAG, "ROOM_FRAME_LOAD_UNRESOLVED attempt=$attempt code=${result.errorCode}")
                }
            } catch (e: TimeoutCancellationException) { Log.w(TAG, "ROOM_FRAME_LOAD_UNRESOLVED attempt=$attempt timeout") }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "ROOM_FRAME_LOAD_UNRESOLVED attempt=$attempt", e) }
            attempt++
            delay(300)
        }
    }

    private suspend fun mark(a: WorldAnchor): RoomFrame.Mark? {
        val p = a.transform.position; val q = a.transform.rotation.toQuat()
        val heading = RoomFrame.heading(PotRotation(q.x, q.y, q.z, q.w)) ?: return null
        val local = withContext(Dispatchers.Main.immediate) { toScene(Vector3(p.x, p.y, p.z)) } ?: return null
        return RoomFrame.Mark(local.x, local.y, local.z, heading).takeIf { it.finite }
    }

    companion object {
        private const val TAG = "MagicGardenRoom"
        /**
         * Tests only (the emulator has no world anchors): where "the room's anchor" is in the scene's coordinates in
         * the session that opens next, or null for "not found". The record goes through the real file.
         */
        @Volatile internal var testAnchor: (() -> RoomFrame.Mark?)? = null
    }
}
