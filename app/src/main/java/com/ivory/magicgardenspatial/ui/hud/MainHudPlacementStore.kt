package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.data.repository.LayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class MainHudPlacementState(val loaded: Boolean = false, val transform: PotTransform? = null,
    val error: String? = null, val writable: Boolean = true)

/** Separate transform file, using the existing checksummed atomic layout codec and ordered IO. */
class MainHudPlacementStore(private val repository: LayoutRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO, private val recordId:String=ID) {
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val mutable = MutableStateFlow(MainHudPlacementState())
    val state = mutable.asStateFlow()

    suspend fun initialize() = mutex.withLock {
        if (mutable.value.loaded) return@withLock
        try {
            val records = withContext(io) { repository.load() }
            require(records == null || (records.size == 1 && records.single().id == recordId)) { "Invalid HUD layout" }
            mutable.value = MainHudPlacementState(loaded = true, transform = records?.single()?.transform)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutable.value = MainHudPlacementState(loaded = true, writable = false,
                error = Str.MENU_POSITION_LOAD_FAILED.text())
        }
    }

    suspend fun save(transform: PotTransform) = mutex.withLock {
        if (!mutable.value.loaded || !mutable.value.writable) return@withLock
        try {
            withContext(NonCancellable + io) { repository.save(listOf(FlowerpotData(recordId, transform))) }
            mutable.value = mutable.value.copy(transform = transform, error = null)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { mutable.value = mutable.value.copy(error = Str.MENU_POSITION_SAVE_FAILED.text()) }
    }

    fun enqueue(transform: PotTransform) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) { save(transform) }
    }
    suspend fun flush() { mutex.withLock { } }

    companion object { const val ID = "940f86c8-7b52-4c22-9f15-1ce802c6fa21" }
}
