package com.ivory.magicgardenspatial.domain.usecase

import com.ivory.magicgardenspatial.data.repository.TomatoClockRepository
import com.ivory.magicgardenspatial.domain.model.TomatoClockData
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TomatoClockLayoutUseCaseTest {
    private class Memory : TomatoClockRepository {
        var value: TomatoClockData?=null
        override fun load()=value
        override fun save(clock: TomatoClockData) { value=clock }
    }
    @Test fun missingClockAndStableSavedIdentityRemainDistinct() {
        val repo=Memory(); val use=TomatoClockLayoutUseCase(repo)
        assertNull(use.load()); val clock=TomatoClockData(UUID.randomUUID().toString())
        use.save(clock); assertEquals(clock,use.load())
    }
    @Test fun concurrentOwnersCreateExactlyOneDurableIdentity() {
        val repo=Memory()
        val pool=java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val tasks=(1..8).map {
                pool.submit(java.util.concurrent.Callable {
                    TomatoClockLayoutUseCase(repo).loadOrCreate { TomatoClockData(UUID.randomUUID().toString()) }
                })
            }
            val results=tasks.map { it.get(5,java.util.concurrent.TimeUnit.SECONDS) }
            assertEquals(1,results.count { it.second })
            assertEquals(1,results.map { it.first.id }.distinct().size)
            assertEquals(repo.value,results.first().first)
        } finally { pool.shutdownNow() }
    }
    @Test fun invalidClockNeverReachesStorage() {
        val repo=Memory(); val use=TomatoClockLayoutUseCase(repo)
        assertTrue(runCatching { use.save(TomatoClockData("invalid")) }.isFailure)
        assertNull(repo.value)
    }
}
