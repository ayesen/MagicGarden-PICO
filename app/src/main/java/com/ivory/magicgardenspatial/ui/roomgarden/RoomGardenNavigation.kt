package com.ivory.magicgardenspatial.ui.roomgarden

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
    private val mutex=Mutex()
    private val mutable=MutableStateFlow(RoomGardenNavigationState())
    val state=mutable.asStateFlow()
    private val serial=AtomicLong()
    private var session=0L

    suspend fun enter(open: suspend ()->RoomGardenOpenResult) {
        if(!mutex.tryLock()) return
        try {
            if(mutable.value.phase!=RoomGardenPhase.Workspace) return
            mutable.value=RoomGardenNavigationState(RoomGardenPhase.Opening)
            withContext(NonCancellable) {
                try {
                    mutable.value=when(open()) {
                        RoomGardenOpenResult.Allowed -> RoomGardenNavigationState(RoomGardenPhase.Garden)
                        RoomGardenOpenResult.NotAllowed -> RoomGardenNavigationState(error="Garden mode is not available right now. Try again.")
                    }
                } catch(e: Exception) {
                    mutable.value=RoomGardenNavigationState(error="Garden could not open. Please try again.")
                }
            }
        } finally { mutex.unlock() }
    }

    suspend fun exit(close: suspend ()->Unit) {
        if(!mutex.tryLock()) return
        try {
            if(mutable.value.phase!=RoomGardenPhase.Garden) return
            mutable.value=RoomGardenNavigationState(RoomGardenPhase.Closing)
            withContext(NonCancellable) {
                try {
                    close()
                    // The SDK can return before Stage composition destruction. Keep entry
                    // disabled until that session releases its entities.
                    if(session==0L) mutable.value=RoomGardenNavigationState()
                } catch(e: Exception) {
                    if(mutable.value.phase!=RoomGardenPhase.Workspace)
                        mutable.value=RoomGardenNavigationState(RoomGardenPhase.Garden,"Could not return to Workspace. Please try again.")
                }
            }
        } finally { mutex.unlock() }
    }

    fun sceneAttached(): Long {
        session=serial.incrementAndGet()
        mutable.value=RoomGardenNavigationState(RoomGardenPhase.Garden)
        return session
    }
    fun sceneDisposed(token: Long) {
        if(token!=session) return
        session=0
        if(mutable.value.phase!=RoomGardenPhase.Opening) mutable.value=RoomGardenNavigationState()
    }
}
