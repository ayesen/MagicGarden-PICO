package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.pico.spatial.sense.world.*
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.EulerAngles
import kotlinx.coroutines.*
import java.util.UUID
import kotlin.math.abs

/** Full Space only; explicit profile-owned UUIDs. No enumeration/deletion of app-wide anchors. */
internal class IvySpatialAnchors(private val scope:CoroutineScope) {
    private val poses=mutableMapOf<String,IvyWallPose>()
    private val wanted=mutableSetOf<String>()
    private var cancel:(()->Unit)?=null
    private var loadJob:Job?=null
    private var generation=0
    var revision=0L;private set
    fun pose(id:String?)=id?.let(poses::get)
    /** Read-only (Performance B2): bounded saved-anchor loads are still in flight. */
    val loading get()=loadJob?.isActive==true
    fun start(saved:List<IvySavedStroke>) {
        close();val token=generation
        wanted.addAll(saved.mapNotNull {it.anchorId})
        runCatching {
            val sub=WorldTrackingManager.subscribeAnchorUpdate {update ->scope.launch {
                if(token!=generation) return@launch
                val id=update.anchor.anchorUUID.toString()
                if(id !in wanted) return@launch
                when(update.event) {
                    AnchorUpdate.Event.REMOVED -> {poses.remove(id);revision++}
                    AnchorUpdate.Event.ADDED,AnchorUpdate.Event.UPDATED,AnchorUpdate.Event.LOADED -> accept(update.anchor)
                    else -> {poses.remove(id);revision++}
                }
            }}
            cancel=sub::cancel
        }.onFailure {Log.w(RoomIvySession.TAG,"IVY_ANCHOR_SUBSCRIBE_UNAVAILABLE",it)}
        if(wanted.isEmpty()) return
        // The emulator can return only part of a successful batch (or fail a batch containing
        // historical missing anchors). An unrelated parked record must not block a valid one.
        val ids=saved.asReversed().mapNotNull {it.anchorId}.distinct()
        loadJob=scope.launch {
            repeat(3) {attempt ->
                for(id in ids) {
                    if(token!=generation) return@launch
                    if(id in poses) continue
                    try {
                        when(val result=withTimeout(5000) {WorldTrackingManager.loadAnchor(arrayOf(UUID.fromString(id)))}) {
                            is WorldTrackingResult.Success -> if(token==generation) result.data?.forEach(::accept)
                            is WorldTrackingResult.Error -> Log.w(RoomIvySession.TAG,"IVY_ANCHOR_LOAD_UNRESOLVED id=$id attempt=$attempt code=${result.errorCode} ${result.errorMessage}")
                        }
                    } catch(e:CancellationException) {if(e !is TimeoutCancellationException) throw e;Log.w(RoomIvySession.TAG,"IVY_ANCHOR_LOAD_TIMEOUT id=$id attempt=$attempt")}
                    catch(e:Exception) {Log.w(RoomIvySession.TAG,"IVY_ANCHOR_LOAD_UNRESOLVED id=$id attempt=$attempt",e)}
                    if(token==generation) Log.i(RoomIvySession.TAG,"IVY_ANCHOR_LOAD_RESULT id=$id attempt=$attempt resolved=${id in poses}")
                }
                if(ids.all {it in poses}) return@launch
                if(attempt<2) delay(1000L*(attempt+1))
            }
        }
    }
    private fun accept(a:WorldAnchor) {
        val id=a.anchorUUID.toString();if(id !in wanted) return
        val p=a.transform.position;val q=a.transform.rotation.toQuat()
        val pose=IvyWallPose(SurfacePoint(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w))
        if(listOf(p.x,p.y,p.z,q.x,q.y,q.z,q.w).all {it.isFinite()} &&
            abs(q.x*q.x+q.y*q.y+q.z*q.z+q.w*q.w-1f)<0.001f) {
            if(poses[id]!=pose) {poses[id]=pose;revision++}
        } else {poses.remove(id);revision++}
    }
    suspend fun create(s:IvySavedStroke):Pair<String,IvyWallPose>? {
        val token=generation
        return try {
            val p=s.wall.pose.position
            when(val result=withTimeout(5000) {WorldTrackingManager.createAnchor(Vector3(p.x,p.y,p.z),EulerAngles(0f,0f,0f),"MagicIvy-${s.path.id}")}) {
                is WorldTrackingResult.Success -> result.data?.takeIf {token==generation}?.let {
                    val id=it.anchorUUID.toString();wanted.add(id);accept(it)
                    poses[id]?.let {pose->id to pose}
                }
                is WorldTrackingResult.Error -> {Log.w(RoomIvySession.TAG,"IVY_ANCHOR_CREATE_UNRESOLVED code=${result.errorCode} ${result.errorMessage}");null}
            }
        } catch(e:CancellationException) {if(e !is TimeoutCancellationException) throw e;null}
        catch(e:Exception) {Log.w(RoomIvySession.TAG,"IVY_ANCHOR_CREATE_UNRESOLVED",e);null}
    }
    fun close() {
        generation++;revision++
        loadJob?.cancel();loadJob=null
        runCatching {cancel?.invoke()}.onFailure {Log.w(RoomIvySession.TAG,"IVY_ANCHOR_UNSUBSCRIBE_FAILED",it)}
        cancel=null;poses.clear();wanted.clear()
    }
}
