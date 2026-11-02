package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class LayoutRepositoryTest {
    private fun pot()=FlowerpotData(UUID.randomUUID().toString(),PotTransform(
        PotVector(0.125f,-0.2f,0.25f),PotRotation(0f,0f,0.6f,0.8f),PotVector(0.7f,0.8f,0.9f)))
    @Test fun completeTransformsAndIdsRoundTrip() {
        val original=listOf(pot(),pot())
        assertEquals(original,LayoutCodec().decode(LayoutCodec().encode(original)))
    }
    @Test fun missingAndSavedEmptyRemainDistinct() {
        val dir=Files.createTempDirectory("garden-layout-test").toFile()
        try {
            val repo=FileLayoutRepository(File(dir,"layout"))
            assertNull(repo.load()); repo.save(emptyList()); assertEquals(emptyList<FlowerpotData>(),repo.load())
        } finally { dir.deleteRecursively() }
    }
    @Test fun repositoryReopenRestoresIdsAndIndependentTransforms() {
        val dir=Files.createTempDirectory("garden-layout-test").toFile()
        try {
            val file=File(dir,"layout"); val original=listOf(pot(),pot())
            FileLayoutRepository(file).save(original)
            assertEquals(original,FileLayoutRepository(file).load())
            val moved=original.mapIndexed { i,p -> if(i==0) p.copy(transform=p.transform.copy(position=PotVector(-0.1f,0f,0f))) else p }
            FileLayoutRepository(file).save(moved)
            assertEquals(moved,FileLayoutRepository(file).load())
        } finally { dir.deleteRecursively() }
    }
    @Test fun corruptAndFutureFilesAreRejectedAndNeverOverwrittenOnLoad() {
        val dir=Files.createTempDirectory("garden-layout-test").toFile()
        try {
            val file=File(dir,"layout"); val codec=LayoutCodec()
            for(text in listOf("garbage",codec.encode(listOf(pot())).replace("version=1","version=99"),
                codec.encode(listOf(pot())).replace("0.125","0.225"))) {
                file.writeText(text)
                assertTrue(runCatching { FileLayoutRepository(file).load() }.isFailure)
                assertEquals(text,file.readText())
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun invalidSavePreservesPreviousValidFile() {
        val dir=Files.createTempDirectory("garden-layout-test").toFile()
        try {
            val file=File(dir,"layout"); val repo=FileLayoutRepository(file); val original=listOf(pot())
            repo.save(original)
            assertTrue(runCatching { repo.save(listOf(pot().copy(transform=PotTransform(position=PotVector(Float.NaN,0f,0f))))) }.isFailure)
            assertEquals(original,repo.load())
        } finally { dir.deleteRecursively() }
    }
}
