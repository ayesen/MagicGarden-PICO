package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.FlowerpotData

interface LayoutRepository {
    /** Null means no save yet; an empty list is an intentionally empty garden. */
    fun load(): List<FlowerpotData>?
    fun save(pots: List<FlowerpotData>)
}
