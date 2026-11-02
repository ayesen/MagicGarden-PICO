package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.data.repository.LayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import java.util.UUID

class GardenLayoutUseCase(private val repository: LayoutRepository) {
    fun load(): List<FlowerpotData>? = repository.load()?.also(LayoutValidation::validate)
    fun save(pots: List<FlowerpotData>) { LayoutValidation.validate(pots); repository.save(pots) }
}

/** Pure edit rules: unknown targets never mutate a different pot. */
class EditPotsUseCase(private val newId: () -> String = { UUID.randomUUID().toString() }) {
    fun add(pots: List<FlowerpotData>, transform: PotTransform): List<FlowerpotData> =
        (pots + FlowerpotData(newId(), transform)).also(LayoutValidation::validate)

    fun remove(pots: List<FlowerpotData>, id: String): List<FlowerpotData> = pots.filterNot { it.id == id }

    fun move(pots: List<FlowerpotData>, id: String, transform: PotTransform): List<FlowerpotData> =
        pots.map { if (it.id == id) it.copy(transform = transform) else it }.also(LayoutValidation::validate)
}
