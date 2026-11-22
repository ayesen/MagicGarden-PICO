package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.data.repository.OnboardingCodec
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.onboarding.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.ui.onboarding.GuideAction
import com.ivory.magicgardenspatial.ui.onboarding.GuideCopy
import com.ivory.magicgardenspatial.ui.onboarding.GuideSpace
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/** 5B QA round 2: finished tasks leave the list (never the file), and the post-Ivy guide card. */
class QaRound2Test {
    private class Memory : TodoTaskRepository {
        var tasks = emptyList<TodoTask>()
        override fun load() = TaskLoad(tasks)
        override fun restoreBackup() = load()
        override fun save(tasks: List<TodoTask>) { this.tasks = tasks }
    }

    @Test fun finishedTasksLeaveTheListButStayInTheFileAndNeverNourishTwice() = runBlocking {
        val repo = Memory(); val rewards = ProductivityRewards()
        val store = TodoTaskStore(repo, Dispatchers.Unconfined, rewards = rewards); store.initialize()
        val ui = TodoPanelController(store)
        ui.draft("One"); ui.submit(); ui.draft("Two"); ui.submit()
        val (one, two) = store.state.value.tasks
        assertEquals("2 tasks left", TodoList.leftLabel(store.state.value.incompleteCount))

        val ticking = launch(Dispatchers.Unconfined) { ui.toggle(one.id) }
        // While the strike-through plays the row is still listed.
        assertEquals(setOf(one.id), ui.lingering.value)
        assertEquals(listOf(one.id, two.id), TodoList.visible(store.state.value.tasks, ui.lingering.value).map { it.id })
        assertEquals("1 task left", TodoList.leftLabel(store.state.value.incompleteCount))
        ticking.join()
        // Then it leaves the list ...
        assertTrue(ui.lingering.value.isEmpty())
        assertEquals(listOf(two.id), TodoList.visible(store.state.value.tasks, ui.lingering.value).map { it.id })
        // ... but not the store or the file: nothing was deleted.
        assertEquals(2, store.state.value.totalCount); assertEquals(2, repo.tasks.size)
        assertTrue(repo.tasks.first { it.id == one.id }.completed)
        // The rewarded ID keeps deduplicating: un-ticking and ticking again adds no nourishment.
        val energy = rewards.state.value.bottle!!.energy; val awaiting = rewards.state.value.bottle!!.awaitingRewardClaim
        store.toggleCompletion(one.id); store.toggleCompletion(one.id)
        assertEquals(energy, rewards.state.value.bottle!!.energy); assertEquals(awaiting, rewards.state.value.bottle!!.awaitingRewardClaim)

        // A panel that goes away mid-animation leaves nothing lingering.
        val cancelled = launch(Dispatchers.Unconfined) { ui.toggle(two.id) }
        assertEquals(setOf(two.id), ui.lingering.value); cancelled.cancelAndJoin()
        assertTrue(ui.lingering.value.isEmpty())
        assertTrue(TodoList.visible(store.state.value.tasks, ui.lingering.value).isEmpty())
        assertEquals("0 tasks left", TodoList.leftLabel(0))
    }

    @Test fun tasksFinishedInOlderSavesAreHiddenNotRemoved() = runBlocking {
        val repo = Memory().apply { tasks = listOf(
            TodoTask("11111111-1111-1111-1111-111111111111", "Old done", true, 1),
            TodoTask("22222222-2222-2222-2222-222222222222", "Still open", false, 2)) }
        val store = TodoTaskStore(repo, Dispatchers.Unconfined); store.initialize()
        val before = repo.tasks
        assertEquals(listOf("Still open"), TodoList.visible(store.state.value.tasks, emptySet()).map { it.title })
        assertEquals("1 task left", TodoList.leftLabel(store.state.value.incompleteCount))
        assertEquals(before, repo.tasks); assertEquals(2, store.state.value.totalCount)
        // Un-ticking inside the window keeps the row.
        val open = store.state.value.tasks.last()
        assertEquals(listOf(open.id), TodoList.visible(listOf(open.copy(completed = false)), setOf(open.id)).map { it.id })
        assertTrue(TodoList.FADE_MS < TodoList.LINGER_MS)
    }

    private val fresh = OnboardingFlags.Fresh.copy(welcomeSeen = true, todoSeedPlanted = true)
    private fun facts(ivy: Boolean, tutorial: Boolean = true) = OnboardingFacts(tutorial, false, 3, 0, false, ivyUnlocked = ivy)

    @Test fun ivyRewardSendsAGuidedPlayerIntoTheGardenOnce() {
        val finished = fresh.copy(pomodoroIntroSeen = true, finished = OnboardingFinish.Completed)
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(finished, facts(ivy = false)))
        assertEquals(OnboardingStep.DrawIvy, OnboardingProjection.step(finished, facts(ivy = true)))
        // Also when the tour was never closed with Done.
        assertEquals(OnboardingStep.DrawIvy, OnboardingProjection.step(fresh.copy(pomodoroIntroSeen = true), facts(ivy = true)))
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(finished.copy(ivyIntroSeen = true), facts(ivy = true)))
        // Never after a skip, for an existing player, or with unreadable state.
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(fresh.copy(finished = OnboardingFinish.Skipped), facts(ivy = true)))
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(OnboardingFlags.Legacy, facts(ivy = true)))
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(null, facts(ivy = true)))
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(finished, facts(ivy = true).copy(progressionAvailable = false)))

        val shared = GuideCopy.card(OnboardingStep.DrawIvy, GuideSpace.Shared)!!
        assertEquals(GuideAction.None, shared.action); assertTrue(shared.body.contains("Enter Garden"))
        val full = GuideCopy.card(OnboardingStep.DrawIvy, GuideSpace.Full)!!
        assertEquals(GuideAction.GotIt, full.action); assertFalse(full.body.contains("Enter Garden"))
        // MVP B1: the card that sends the player into the garden says the app will ask for spatial access.
        assertTrue(shared.body.contains("spatial access"))
        for (card in listOf(shared, full)) {
            assertTrue(card.body.startsWith("Draw magic vines"))
            assertTrue(card.title.length <= GuideCopy.MAX_TITLE && card.body.length <= GuideCopy.MAX_BODY)
        }
    }

    @Test fun guideFileGainsOneOptionalFieldAndOlderFilesStillLoad() {
        // Without the new flag the bytes are the first v1 layout: six fields.
        val old = String(OnboardingCodec.encode(OnboardingFlags.Fresh))
        assertFalse(old.contains("ivyIntroSeen")); assertEquals(9, old.split('\n').size)
        assertEquals(OnboardingFlags.Fresh, OnboardingCodec.decode(old.toByteArray()))
        for (origin in OnboardingOrigin.entries) for (finish in OnboardingFinish.entries) for (bits in 0 until 32) {
            val flags = OnboardingFlags(origin, bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, finish, bits and 16 != 0)
            assertEquals(flags, OnboardingCodec.decode(OnboardingCodec.encode(flags)))
        }
        val seen = String(OnboardingCodec.encode(OnboardingFlags.Fresh.copy(ivyIntroSeen = true)))
        assertTrue(seen.contains("ivyIntroSeen=true\n"))
        for (bad in listOf(seen.replace("ivyIntroSeen=true", "ivyIntroSeen=false"), seen.replace("ivyIntroSeen", "other"),
            seen.replace("ivyIntroSeen=true\n", ""), old.replace("sha256=", "ivyIntroSeen=true\nsha256=")))
            assertThrows(IllegalArgumentException::class.java) { OnboardingCodec.decode(bad.toByteArray()) }
    }
}
