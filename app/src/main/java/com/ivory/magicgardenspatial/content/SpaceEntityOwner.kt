package com.ivory.magicgardenspatial.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.ui.roomgarden.*
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import com.pico.spatial.core.ecs.Entity

/** Native adapter for the existing independent roots; never changes their parents or transforms. */
internal class SpaceEntityOwner(private val navigation:RoomGardenNavigation,private val context:Context,val space:VisualSpace) {
    val qaHooksAllowed get()=(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0 && context.applicationContext.filesDir.name.startsWith("ui-qa-")
    fun observe() {
        val sdk=context.getSelfSpaceState()
        navigation.presentation.observe(when(sdk) {SpaceState.SHARED_SPACE->VisualSpace.Shared;SpaceState.FULL_SPACE->VisualSpace.Full;else->null})
        val key="$sdk:${navigation.state.value.phase}:${navigation.presentation.state.value}"
        if(SpaceVisualDiagnostics.lastMode!=key) {
            SpaceVisualDiagnostics.lastMode=key
            trace("MODE","sdk=$sdk phase=${navigation.state.value.phase} visibility=${navigation.presentation.state.value}")
        }
    }
    fun register(root:Entity,changed:(Boolean)->Unit={}):SpacePresentation.Lease {
        observe();root.enabled=false
        val key=root.getUUID().toString()
        check(key !in SpaceVisualDiagnostics.roots) {"Duplicate visual owner $key"}
        var previous:Boolean?=null
        val lease=navigation.presentation.register(space,root.getName()) {active ->
            val repair=root.enabled!=active
            if(repair) root.enabled=active
            if(previous!=active || repair) {
                changed(active);previous=active
                trace("VISIBILITY","space=$space root=${root.id} uuid=$key name=${root.getName()} enabled=$active repair=$repair")
            }
        }
        SpaceVisualDiagnostics.roots.entries.removeAll {!it.value.lease.registered}
        SpaceVisualDiagnostics.roots[key]=SpaceVisualDiagnostics.Root(space,java.lang.ref.WeakReference(root),lease)
        trace("REGISTER","space=$space root=${root.id} uuid=$key owner=${lease.id} generation=${lease.generation}")
        return lease
    }
    fun release(root:Entity?,lease:SpacePresentation.Lease?) {
        lease?.close()
        root?.let {SpaceVisualDiagnostics.roots.remove(it.getUUID().toString());trace("UNREGISTER","space=$space root=${it.id} owner=${lease?.id}")}
    }
    companion object {
        fun trace(event:String,detail:String)=Log.i("MagicGardenSpace","SPACE_$event mono=${SystemClock.uptimeMillis()} $detail")
    }
}

internal object SpaceVisualDiagnostics {
    data class Root(val space:VisualSpace,val entity:java.lang.ref.WeakReference<Entity>,val lease:SpacePresentation.Lease)
    val roots=linkedMapOf<String,Root>() // Accessed only on Main.
    var lastMode:String?=null
    /** Instrumentation-only gate, installed only in a cache-owned debug QA profile. */
    var beforeSharedAdmission:(suspend (String,Entity)->Unit)?=null
    var restoreWorkspace:(suspend ()->Unit)?=null
}
