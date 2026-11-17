package com.ivory.magicgardenspatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity

internal object PomodoroUnlockGate {
    @Volatile var sharedLoaded=false
    @Volatile var sharedVisible=false
    @Volatile var fullLoaded=false
    @Volatile var fullVisible=false
    fun apply(root:Entity?,available:Boolean,space:String) {
        if(root!=null && root.enabled!=available) {
            root.enabled=available
            Log.i(GARDEN_TAG,"POMODORO_UNLOCK_GATE space=$space available=$available enabled=${root.enabled}")
        }
        when(space) {
            "Shared" -> {sharedLoaded=root!=null;sharedVisible=root?.enabled==true}
            "Full" -> {fullLoaded=root!=null;fullVisible=root?.enabled==true}
        }
    }
}
