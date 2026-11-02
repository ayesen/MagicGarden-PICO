package com.ivory.magicgardenspatial

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.FileLayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class GardenPersistenceInstrumentedTest {
    @Test fun nativeAtomicSaveReopenDeleteAndEmptyLayout() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "persistence-test-${UUID.randomUUID()}")
        check(directory.mkdir())
        try {
            val file = File(directory, "layout.properties")
            val one = FlowerpotData(UUID.randomUUID().toString(), PotTransform(position = PotVector(-0.2f,0.1f,0.2f)))
            val two = FlowerpotData(UUID.randomUUID().toString(), PotTransform(
                position = PotVector(0.2f,-0.1f,-0.2f), rotation = PotRotation(0f,0f,0.6f,0.8f), scale = PotVector(0.8f,0.9f,1f)))
            FileLayoutRepository(file).save(listOf(one,two))
            assertEquals(listOf(one,two), FileLayoutRepository(file).load())
            val moved = one.copy(transform = one.transform.copy(position = PotVector(0.1f,0.2f,0f)))
            FileLayoutRepository(file).save(listOf(moved,two))
            assertEquals(two, FileLayoutRepository(file).load()!![1])
            FileLayoutRepository(file).save(listOf(two))
            assertEquals(listOf(two), FileLayoutRepository(file).load())
            FileLayoutRepository(file).save(emptyList())
            assertEquals(emptyList<FlowerpotData>(), FileLayoutRepository(file).load())
            file.writeText("corrupt layout")
            assertTrue(runCatching { FileLayoutRepository(file).load() }.isFailure)
            assertEquals("corrupt layout", file.readText())
        } finally { directory.deleteRecursively() }
    }
}
