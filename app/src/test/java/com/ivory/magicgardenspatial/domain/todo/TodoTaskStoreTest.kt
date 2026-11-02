package com.ivory.magicgardenspatial.domain.todo

import com.ivory.magicgardenspatial.data.repository.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.util.UUID

class TodoTaskStoreTest {
    private class Memory : TodoTaskRepository {
        var tasks = emptyList<TodoTask>()
        var saves = 0
        var fail = false
        override fun load() = TaskLoad(tasks)
        override fun save(tasks: List<TodoTask>) { if(fail) error("disk full"); this.tasks = tasks.toList(); saves++ }
        override fun restoreBackup(): TaskLoad = error("no backup")
    }
    private fun store(repo: TodoTaskRepository, clock: ()->Long = { 100L }, id: ()->String = { UUID.randomUUID().toString() }) =
        TodoTaskStore(repo, Dispatchers.Unconfined, clock, id)

    @Test fun crudCountsAndImmutableIdentity() = runBlocking {
        val repo=Memory(); val store=store(repo)
        assertEquals(TaskResult.NotReady, store.create("wait"))
        store.initialize()
        val one=(store.create("  First  ") as TaskResult.Success).task!!
        val two=(store.create("Second") as TaskResult.Success).task!!
        assertNotEquals(one.id,two.id)
        assertEquals("First",one.title); assertEquals(100L,one.createdAtMillis)
        store.editTitle(one.id,"Changed")
        store.toggleCompletion(one.id)
        assertEquals(one.copy(title="Changed",completed=true),store.state.value.tasks.find { it.id==one.id })
        assertEquals(2,store.state.value.totalCount)
        assertEquals(1,store.state.value.completedCount); assertEquals(1,store.state.value.incompleteCount)
        store.toggleCompletion(one.id)
        assertEquals(0,store.state.value.completedCount)
        store.delete(two.id); store.delete(one.id)
        assertEquals(0,store.state.value.totalCount)
        assertTrue(repo.tasks.isEmpty())
    }

    @Test fun orderingIsOldestFirstWithIdTieBreakAndStableOnEdit() = runBlocking {
        val repo=Memory(); var timestamp=200L
        val ids=ArrayDeque(listOf("00000000-0000-0000-0000-000000000002","00000000-0000-0000-0000-000000000001","00000000-0000-0000-0000-000000000003"))
        val store=store(repo,{ timestamp },{ ids.removeFirst() }); store.initialize()
        val first=(store.create("first") as TaskResult.Success).task!!
        val second=(store.create("second") as TaskResult.Success).task!!
        timestamp=100L
        val third=(store.create("third") as TaskResult.Success).task!!
        assertEquals(listOf(third.id,second.id,first.id),store.state.value.tasks.map { it.id })
        store.editTitle(second.id,"last alphabetically"); store.toggleCompletion(third.id)
        assertEquals(listOf(third.id,second.id,first.id),store.state.value.tasks.map { it.id })
    }

    @Test fun invalidTitlesAndMissingIdsNeverWrite() = runBlocking {
        val repo=Memory(); val store=store(repo); store.initialize()
        for(title in listOf("", " \t\n", "x".repeat(201))) assertTrue(store.create(title) is TaskResult.InvalidInput)
        val task=(store.create("valid") as TaskResult.Success).task!!
        val writes=repo.saves
        assertTrue(store.editTitle(task.id," ") is TaskResult.InvalidInput)
        assertEquals(TaskResult.MissingId,store.editTitle("missing","changed"))
        assertEquals(TaskResult.MissingId,store.toggleCompletion(""))
        assertEquals(TaskResult.MissingId,store.delete("missing"))
        assertEquals(writes,repo.saves); assertEquals(task,store.state.value.tasks.single())
    }

    @Test fun rejectsDuplicateIdsAndNegativeTimestamp() = runBlocking {
        val repo=Memory(); val id=UUID.randomUUID().toString()
        val store=store(repo,id={id}); store.initialize(); store.create("one")
        assertTrue(store.create("two") is TaskResult.InvalidInput)
        val invalid=store(Memory(),{-1}); invalid.initialize()
        assertTrue(invalid.create("one") is TaskResult.InvalidInput)
        assertEquals(1,repo.tasks.size)
    }

    @Test fun failedSaveKeepsLastDurableSnapshotAndRetrySucceeds() = runBlocking {
        val repo=Memory(); val store=store(repo); store.initialize(); store.create("one")
        val before=store.state.value.tasks
        repo.fail=true
        assertTrue(store.create("two") is TaskResult.StorageError)
        assertEquals(before,store.state.value.tasks); assertEquals(before,repo.tasks)
        repo.fail=false; store.create("two")
        assertEquals(2,store.state.value.totalCount); assertNull(store.state.value.error)
    }

    @Test fun initializeIsIdempotentAndSnapshotsCannotBeMutated() = runBlocking {
        val repo=Memory(); val store=store(repo); store.initialize(); store.create("one")
        val old=store.state.value.tasks
        store.initialize(); store.create("two")
        assertEquals(1,old.size)
        assertTrue(runCatching { (old as MutableList).clear() }.isFailure)
        assertEquals(2,store.state.value.totalCount)
    }

    @Test fun concurrentCommandsDoNotLoseUpdates() = runBlocking {
        val store=TodoTaskStore(Memory()); store.initialize()
        coroutineScope { (1..40).map { async(Dispatchers.Default) { store.create("Task $it") } }.awaitAll() }
        assertEquals(40,store.state.value.totalCount)
        assertEquals(40,store.state.value.tasks.map { it.id }.toSet().size)
    }

    @Test fun cancellationDuringAcceptedWriteStillPublishesDurableState() = runBlocking {
        val entered=java.util.concurrent.CountDownLatch(1)
        val finish=java.util.concurrent.CountDownLatch(1)
        val memory=Memory()
        val repository=object : TodoTaskRepository {
            override fun load()=memory.load()
            override fun restoreBackup()=memory.restoreBackup()
            override fun save(tasks: List<TodoTask>) {
                entered.countDown()
                check(finish.await(5,java.util.concurrent.TimeUnit.SECONDS))
                memory.save(tasks)
            }
        }
        val store=TodoTaskStore(repository); store.initialize()
        val job=launch(Dispatchers.Default) { store.create("durable") }
        try {
            assertTrue(withContext(Dispatchers.IO) { entered.await(5,java.util.concurrent.TimeUnit.SECONDS) })
            job.cancel()
        } finally { finish.countDown() }
        job.join()
        assertEquals(memory.tasks,store.state.value.tasks)
        assertEquals(1,store.state.value.totalCount)
        assertNull(store.state.value.error)
    }

    @Test fun restartPersistsCrudAndSavedEmptyRemainsEmpty() = runBlocking {
        val dir=Files.createTempDirectory("tasks-restart").toFile()
        try {
            val file=dir.resolve("tasks")
            val first=store(FileTodoTaskRepository(file)); first.initialize()
            val task=(first.create("task") as TaskResult.Success).task!!
            first.editTitle(task.id,"edited"); first.toggleCompletion(task.id)
            val second=store(FileTodoTaskRepository(file)); second.initialize()
            assertEquals(first.state.value,second.state.value)
            second.delete(task.id)
            val third=store(FileTodoTaskRepository(file)); third.initialize()
            assertEquals(0,third.state.value.totalCount); assertEquals(TaskStatus.Ready,third.state.value.status)
        } finally { dir.deleteRecursively() }
    }

    @Test fun corruptedDataRequiresExplicitRecoveryAndPreservesDamagedBytes() = runBlocking {
        val dir=Files.createTempDirectory("tasks-recovery").toFile()
        try {
            val file=dir.resolve("tasks"); val first=store(FileTodoTaskRepository(file)); first.initialize()
            first.create("retained in backup"); val previous=first.state.value.tasks
            first.create("newer version"); file.writeText("damaged")
            val second=store(FileTodoTaskRepository(file)); second.initialize()
            assertEquals(TaskStatus.RecoveryRequired,second.state.value.status)
            assertEquals(previous,second.state.value.tasks)
            assertEquals(TaskResult.NotReady,second.create("blocked")); assertEquals("damaged",file.readText())
            second.restoreBackup()
            assertEquals(TaskStatus.Ready,second.state.value.status)
            assertEquals("damaged",dir.listFiles()!!.single { it.name.contains(".damaged-") }.readText())
            assertEquals(previous,FileTodoTaskRepository(file).load().tasks)
        } finally { dir.deleteRecursively() }
    }

    @Test fun unrecoverableCorruptionBlocksEditsAndReloadCanRecoverExternalRepair() = runBlocking {
        val dir=Files.createTempDirectory("tasks-unrecoverable").toFile()
        try {
            val file=dir.resolve("tasks").apply { writeText("corrupt") }
            val store=store(FileTodoTaskRepository(file)); store.initialize()
            assertEquals(TaskStatus.Error,store.state.value.status)
            assertEquals(TaskResult.NotReady,store.delete("anything")); assertEquals("corrupt",file.readText())
            file.writeBytes(TodoTaskCodec().encode(emptyList()))
            store.reload(); assertEquals(TaskStatus.Ready,store.state.value.status)
            assertTrue(store.create("recovered") is TaskResult.Success)
        } finally { dir.deleteRecursively() }
    }
}
