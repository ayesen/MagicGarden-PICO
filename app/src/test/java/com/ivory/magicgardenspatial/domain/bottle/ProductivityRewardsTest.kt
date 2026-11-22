package com.ivory.magicgardenspatial.domain.bottle

import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ProductivityRewardsTest {
    private fun ledger(): ProductivityRewards {
        val rewards=ProductivityRewards(PlantRewardConfiguration(listOf(
            PlantRewardStage("event_test_capacity",5,listOf(PlantReward.UpgradeMagicIvyCapacity(3))))))
        fun charge(id: String) { rewards.accept(ProductivityRewardEvent.SessionEnded(id,SessionType.Focus,EndReason.Completed)) }
        rewards.accept(ProductivityRewardEvent.TaskCompleted("setup-1")); rewards.claimReward(PlantRewardConfiguration.PomodoroStageId)
        charge("setup-2a"); charge("setup-2b"); rewards.claimReward(PlantRewardConfiguration.IvyStageId)
        return rewards
    }
    private class TimerMemory : TimerRepository {
        var value: TimerSnapshot? = null
        var fail = false
        override fun load() = value
        override fun save(snapshot: TimerSnapshot) { if (fail) error("disk full"); value = snapshot }
    }
    private class Tasks : TodoTaskRepository {
        var tasks = emptyList<TodoTask>()
        var fail = false
        override fun load() = TaskLoad(tasks)
        override fun save(tasks: List<TodoTask>) { if (fail) error("disk full"); this.tasks = tasks }
        override fun restoreBackup() = load()
    }

    @Test fun uniqueEventsAndCrossSpaceReferencesShareOneState() {
        val shared = ledger()
        val sharedSpace = shared
        val fullSpace = shared
        val event = ProductivityRewardEvent.TaskCompleted("one")
        assertTrue(sharedSpace.accept(event))
        assertFalse(fullSpace.accept(event))
        val stopped = ProductivityRewardEvent.SessionEnded("session", SessionType.Focus, EndReason.Stopped)
        assertTrue(fullSpace.accept(stopped))
        assertFalse(sharedSpace.accept(stopped.copy(reason = EndReason.Completed)))
        assertEquals(2, sharedSpace.state.value.bottle!!.energy)
        assertSame(sharedSpace.state, fullSpace.state)
        assertEquals(setOf("setup-1","one"), shared.rewardedTaskIds())
        assertFalse(shared.accept(ProductivityRewardEvent.TaskCompleted(" ")))
    }

    @Test fun fullBottleNeverAdvancesAndEventsAreConsumed() {
        val shared = ProductivityRewards()
        repeat(10) { shared.accept(ProductivityRewardEvent.TaskCompleted("task-$it")) }
        assertEquals(1, shared.state.value.bottle!!.rewardStage)
        assertEquals(1, shared.state.value.bottle!!.energy)
        assertTrue(shared.state.value.bottle!!.awaitingRewardClaim)
        assertEquals(10, shared.rewardedTaskIds().size)
    }

    @Test fun concurrentDuplicateDeliveryIsAtomic() = runBlocking {
        val shared = ledger()
        coroutineScope { repeat(100) { launch(Dispatchers.Default) { shared.accept(ProductivityRewardEvent.TaskCompleted("one")) } } }
        assertEquals(1, shared.state.value.bottle!!.energy)
    }

    @Test fun sharedAndFullSpaceControllersDeduplicateAgainstSameStore() = runBlocking {
        val shared = ledger()
        val store = TodoTaskStore(Tasks(), Dispatchers.Unconfined, rewards = shared)
        store.initialize()
        val sharedUi = com.ivory.magicgardenspatial.ui.todo.TodoPanelController(store)
        val roomUi = com.ivory.magicgardenspatial.ui.todo.TodoPanelController(store)
        sharedUi.draft("Across spaces"); sharedUi.submit()
        val id = store.state.value.tasks.single().id
        sharedUi.toggle(id)
        roomUi.toggle(id)
        roomUi.toggle(id)
        assertEquals(1, shared.state.value.bottle!!.energy)
        assertTrue(sharedUi.store.state.value.tasks.single().completed)
        assertSame(sharedUi.store, roomUi.store)
    }

    @Test fun durableTaskCompletionOnlyOnceThroughBothInterfaces() = runBlocking {
        val shared = ledger(); val repo = Tasks()
        val store = TodoTaskStore(repo, Dispatchers.Unconfined, rewards = shared)
        store.initialize()
        val id = (store.create("Task") as TaskResult.Success).task!!.id
        repo.fail = true
        assertTrue(store.toggleCompletion(id) is TaskResult.StorageError)
        assertEquals(0, shared.state.value.bottle!!.energy)
        repo.fail = false
        store.toggleCompletion(id)
        store.toggleCompletion(id)
        store.toggleCompletion(id)
        store.editTitle(id, "Renamed")
        store.reload(); store.delete(id)
        assertEquals(1, shared.state.value.bottle!!.energy)
        assertEquals(setOf("setup-1",id), shared.rewardedTaskIds())
    }

    @Test fun loadedCompletedTasksAndUnrelatedCommandsDoNotAward() = runBlocking {
        val repo = Tasks(); val shared = ledger()
        val store = TodoTaskStore(repo, Dispatchers.Unconfined, rewards = shared)
        store.initialize()
        val id = (store.create("Task") as TaskResult.Success).task!!.id
        repo.tasks = repo.tasks.map { it.copy(completed = true) }
        store.reload(); store.editTitle(id, "Still complete"); store.delete(id)
        assertEquals(0, shared.state.value.bottle!!.energy)
    }

    @Test fun focusAndBothRestTypesAwardOnStopOrNaturalCompletionOnlyOnce() {
        for (type in SessionType.entries) for (natural in listOf(false, true)) {
            val shared = ledger(); var now = 0L
            val session = PomodoroSession(TimerMemory(), MonotonicClock { now }, PomodoroConfig.TenSecondTest, shared)
            session.stop(); assertEquals(0, shared.state.value.bottle!!.energy)
            session.select(type); session.start(); session.start()
            if (natural) { now = type.durationMillis; session.snapshot() } else session.stop()
            repeat(4) { session.snapshot(); session.stop() }
            assertEquals("$type natural=$natural", 1, shared.state.value.bottle!!.energy)
        }
    }

    @Test fun boundaryStopAndRestartWhileCompletedDoNotLoseOrDuplicateCompletion() {
        val shared = ledger(); var now = 0L
        val session = PomodoroSession(TimerMemory(), MonotonicClock { now }, PomodoroConfig.TenSecondTest, shared)
        session.select(SessionType.Focus); session.start()
        now = 10_000L
        session.stop(); session.stop()
        assertEquals(1, shared.state.value.bottle!!.energy)
        session.start(); now += 10_000L
        session.start() // Settles the old completion before starting the next run.
        assertEquals(2, shared.state.value.bottle!!.energy)
        session.stop()
        assertEquals(3, shared.state.value.bottle!!.energy)
    }

    @Test fun pauseResumeKeepsIdentityAndResetDoesNotReward() {
        val shared = ledger()
        val session = PomodoroSession(TimerMemory(), MonotonicClock { 0L }, rewards = shared)
        session.select(SessionType.Focus); session.start(); session.pause(); session.resume(); session.stop()
        assertEquals(1, shared.state.value.bottle!!.energy)
        session.start(); session.reset(); session.back()
        assertEquals(1, shared.state.value.bottle!!.energy)
        session.select(SessionType.ShortBreak); session.start(); session.pause(); session.stop()
        assertEquals(2, shared.state.value.bottle!!.energy)
    }

    @Test fun failedStopWriteRewardsOnlyAfterSuccessfulRetry() {
        val shared = ledger(); val repo = TimerMemory()
        val session = PomodoroSession(repo, MonotonicClock { 0L }, rewards = shared)
        session.select(SessionType.Focus); session.start()
        repo.fail = true
        assertThrows(IllegalStateException::class.java) { session.stop() }
        assertEquals(0, shared.state.value.bottle!!.energy)
        repo.fail = false
        session.snapshot(); session.stop()
        assertEquals(1, shared.state.value.bottle!!.energy)
    }

    /** QA round 2 (P1-B): a restored unfinished session is discarded and can never nourish. */
    @Test fun restoredCompletedDoesNotReplayAndRestoredUnfinishedSessionNeverNourishes() {
        val shared = ledger(); val repo = TimerMemory()
        repo.value = TimerSnapshot(TimerPhase.Completed, 10_000L, 0L)
        val completed = PomodoroSession(repo, MonotonicClock { 0L }, rewards = shared)
        completed.snapshot(); completed.stop()
        assertEquals(0, shared.state.value.bottle!!.energy)
        repo.value = TimerSnapshot(TimerPhase.Running, 10_000L, 5_000L)
        val discarded = PomodoroSession(repo, MonotonicClock { 0L }, rewards = shared)
        assertEquals(TimerPhase.Idle, discarded.snapshot().phase)
        discarded.stop(); discarded.stop()
        assertEquals(0, shared.state.value.bottle!!.energy)
    }
}
