package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.domain.todo.*
import kotlinx.coroutines.flow.*

data class TodoEditorState(val draft: String = "", val editingId: String? = null,
    val busy: Boolean = false, val error: String? = null, val confirmRecovery: Boolean = false)

/** Shared by both fixed canvases; collapsing never issues task commands or discards the draft. */
class TodoPanelController(val store: TodoTaskStore) {
    private val mutable = MutableStateFlow(TodoEditorState())
    val editor = mutable.asStateFlow()
    fun draft(value: String) { if(!mutable.value.busy) mutable.value=mutable.value.copy(draft=value,error=null) }
    fun edit(task: TodoTask) { if(!mutable.value.busy) mutable.value=TodoEditorState(task.title,task.id) }
    fun cancel() { if(!mutable.value.busy) mutable.value=TodoEditorState() }
    fun confirmRecovery() { mutable.value=mutable.value.copy(confirmRecovery=true) }

    suspend fun submit() {
        val current=mutable.value
        command(clearDraft=true) {
            if(current.editingId==null) store.create(current.draft) else store.editTitle(current.editingId,current.draft)
        }
    }
    suspend fun toggle(id: String) = command { store.toggleCompletion(id) }
    suspend fun delete(id: String) {
        command(clearDraft=mutable.value.editingId==id) { store.delete(id) }
    }
    suspend fun reload() = command { store.reload() }
    suspend fun restore() {
        if(!mutable.value.confirmRecovery) return
        command { store.restoreBackup() }
    }
    private suspend fun command(clearDraft: Boolean=false, operation: suspend ()->TaskResult) {
        if(mutable.value.busy) return
        mutable.value=mutable.value.copy(busy=true,error=null)
        try {
            val result=operation()
            mutable.value=when(result) {
                is TaskResult.Success -> if(clearDraft) TodoEditorState() else mutable.value.copy(error=null,confirmRecovery=false)
                TaskResult.MissingId -> mutable.value.copy(error="This task no longer exists. Cancel editing or refresh.")
                TaskResult.NotReady -> mutable.value.copy(error="Tasks are not ready. Retry or restore the backup.")
                is TaskResult.InvalidInput -> mutable.value.copy(error=result.message)
                is TaskResult.StorageError -> mutable.value.copy(error="Could not save tasks. Your draft is kept. Retry.")
            }
        } finally { mutable.value=mutable.value.copy(busy=false) }
    }
}

data class TodoProjectionProfile(val widthDp: Int,val heightDp: Int,val widthMeters: Float) {
    val attachmentId get()="todo-tree-tasks-${widthDp}x${heightDp}"
    val heightMeters get()=widthMeters*heightDp/widthDp
}
object TodoProjection {
    val Expanded=TodoProjectionProfile(760,640,0.46f)
    val Compact=TodoProjectionProfile(360,112,0.20f)
    fun profile(expanded: Boolean)=if(expanded) Expanded else Compact
}
