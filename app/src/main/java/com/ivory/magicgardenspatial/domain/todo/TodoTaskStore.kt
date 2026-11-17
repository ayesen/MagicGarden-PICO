package com.ivory.magicgardenspatial.domain.todo

import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class TaskStatus { Loading, Ready, RecoveryRequired, Error }

data class TodoTaskState(val tasks: List<TodoTask> = emptyList(), val status: TaskStatus = TaskStatus.Loading,
    val error: String? = null) {
    val totalCount: Int get() = tasks.size
    val completedCount: Int get() = tasks.count { it.completed }
    val incompleteCount: Int get() = totalCount - completedCount
}

sealed interface TaskResult {
    data class Success(val task: TodoTask? = null) : TaskResult
    data object MissingId : TaskResult
    data object NotReady : TaskResult
    data class InvalidInput(val message: String) : TaskResult
    data class StorageError(val message: String) : TaskResult
}

/** UI-neutral process state. Suspend commands serialize IO and publish only durable changes. */
class TodoTaskStore(private val repository: TodoTaskRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val rewards: com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards? = null,
    initialTasks: List<TodoTask>? = null, private val readOnly: Boolean = false) {
    private val mutex = Mutex()
    private var retired=false
    private val mutable = MutableStateFlow(initialTasks?.let {
        TodoTasks.validate(it);TodoTaskState(snapshot(it),if(readOnly) TaskStatus.Error else TaskStatus.Ready)
    } ?: TodoTaskState())
    val state: StateFlow<TodoTaskState> = mutable.asStateFlow()

    suspend fun initialize(): TaskResult = mutex.withLock {
        if(retired) return@withLock TaskResult.NotReady
        if (mutable.value.status != TaskStatus.Loading) return@withLock TaskResult.Success()
        load(false)
    }
    suspend fun reload(): TaskResult = mutex.withLock { if(retired || readOnly) TaskResult.NotReady else load(false) }
    suspend fun restoreBackup(): TaskResult = mutex.withLock { if(retired || readOnly) TaskResult.NotReady else load(true) }

    internal suspend fun <T> developerSnapshot(block:(List<TodoTask>)->T):T = withContext(io) {
        mutex.withLock {
            check(!retired && !readOnly && mutable.value.status==TaskStatus.Ready) {"Tasks need recovery before developer operations"}
            block(mutable.value.tasks)
        }
    }
    internal fun retireForDeveloperProfile() {retired=true;mutable.value=mutable.value.copy(status=TaskStatus.Error,error="Inactive developer profile")}

    private suspend fun load(recover: Boolean): TaskResult = try {
        val loaded = withContext(io) { if(recover) repository.restoreBackup() else repository.load() }
        mutable.value = TodoTaskState(snapshot(loaded.tasks),
            if(readOnly) TaskStatus.Error else if(loaded.recoveryRequired) TaskStatus.RecoveryRequired else TaskStatus.Ready,
            if(loaded.recoveryRequired) "Primary task file unavailable; explicit backup restoration required" else null)
        TaskResult.Success()
    } catch(e: CancellationException) { throw e }
    catch(e: Exception) {
        mutable.value = mutable.value.copy(status = TaskStatus.Error, error = e.message ?: "Tasks could not load")
        TaskResult.StorageError(mutable.value.error!!)
    }

    suspend fun create(title: String): TaskResult = change { tasks ->
        val task = TodoTask(newId(), TodoTasks.title(title), false, now())
        (tasks + task) to task
    }
    suspend fun editTitle(id: String, title: String): TaskResult = update(id) { it.copy(title = TodoTasks.title(title)) }
    suspend fun toggleCompletion(id: String): TaskResult = update(id) { it.copy(completed = !it.completed) }
    suspend fun delete(id: String): TaskResult = change { tasks ->
        val task = tasks.find { it.id == id } ?: return@change null
        tasks.filterNot { it.id == id } to task
    }
    private suspend fun update(id: String, transform: (TodoTask) -> TodoTask): TaskResult = change { tasks ->
        val task = tasks.find { it.id == id } ?: return@change null
        val changed = transform(task)
        tasks.map { if(it.id == id) changed else it } to changed
    }

    private suspend fun change(operation: (List<TodoTask>) -> Pair<List<TodoTask>, TodoTask>?): TaskResult = mutex.withLock {
        if(retired || readOnly || mutable.value.status != TaskStatus.Ready) return@withLock TaskResult.NotReady
        val change = try {
            operation(mutable.value.tasks)?.also { TodoTasks.validate(it.first) }
                ?: return@withLock TaskResult.MissingId
        } catch(e: IllegalArgumentException) { return@withLock TaskResult.InvalidInput(e.message ?: "Invalid task") }
        try {
            // Once accepted, finish the write and publication even if the UI caller goes away.
            withContext(NonCancellable + io) {
                repository.save(change.first)
                val completed = change.second
                if (completed.completed && change.first.any { it.id == completed.id } &&
                    mutable.value.tasks.any { it.id == completed.id && !it.completed }) {
                    rewards?.accept(com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.TaskCompleted(completed.id))
                }
                mutable.value = TodoTaskState(snapshot(change.first), TaskStatus.Ready)
            }
            TaskResult.Success(change.second)
        } catch(e: CancellationException) { throw e }
        catch(e: Exception) {
            mutable.value = mutable.value.copy(error = e.message ?: "Tasks could not save")
            TaskResult.StorageError(mutable.value.error!!)
        }
    }

    private fun snapshot(tasks: List<TodoTask>): List<TodoTask> =
        Collections.unmodifiableList(tasks.sortedWith(TodoTasks.ordering))
}
