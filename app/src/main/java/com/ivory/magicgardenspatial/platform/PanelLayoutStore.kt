package com.ivory.magicgardenspatial.platform

import android.util.Log
import com.ivory.magicgardenspatial.data.repository.PanelOffsetsFile
import com.ivory.magicgardenspatial.domain.model.PanelKey
import com.ivory.magicgardenspatial.domain.model.PanelOffset
import com.ivory.magicgardenspatial.domain.model.PanelOffsets
import com.ivory.magicgardenspatial.domain.model.PanelSpace
import com.ivory.magicgardenspatial.domain.model.PotVector
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * v1.1: where the player dragged the plant panels (saved, per space) and the Ivy toolbar (this app run only).
 * Panel positions only: it never reads or writes a plant pose, a task, the timer or rewards.
 * Never throws; a storage problem leaves dragging working for this run.
 */
class PanelLayoutStore(directory: File) {
    private val file = PanelOffsetsFile(File(directory, PanelOffsetsFile.FILE))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutable: MutableStateFlow<PanelOffsets>
    val state get() = mutable.asStateFlow()
    /** Test/diagnostic: successful writes in this process. */
    val saved = AtomicInteger()
    /** Ivy toolbar position (Stage metres) for this app run; null = default. Not saved. */
    @Volatile var toolbar: PotVector? = null
    /**
     * Where the player dragged the Inventory tray (Stage metres) in this app run; null = in front of the player.
     * A place only: a panel's direction is never kept, it is worked out from the head each time. Not saved.
     */
    @Volatile var inventory: PotVector? = null

    init {
        val loaded = try { file.load() } catch (e: Exception) { PanelOffsetsFile.Loaded.Unreadable(e.javaClass.simpleName) }
        mutable = MutableStateFlow(loaded.offsets)
        Log.i(TAG, "PANEL_LAYOUT_LOADED source=${loaded.javaClass.simpleName} entries=${loaded.offsets.values.size} writable=${loaded.writable}" +
            if (loaded is PanelOffsetsFile.Loaded.Unreadable) " reason=${loaded.reason}" else "")
    }

    fun set(space: PanelSpace, key: PanelKey, offset: PanelOffset) = change("moved ${space.key}.${key.key}") { it.with(space, key, offset) }
    /** "Reset layout" in the garden since v1.1.0: the following panels only. The saved offsets file is not touched. */
    fun resetFollowing() { toolbar = null; inventory = null }
    /** "Reset layout" for one space. */
    fun reset(space: PanelSpace) {
        if (space == PanelSpace.Full) { toolbar = null; inventory = null }
        change("reset ${space.key}") { it.reset(space) }
    }

    private fun change(reason: String, edit: (PanelOffsets) -> PanelOffsets) {
        val before = mutable.value; val after = edit(before)
        if (after == before) return
        mutable.value = after
        // Each write stores the newest value, so the last write to run always leaves the newest file.
        scope.launch {
            val ok = file.save(mutable.value)
            if (ok) saved.incrementAndGet()
            Log.i(TAG, "PANEL_LAYOUT_SAVED ok=$ok reason=$reason entries=${mutable.value.values.size}")
        }
    }

    private companion object { const val TAG = "MagicGardenInput" }
}
