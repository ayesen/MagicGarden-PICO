package com.ivory.magicgardenspatial.platform

import com.ivory.magicgardenspatial.domain.text.Str
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log

/**
 * MVP B1: Spatial SDK 6.2 gives plane data only after the user allows `com.picovr.permission.SPATIAL_DATA`
 * (manifest entry plus runtime request). Read-only checks plus the system request; a refusal is a normal
 * state: plants use a comfort pose and the Ivy toolbar explains it.
 */
object SpatialDataAccess {
    const val PERMISSION="com.picovr.permission.SPATIAL_DATA"
    const val REQUEST_CODE=6208
    /** The automatic request on Full Space entry is made once per app start. */
    val asked=java.util.concurrent.atomic.AtomicBoolean(false)
    val HINT:String get()=Str.SPATIAL_ACCESS_HINT.text()
    fun granted(context:Context)=try { context.checkSelfPermission(PERMISSION)==PackageManager.PERMISSION_GRANTED }
        catch(e:Exception) { Log.w("MagicGardenRoom","SPATIAL_ACCESS_CHECK_FAILED",e);false }
    private fun activity(context:Context):Activity? {
        var node:Context?=context
        while(node is ContextWrapper) { if(node is Activity) return node; node=node.baseContext }
        return null
    }
    /** Shows the system dialog when the system still allows it. @return false when no request could be made. */
    fun request(context:Context):Boolean {
        val host=activity(context) ?: run { Log.w("MagicGardenRoom","SPATIAL_ACCESS_REQUEST host=none");return false }
        return try { host.requestPermissions(arrayOf(PERMISSION),REQUEST_CODE);Log.i("MagicGardenRoom","SPATIAL_ACCESS_REQUEST made=true");true }
        catch(e:Exception) { Log.w("MagicGardenRoom","SPATIAL_ACCESS_REQUEST_FAILED",e);false }
    }
}
