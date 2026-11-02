package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.FlowerpotData
import com.ivory.magicgardenspatial.domain.model.TomatoClockData
import java.io.File

interface TomatoClockRepository {
    fun load(): TomatoClockData?
    fun save(clock: TomatoClockData)
}

/** Reuse the proven atomic transform codec in a separate typed file; never migrate/rewrite pot v1 records. */
class FileTomatoClockRepository(file: File) : TomatoClockRepository {
    private val transforms = FileLayoutRepository(file)
    override fun load(): TomatoClockData? {
        val records = transforms.load() ?: return null
        require(records.size == 1) { "Tomato clock layout must contain one object" }
        return records.single().let { TomatoClockData(it.id, it.transform) }
    }
    override fun save(clock: TomatoClockData) {
        transforms.save(listOf(FlowerpotData(clock.id, clock.transform)))
    }
}
