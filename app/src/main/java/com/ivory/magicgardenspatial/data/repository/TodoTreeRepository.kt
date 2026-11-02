package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.FlowerpotData
import com.ivory.magicgardenspatial.domain.model.TodoTreeData
import java.io.File

interface TodoTreeRepository {
    fun load(): TodoTreeData?
    fun save(clock: TodoTreeData)
}

/** Reuse the proven atomic transform codec in a separate typed file; never migrate/rewrite pot v1 records. */
class FileTodoTreeRepository(file: File) : TodoTreeRepository {
    private val transforms = FileLayoutRepository(file)
    override fun load(): TodoTreeData? {
        val records = transforms.load() ?: return null
        require(records.size == 1) { "To-Do Tree layout must contain one object" }
        return records.single().let { TodoTreeData(it.id, it.transform) }
    }
    override fun save(clock: TodoTreeData) {
        transforms.save(listOf(FlowerpotData(clock.id, clock.transform)))
    }
}
