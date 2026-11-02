package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.todo.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class TodoTaskRepositoryTest {
    private fun task(title: String="task") = TodoTask(UUID.randomUUID().toString(),title,false,123L)
    private fun rejects(block: ()->Unit) { assertTrue(runCatching(block).isFailure) }

    @Test fun firstSaveAlreadyHasRecoverableBackup() {
        val dir=Files.createTempDirectory("tasks-first-backup").toFile()
        try {
            val file=dir.resolve("tasks"); val repo=FileTodoTaskRepository(file); val tasks=listOf(task())
            repo.save(tasks); file.writeText("damaged first revision")
            assertEquals(TaskLoad(tasks.sortedWith(TodoTasks.ordering),true),repo.load())
            assertEquals(tasks,repo.restoreBackup().tasks)
        } finally { dir.deleteRecursively() }
    }

    @Test fun unicodeAndEscapedTitlesRoundTripDeterministically() {
        val codec=TodoTaskCodec()
        val tasks=listOf(task("树 🌱\nsecond\tline = \\"),task("other").copy(completed=true))
        val encoded=codec.encode(tasks)
        assertEquals(tasks.sortedWith(TodoTasks.ordering),codec.decode(encoded))
        assertArrayEquals(encoded,codec.encode(tasks.reversed()))
        assertEquals(emptyList<TodoTask>(),codec.decode(codec.encode(emptyList())))
    }

    @Test fun checksumFutureFormatTruncationAndDuplicateIdsAreRejected() {
        val codec=TodoTaskCodec(); val item=task(); val bytes=codec.encode(listOf(item))
        rejects { codec.decode(bytes.toString(Charsets.UTF_8).replace("sha256=","sha256=f").toByteArray()) }
        rejects { codec.decode(bytes.copyOf(bytes.size-3)) }
        rejects { codec.decode(bytes.toString(Charsets.UTF_8).replace("tasks-v1","tasks-v2").toByteArray()) }
        rejects { codec.encode(listOf(item,item)) }
        rejects { codec.encode(listOf(item.copy(id="invalid"))) }
        rejects { codec.encode(listOf(item.copy(title=" "))) }
        rejects { codec.encode(listOf(item.copy(createdAtMillis=-1))) }
        rejects { codec.decode(ByteArray(TodoTaskCodec.MAX_BYTES+1)) }
    }

    @Test fun savesAreIndependentAndBackupRetainsPreviousValidRevision() {
        val dir=Files.createTempDirectory("tasks-independent").toFile()
        try {
            val plant=dir.resolve("todo-tree-v1.properties").apply { writeText("plant bytes") }
            val timer=dir.resolve("pomodoro-timer-v1.txt").apply { writeText("timer bytes") }
            val file=dir.resolve("tasks"); val repo=FileTodoTaskRepository(file)
            assertEquals(TaskLoad(emptyList()),repo.load())
            val first=listOf(task()); repo.save(first); repo.save(emptyList())
            assertEquals(first,TodoTaskCodec().decode(dir.resolve("tasks.bak").readBytes()))
            assertEquals("plant bytes",plant.readText()); assertEquals("timer bytes",timer.readText())
            assertFalse(dir.resolve("tasks.tmp").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun missingPrimaryWithBackupRequiresRecoveryAndBothCorruptPreservesEverything() {
        val dir=Files.createTempDirectory("tasks-backup").toFile()
        try {
            val file=dir.resolve("tasks"); val repo=FileTodoTaskRepository(file); val tasks=listOf(task())
            repo.save(tasks); repo.save(tasks); file.delete()
            assertTrue(repo.load().recoveryRequired); rejects { repo.save(emptyList()) }
            assertEquals(tasks,repo.restoreBackup().tasks)
            file.writeText("bad primary"); dir.resolve("tasks.bak").writeText("bad backup")
            rejects { repo.load() }; rejects { repo.save(emptyList()) }; rejects { repo.restoreBackup() }
            assertEquals("bad primary",file.readText()); assertEquals("bad backup",dir.resolve("tasks.bak").readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun invalidWriteNeverChangesPrimaryOrBackup() {
        val dir=Files.createTempDirectory("tasks-invalid").toFile()
        try {
            val file=dir.resolve("tasks"); val repo=FileTodoTaskRepository(file)
            repo.save(listOf(task())); repo.save(listOf(task()))
            val primary=file.readBytes(); val backup=dir.resolve("tasks.bak").readBytes()
            rejects { repo.save(listOf(task(""))) }
            assertArrayEquals(primary,file.readBytes()); assertArrayEquals(backup,dir.resolve("tasks.bak").readBytes())
        } finally { dir.deleteRecursively() }
    }
}
