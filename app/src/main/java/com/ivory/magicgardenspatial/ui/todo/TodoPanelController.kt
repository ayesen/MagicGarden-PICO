package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.todo.*
import kotlinx.coroutines.flow.*

/**
 * What the task list shows. Finished tasks leave the list but stay in the task file: nothing is
 * deleted, and their IDs keep deduplicating nourishment in the reward ledger.
 */
object TodoList {
    /** How long a just-ticked task stays (struck through, fading) before it leaves the list. */
    const val LINGER_MS = 900L
    const val FADE_MS = 350
    fun visible(tasks: List<TodoTask>, lingering: Set<String>): List<TodoTask> = tasks.filter { !it.completed || it.id in lingering }
    fun leftLabel(open: Int): String = if (open == 1) Str.TODO_TASK_LEFT_ONE.text() else Str.TODO_TASKS_LEFT_MANY.text(open)
}

data class TodoEditorState(val draft: String = "", val editingId: String? = null,
    val busy: Boolean = false, val error: String? = null, val confirmRecovery: Boolean = false)

/** Shared by both fixed canvases; collapsing never issues task commands or discards the draft. */
class TodoPanelController(val store: TodoTaskStore) {
    private val mutable = MutableStateFlow(TodoEditorState())
    val editor = mutable.asStateFlow()
    private val lingeringIds = MutableStateFlow(emptySet<String>())
    /** Tasks ticked in this panel that are still playing their strike-through before leaving the list. */
    val lingering = lingeringIds.asStateFlow()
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
    suspend fun toggle(id: String) {
        command { store.toggleCompletion(id) }
        if(store.state.value.tasks.firstOrNull { it.id==id }?.completed!=true) return
        com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.taskCompleted()
        lingeringIds.update { it+id }
        try { kotlinx.coroutines.delay(TodoList.LINGER_MS) } finally { lingeringIds.update { it-id } }
    }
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
                TaskResult.MissingId -> mutable.value.copy(error=Str.TODO_ERROR_MISSING.text())
                TaskResult.NotReady -> mutable.value.copy(error=Str.TODO_ERROR_NOT_READY.text())
                // The two rules a player can break have their own text; any other detail is shown as it is.
                is TaskResult.InvalidInput -> mutable.value.copy(error=when(result.message) {
                    Str.TODO_ERROR_TITLE.en -> Str.TODO_ERROR_TITLE.text()
                    Str.TODO_ERROR_TOO_MANY.en -> Str.TODO_ERROR_TOO_MANY.text()
                    else -> result.message
                })
                is TaskResult.StorageError -> mutable.value.copy(error=Str.TODO_ERROR_SAVE.text())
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
