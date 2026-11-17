package com.ivory.magicgardenspatial.ui.roomgarden

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import com.pico.spatial.core.container.SpatialContainerStateEvent
import com.pico.spatial.core.container.SpatialContainerStateObserver
import com.pico.spatial.core.container.SpatialContainerStateOwner
import com.pico.spatial.ui.platform.LocalSpatialContainerStateOwner
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator

/** Owns SDK window chrome, which is outside every app ECS root. No polling or window recreation. */
@Composable
internal fun WorkspaceWindowLifecycle() {
    val context=LocalContext.current
    val navigation=(context.applicationContext as SpatialApplication).roomGarden
    val navigator=LocalSpatialNavigator.current
    val owner=LocalSpatialContainerStateOwner.current
    val visibility by navigation.presentation.state.collectAsState()
    val stageSession by navigation.stageSession.collectAsState()
    fun minimize(reason:String) {
        // Recheck at execution time: an older focus event must never minimize the returning window.
        if(navigation.stageSession.value==0L || navigation.state.value.phase!=RoomGardenPhase.Garden ||
            !navigation.presentation.state.value.full || context.getSelfSpaceState()!=SpaceState.FULL_SPACE) return
        val success=navigator.minimizeWindowContainer(RoomGardenSpec.WorkspaceId)
        WorkspaceWindowDiagnostics.requests++
        WorkspaceWindowDiagnostics.lastSucceeded=success
        Log.i("MagicGardenSpace","WORKSPACE_CHROME_MINIMIZE reason=$reason success=$success owner=${owner.name}")
    }
    // openStage may return before its content exists. Stage attachment is the readiness event.
    LaunchedEffect(visibility.full,stageSession,navigator) {if(visibility.full && stageSession!=0L) minimize("stage_admission")}
    DisposableEffect(owner,navigator,navigation) {
        val handler=Handler(Looper.getMainLooper())
        val active=java.util.concurrent.atomic.AtomicBoolean(true)
        var pending:Runnable?=null
        val observer=object:SpatialContainerStateObserver {
            override fun onStateChanged(source:SpatialContainerStateOwner,event:SpatialContainerStateEvent) {
                if(!active.get()) return
                if(event==SpatialContainerStateEvent.ON_FOCUSED || event==SpatialContainerStateEvent.ON_STAGED ||
                    event==SpatialContainerStateEvent.ON_SIGHTED) {
                    pending?.let(handler::removeCallbacks)
                    val session=navigation.stageSession.value
                    val callback=Runnable {
                        if(active.get() && session!=0L && session==navigation.stageSession.value) minimize("window_exposed")
                    }
                    pending=callback;handler.post(callback)
                }
            }
        }
        owner.stateObservable.addObserver(observer)
        onDispose {active.set(false);pending?.let(handler::removeCallbacks);owner.stateObservable.removeObserver(observer)}
    }
}

internal object WorkspaceWindowDiagnostics {
    var requests=0;internal set
    var lastSucceeded=false;internal set
}
