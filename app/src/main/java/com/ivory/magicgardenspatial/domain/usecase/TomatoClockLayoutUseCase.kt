package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.data.repository.TomatoClockRepository
import com.ivory.magicgardenspatial.domain.model.*

class TomatoClockLayoutUseCase(private val repository: TomatoClockRepository) {
    /** One identity per local Android player profile, durable before 3D loading begins. */
    fun loadOrCreate(create: () -> TomatoClockData): Pair<TomatoClockData, Boolean> = synchronized(repository) {
        val saved = load()
        if (saved != null) saved to false else create().also(::save) to true
    }
    fun load(): TomatoClockData? = repository.load()?.also(::validate)
    fun save(clock: TomatoClockData) { validate(clock); repository.save(clock) }
    private fun validate(clock: TomatoClockData) = LayoutValidation.validate(listOf(FlowerpotData(clock.id, clock.transform)))
}
