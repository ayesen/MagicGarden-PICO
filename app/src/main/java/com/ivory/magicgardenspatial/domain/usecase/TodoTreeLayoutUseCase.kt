package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.data.repository.TodoTreeRepository
import com.ivory.magicgardenspatial.domain.model.*

class TodoTreeLayoutUseCase(private val repository: TodoTreeRepository) {
    /** One identity per local Android player profile, durable before 3D loading begins. */
    fun loadOrCreate(create: () -> TodoTreeData): Pair<TodoTreeData, Boolean> = synchronized(repository) {
        val saved = load()
        if (saved != null) saved to false else create().also(::save) to true
    }
    fun load(): TodoTreeData? = repository.load()?.also(::validate)
    fun save(clock: TodoTreeData) { validate(clock); repository.save(clock) }
    private fun validate(clock: TodoTreeData) = LayoutValidation.validate(listOf(FlowerpotData(clock.id, clock.transform)))
}
