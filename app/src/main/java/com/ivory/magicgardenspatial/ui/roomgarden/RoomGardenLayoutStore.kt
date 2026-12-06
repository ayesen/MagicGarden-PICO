package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.data.repository.RoomGardenLayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RoomGardenLayoutState(val layout:RoomGardenLayout?=null,val error:String?=null)

/** Process-owned writer: release/disposal saves survive the Stage composition's cancellation. */
class RoomGardenLayoutStore(private val repository:RoomGardenLayoutRepository) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutex=Mutex()
    private var initialized=false
    private val mutable=MutableStateFlow(RoomGardenLayoutState())
    val state=mutable.asStateFlow()

    suspend fun initialize() = mutex.withLock {
        if(initialized) return@withLock
        try {
            val layout=withContext(Dispatchers.IO) {
                repository.load() ?: RoomGardenLayout.initial().also(repository::save)
            }
            mutable.value=RoomGardenLayoutState(layout)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { mutable.value=RoomGardenLayoutState(error=Str.ROOM_LAYOUT_LOAD_FAILED.text()) }
        initialized=true
    }
    suspend fun move(value:SpatialObjectSnapshot) = mutex.withLock {
        val previous=mutable.value.layout ?: return@withLock
        try {
            val next=previous.moved(value)
            withContext(Dispatchers.IO) { repository.save(next) }
            mutable.value=RoomGardenLayoutState(next)
        } catch(e:CancellationException) { throw e }
        catch(e:Exception) { mutable.value=mutable.value.copy(error=Str.ROOM_POSITION_SAVE_FAILED.text()) }
    }
    fun enqueue(value:SpatialObjectSnapshot) {
        // Acquire/queue on the mutex immediately, so a subsequent exit flush observes this write.
        scope.launch(start=CoroutineStart.UNDISPATCHED) { move(value) }
    }
    suspend fun flush() { mutex.withLock { } }
}
