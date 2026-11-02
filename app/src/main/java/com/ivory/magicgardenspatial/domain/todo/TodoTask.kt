package com.ivory.magicgardenspatial.domain.todo

import java.util.UUID

data class TodoTask(val id: String, val title: String, val completed: Boolean, val createdAtMillis: Long)

object TodoTasks {
    const val MAX_TITLE_LENGTH = 200
    const val MAX_TASKS = 10_000
    val ordering = compareBy<TodoTask> { it.createdAtMillis }.thenBy { it.id }
    fun title(input: String): String = input.trim().also {
        require(it.isNotBlank() && it.length <= MAX_TITLE_LENGTH) { "Title must contain 1–200 nonblank characters" }
    }
    fun validate(tasks: List<TodoTask>) {
        require(tasks.size <= MAX_TASKS) { "Too many tasks" }
        require(tasks.map { it.id }.toSet().size == tasks.size) { "Duplicate task ID" }
        tasks.forEach {
            require(UUID.fromString(it.id).toString() == it.id) { "Invalid task ID" }
            require(title(it.title) == it.title) { "Title is not normalized" }
            require(it.createdAtMillis >= 0) { "Invalid creation timestamp" }
        }
    }
}

data class TaskLoad(val tasks: List<TodoTask>, val recoveryRequired: Boolean = false)

interface TodoTaskRepository {
    fun load(): TaskLoad
    fun save(tasks: List<TodoTask>)
    /** Explicitly restore a valid backup, preserving any damaged primary for inspection. */
    fun restoreBackup(): TaskLoad
}
