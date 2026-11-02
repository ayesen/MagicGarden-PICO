package com.ivory.magicgardenspatial.ui.garden

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.usecase.TomatoClockLayoutUseCase
import java.util.UUID
import com.ivory.magicgardenspatial.domain.usecase.TodoTreeLayoutUseCase
import com.ivory.magicgardenspatial.domain.model.FlowerpotData
import com.ivory.magicgardenspatial.domain.usecase.EditPotsUseCase
import com.ivory.magicgardenspatial.domain.usecase.GardenLayoutUseCase
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class GardenViewModel(
    private val layouts: GardenLayoutUseCase,
    private val edits: EditPotsUseCase = EditPotsUseCase(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    testScope: CoroutineScope? = null,
    private val trees: TodoTreeLayoutUseCase? = null,
    private val clocks: TomatoClockLayoutUseCase? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(GardenUiState())
    val state: StateFlow<GardenUiState> = mutableState.asStateFlow()
    private val scope = testScope ?: viewModelScope
    private data class SaveRequest(val revision: Long, val pots: List<FlowerpotData>, val clock: TomatoClockData?, val tree: TodoTreeData?)
    private val requests = Channel<SaveRequest>(Channel.CONFLATED)
    private val writerScope = CoroutineScope(SupervisorJob() + io)
    private var revision = 0L

    init {
        // One ordered writer; queued activity-disposal saves drain before it exits.
        writerScope.launch {
            try {
                for (request in requests) {
                    val result = runCatching {
                        request.tree?.let { trees?.save(it) }
                        layouts.save(request.pots)
                        request.clock?.let { clocks?.save(it) }
                    }
                    withContext(main) {
                        if (request.revision == revision) mutableState.value = mutableState.value.copy(
                            saving = false,
                            message = if (result.isSuccess) "Layout saved" else "Save failed. Changes are still in memory.",
                        )
                        result.exceptionOrNull()?.let { System.err.println("MagicGardenPersistence SAVE_FAILED: $it") }
                        if (result.isSuccess) println("MagicGardenPersistence LAYOUT_SAVED count=${request.pots.size} revision=${request.revision}")
                    }
                }
            } finally { writerScope.cancel() }
        }
        scope.launch {
            try {
                val saved = withContext(io) { layouts.load() }
                val pots = saved ?: edits.add(emptyList(), PotTransform())
                // A clock file error must not disable the established flowerpot workflow.
                val clockResult = withContext(io) { runCatching { clocks?.loadOrCreate { TomatoClockData(UUID.randomUUID().toString()) } } }
                val clockLoad = clockResult.getOrNull()
                val savedClock = clockLoad?.first
                val clockError = clockResult.exceptionOrNull() ?: savedClock?.takeIf { clock -> pots.any { it.id == clock.id } }
                    ?.let { IllegalArgumentException("Clock ID duplicates a flowerpot ID") }
                val clock = if (clockError == null) savedClock else null
                val treeResult = withContext(io) { runCatching { trees?.loadOrCreate { TodoTreeData(UUID.randomUUID().toString()) } } }
                val treeLoad = treeResult.getOrNull()
                val tree = treeLoad?.first?.also { candidate ->
                    require(pots.none { it.id == candidate.id } && clock?.id != candidate.id) { "Tree ID collision" }
                }
                treeResult.exceptionOrNull()?.let { System.err.println("MagicGardenPersistence TREE_LOAD_FAILED: $it") }
                tree?.let { println("MagicGardenPersistence TREE_LOADED id=${it.id} transform=${it.transform}") }
                mutableState.value = GardenUiState(pots = pots, tomatoClock = clock,
                    todoTree = tree, treeNeedsPlacement = treeLoad?.second == true,
                    clockNeedsPlacement = clockLoad?.second == true,
                    assetError = treeResult.exceptionOrNull()?.let { "Tree layout could not load; saved data preserved." } ?: clockError?.let { "Clock layout could not load; flowerpots are still available." },
                    loading = false, message = "Layout loaded")
                clockError?.let { System.err.println("MagicGardenPersistence CLOCK_LOAD_FAILED: $it") }
                clock?.let { println("MagicGardenPersistence CLOCK_LOADED id=${it.id} firstLaunch=${clockLoad?.second == true} transform=${it.transform}") }
                println("MagicGardenPersistence LAYOUT_LOADED count=${pots.size} firstLaunch=${saved == null} ids=${pots.map { it.id }}")
                if (saved == null) save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.value = GardenUiState(loading = false, loadFailed = true,
                    message = "Could not load garden. Saved data was preserved.")
                System.err.println("MagicGardenPersistence LOAD_FAILED: $e")
            }
        }
    }

    fun onEvent(event: GardenEvent) {
        val current = mutableState.value
        if (current.loading || current.loadFailed) return
        when (event) {
            is GardenEvent.Add -> {
                if (event.transform == null) {
                    mutableState.value = current.copy(message = "No free space. Move or remove a pot.")
                    return
                }
                runCatching { edits.add(current.pots, event.transform) }.fold(
                    onSuccess = { mutableState.value = current.copy(pots = it, selectedId = it.last().id); save() },
                    onFailure = { mutableState.value = current.copy(message = "Cannot add another pot.") },
                )
            }
            is GardenEvent.Select -> if (current.pots.any { it.id == event.id } || current.tomatoClock?.id == event.id || current.todoTree?.id == event.id) {
                mutableState.value = current.copy(selectedId = event.id)
            }
            is GardenEvent.Move -> if (current.pots.any { it.id == event.id }) {
                mutableState.value = current.copy(pots = edits.move(current.pots, event.id, event.transform))
                save()
            }
            is GardenEvent.MoveTodoTree -> current.todoTree?.takeIf { it.id == event.id }?.let { tree ->
                LayoutValidation.validate(listOf(FlowerpotData(tree.id, event.transform)))
                mutableState.value = current.copy(todoTree = tree.copy(transform = event.transform), treeNeedsPlacement = false)
                save()
            }
            is GardenEvent.MoveTomatoClock -> current.tomatoClock?.takeIf { it.id == event.id }?.let { clock ->
                LayoutValidation.validate(listOf(FlowerpotData(clock.id, event.transform)))
                mutableState.value = current.copy(tomatoClock = clock.copy(transform = event.transform), clockNeedsPlacement = false)
                save()
            }
            is GardenEvent.AssetLoadFailed -> mutableState.value = current.copy(assetError = event.message)
            GardenEvent.RemoveSelected -> current.selectedId?.takeIf { id -> current.pots.any { it.id == id } }?.let { id ->
                mutableState.value = current.copy(pots = edits.remove(current.pots, id), selectedId = null)
                save()
            }
            GardenEvent.Save -> save()
        }
    }

    private fun save() {
        revision++
        mutableState.value = mutableState.value.copy(saving = true, message = "Saving layout…")
        val state = mutableState.value
        requests.trySend(SaveRequest(revision, state.pots.toList(), state.tomatoClock.takeUnless { state.clockNeedsPlacement }, state.todoTree.takeUnless { state.treeNeedsPlacement }))
    }

    public override fun onCleared() {
        requests.close()
        super.onCleared()
    }
}
