package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One bounded, read-only head-pose sample at Full Space entry (HMD tracking exists only in Full Space).
 * Used only to choose default heights for UI the player has not placed. Never follows the head.
 */
internal object FullEyeHeight {
    /** @return the first non-zero HMD position in world space, or null (unsupported, no data, timeout). */
    suspend fun sample(timeoutMs:Long=1_500):Vector3?=samplePose(timeoutMs)?.first
    /** Position and looking direction (world space). The direction is the device pointing axis, like the controller ray. */
    suspend fun samplePose(timeoutMs:Long=1_500):Pair<Vector3,Vector3>? {
        val hmd=try { HMDTrackingProvider() } catch(e:Exception) { Log.w("MagicGardenRoom","FULL_EYE_HEIGHT unavailable=${e.javaClass.simpleName}"); return null }
        val first=CompletableDeferred<Pair<Vector3,Vector3>>()
        val listener=DataProvider.DataListener<HMDTrackingData> { data ->
            val p=data.hmdPose.position
            if(p.x!=0f || p.y!=0f || p.z!=0f) first.complete(Vector3(p.x,p.y,p.z) to data.hmdPose.rotation.rotateVector(Vector3.BACK))
        }
        return try {
            hmd.addListener(listener); hmd.start()
            withTimeoutOrNull(timeoutMs) { first.await() }.also {
                Log.i("MagicGardenRoom","FULL_EYE_HEIGHT support=${hmd.supportState} world=${it?.first} forward=${it?.second}")
            }
        } catch(e:kotlinx.coroutines.CancellationException) { throw e }
        catch(e:Exception) { Log.w("MagicGardenRoom","FULL_EYE_HEIGHT failed=${e.javaClass.simpleName}"); null }
        finally { runCatching { hmd.removeListener(listener) }; runCatching { hmd.stop() } }
    }
}
