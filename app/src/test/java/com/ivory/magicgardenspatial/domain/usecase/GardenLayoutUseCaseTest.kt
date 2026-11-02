package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.data.repository.LayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class GardenLayoutUseCaseTest {
    private class Memory : LayoutRepository {
        var value: List<FlowerpotData>?=null
        override fun load()=value
        override fun save(pots: List<FlowerpotData>) { value=pots }
    }
    @Test fun distinguishesMissingFromExplicitlyEmpty() {
        val repo=Memory(); val use=GardenLayoutUseCase(repo)
        assertNull(use.load()); use.save(emptyList()); assertEquals(emptyList<FlowerpotData>(),use.load())
    }
    @Test fun rejectsBadRepositoryData() {
        val repo=Memory().apply { value=listOf(FlowerpotData("invalid-id")) }
        assertTrue(runCatching { GardenLayoutUseCase(repo).load() }.isFailure)
    }
}
