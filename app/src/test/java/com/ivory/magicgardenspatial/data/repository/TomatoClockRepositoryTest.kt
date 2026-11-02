package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class TomatoClockRepositoryTest {
    @Test fun clockRoundTripLeavesExistingPotFileUntouched() {
        val dir=Files.createTempDirectory("clock-layout-test").toFile()
        try {
            val pots=FileLayoutRepository(File(dir,"pots")); val original=listOf(FlowerpotData(UUID.randomUUID().toString()))
            pots.save(original); val bytes=File(dir,"pots").readBytes()
            val clock=TomatoClockData(UUID.randomUUID().toString(),PotTransform(
                PotVector(0.1f,-0.1f,0.25f),PotRotation(0f,0f,0.6f,0.8f),PotVector(0.8f,0.9f,1f)))
            FileTomatoClockRepository(File(dir,"clock")).save(clock)
            assertEquals(clock,FileTomatoClockRepository(File(dir,"clock")).load())
            assertArrayEquals(bytes,File(dir,"pots").readBytes()); assertEquals(original,pots.load())
        } finally { dir.deleteRecursively() }
    }
    @Test fun missingClockDoesNotSeedOrChangeExistingPotData() {
        val dir=Files.createTempDirectory("clock-layout-test").toFile()
        try { assertNull(FileTomatoClockRepository(File(dir,"clock")).load()) }
        finally { dir.deleteRecursively() }
    }
    @Test fun multipleClockRecordsAreRejectedWithoutOverwritingFile() {
        val dir=Files.createTempDirectory("clock-layout-test").toFile()
        try {
            val file=File(dir,"clock")
            FileLayoutRepository(file).save(List(2) { FlowerpotData(UUID.randomUUID().toString()) })
            val before=file.readBytes()
            assertTrue(runCatching { FileTomatoClockRepository(file).load() }.isFailure)
            assertArrayEquals(before,file.readBytes())
        } finally { dir.deleteRecursively() }
    }
}
