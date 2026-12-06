package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.text.Str
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import java.util.concurrent.atomic.AtomicLong

object RoomGardenSpec {
    const val StageId = "MagicGardenRoomStage"
    const val WorkspaceId = "YourVolumetricWindowContainer"
    const val ControlsId = "room-garden-controls-640x200"
    const val ControlsWidthMeters = 0.52f
    const val PlantBaseY = 1.0f
    const val PlantZ = -1.5f
}

enum class RoomGardenPhase { Workspace, Opening, Garden, Closing }
data class RoomGardenNavigationState(val phase: RoomGardenPhase = RoomGardenPhase.Workspace, val error: String? = null) {
    val busy get() = phase == RoomGardenPhase.Opening || phase == RoomGardenPhase.Closing
}
enum class RoomGardenOpenResult { Allowed, NotAllowed }

/** Process-owned transition guard, independent of layouts, timers, tasks and SDK objects. */
class RoomGardenNavigation {
    val presentation=SpacePresentation()
    private val mutex=Mutex()
    private val mutable=MutableStateFlow(RoomGardenNavigationState())
    val state=mutable.asStateFlow()
    private val serial=AtomicLong()
    private val mutableStageSession=MutableStateFlow(0L)
    val stageSession=mutableStageSession.asStateFlow()
    private var session:Long
        get()=mutableStageSession.value
        set(value) {mutableStageSession.value=value}

    suspend fun enter(open: suspend ()->RoomGardenOpenResult) {
        if(!mutex.tryLock()) return
        try {
            if(mutable.value.phase!=RoomGardenPhase.Workspace) return
            presentation.request(null)
            mutable.value=RoomGardenNavigationState(RoomGardenPhase.Opening)
            withContext(NonCancellable) {
                try {
                    mutable.value=when(open()) {
                        RoomGardenOpenResult.Allowed -> RoomGardenNavigationState(RoomGardenPhase.Garden)
                        RoomGardenOpenResult.NotAllowed -> RoomGardenNavigationState(error=Str.GARDEN_NOT_AVAILABLE.text())
                    }
                } catch(e: Exception) {
                    mutable.value=RoomGardenNavigationState(error=Str.GARDEN_OPEN_FAILED.text())
                }
                presentation.request(if(mutable.value.phase==RoomGardenPhase.Garden) VisualSpace.Full else VisualSpace.Shared)
            }
        } finally { mutex.unlock() }
    }

    suspend fun exit(close: suspend ()->Unit) {
        if(!mutex.tryLock()) return
        try {
            if(mutable.value.phase!=RoomGardenPhase.Garden) return
            presentation.request(null)
            mutable.value=RoomGardenNavigationState(RoomGardenPhase.Closing)
            withContext(NonCancellable) {
                try {
                    close()
                    // The SDK can return before Stage composition destruction. Keep entry
                    // disabled until that session releases its entities.
                    if(session==0L) {mutable.value=RoomGardenNavigationState();presentation.request(VisualSpace.Shared)}
                } catch(e: Exception) {
                    if(mutable.value.phase!=RoomGardenPhase.Workspace)
                        mutable.value=RoomGardenNavigationState(RoomGardenPhase.Garden,Str.WORKSPACE_RETURN_FAILED.text())
                    presentation.request(if(mutable.value.phase==RoomGardenPhase.Workspace) VisualSpace.Shared else VisualSpace.Full)
                }
            }
        } finally { mutex.unlock() }
    }

    fun sceneAttached(): Long {
        session=serial.incrementAndGet()
        mutable.value=RoomGardenNavigationState(RoomGardenPhase.Garden)
        presentation.request(VisualSpace.Full)
        return session
    }
    fun sceneDisposed(token: Long) {
        if(token!=session) return
        session=0
        if(mutable.value.phase!=RoomGardenPhase.Opening) {mutable.value=RoomGardenNavigationState();presentation.request(VisualSpace.Shared)}
    }

    /** A system-closed Stage need not dispose its retained composition immediately. */
    fun workspaceConfirmed() {
        // Never reconcile over an accepted SDK open/close that is still in flight.
        if(mutex.isLocked) return
        if(mutable.value.phase==RoomGardenPhase.Workspace) return
        // Invalidate the retained Stage token before it can dispose a newer session.
        session=0L
        mutable.value=RoomGardenNavigationState()
        presentation.request(VisualSpace.Shared)
    }
}
