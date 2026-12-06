package com.ivory.magicgardenspatial.domain.onboarding

import com.ivory.magicgardenspatial.data.repository.FileOnboardingRepository
import com.ivory.magicgardenspatial.data.repository.FileTodoTaskRepository
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.TaskStatus
import com.ivory.magicgardenspatial.domain.todo.TodoTask
import com.ivory.magicgardenspatial.domain.todo.TodoTaskState
import com.ivory.magicgardenspatial.domain.todo.TodoTaskStore
import com.ivory.magicgardenspatial.ui.magictree.NourishmentController
import com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState
import com.ivory.magicgardenspatial.ui.onboarding.GuideAction
import com.ivory.magicgardenspatial.ui.onboarding.GuideCopy
import com.ivory.magicgardenspatial.ui.onboarding.GuideSpace
import com.ivory.magicgardenspatial.ui.reward.RewardCopy
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** 5B revision: the stage-0 To-Do Tree gift and the reveal-after-Confirm hold. */
class RewardDeliveryTest {
    private fun temp(block: (File) -> Unit) {
        val root = Files.createTempDirectory("delivery").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }
    private class Profile(root: File, legacy: Boolean = false, tasks: List<TodoTask> = emptyList(), var failSaves: Boolean = false) {
        val rewards = ProductivityRewards()
        private val file = FileOnboardingRepository(File(root, FileOnboardingRepository.NAME))
        val repository = object : OnboardingRepository {
            override fun load() = file.load()
            override fun save(flags: OnboardingFlags) { if (failSaves) throw java.io.IOException("disk full"); file.save(flags) }
        }
        val onboarding = OnboardingStore(repository, io = Dispatchers.Unconfined) { legacy }
        val tasks = TodoTaskStore(FileTodoTaskRepository(File(root, "todo-tasks-v1.txt")), io = Dispatchers.Unconfined, rewards = rewards, initialTasks = tasks)
        var clock = 1_000L
        val delivery = RewardDelivery(rewards, onboarding, this.tasks) { clock }
        val controller = NourishmentController(rewards, Dispatchers.Unconfined)
        init { RewardDelivery.bind(rewards, delivery) }
        fun close() = RewardDelivery.unbind(rewards)
    }
    private val empty = TodoTaskState(emptyList(), TaskStatus.Ready)
    private val fresh = ProductivityRewards().state.value

    @Test fun giftWaitsOnlyForAnUntouchedFreshProfile() {
        fun pending(flags: OnboardingFlags?, state: PlantProgressionState = fresh, available: Boolean = true, tasks: TodoTaskState = empty) =
            TodoTreeGift.pending(flags, state, available, tasks)
        assertTrue(pending(OnboardingFlags.Fresh))
        assertTrue(pending(OnboardingFlags.Fresh.copy(welcomeSeen = true)))
        // Skipping the tour keeps the gift on the Magic Tree.
        assertTrue(pending(OnboardingFlags.Fresh.copy(finished = OnboardingFinish.Skipped)))
        // Hidden while the task list is still loading (a fresh profile was classified with no tasks).
        assertTrue(pending(OnboardingFlags.Fresh, tasks = TodoTaskState()))
        // Everything else fails open: the tree is visible and there is no gift.
        assertFalse(pending(OnboardingFlags.Legacy))
        assertFalse(pending(null))
        assertFalse(pending(OnboardingFlags.Fresh.copy(todoSeedPlanted = true)))
        assertFalse(pending(OnboardingFlags.Fresh, available = false))
        assertFalse(pending(OnboardingFlags.Fresh, tasks = TodoTaskState(listOf(TodoTask("a", "Task", false, 1L)), TaskStatus.Ready)))
        assertFalse(pending(OnboardingFlags.Fresh, tasks = TodoTaskState(status = TaskStatus.Error)))
        assertFalse(pending(OnboardingFlags.Fresh, tasks = TodoTaskState(status = TaskStatus.RecoveryRequired)))
        val claimed = ProductivityRewards().apply {
            accept(ProductivityRewardEvent.TaskCompleted("t")); claimReward(state.value.currentStage!!.id) }.state.value
        assertFalse(pending(OnboardingFlags.Fresh, claimed))
        assertEquals("initial_todo_tree_seed", TodoTreeGift.stageId)
    }

    @Test fun giftClaimIsDurableBeforeAnythingIsShownAndNeverTouchesTheLedger() = temp { root ->
        val p = Profile(root, failSaves = false)
        try {
            assertTrue(p.delivery.giftPendingNow())
            assertTrue(PlantTypes.ToDoTree in p.rewards.state.value.unlockedPlants) // owned by the ledger from the start
            val before = p.rewards.state.value
            // A failed save changes nothing and can be retried.
            p.failSaves = true
            assertEquals(PlantRewardClaimResult.StorageUnavailable, runBlocking { p.controller.claim(TodoTreeGift.stageId) })
            assertTrue(p.delivery.giftPendingNow())
            assertTrue(p.delivery.state.value.notices.isEmpty()); assertTrue(p.delivery.state.value.withheld.isEmpty())
            assertNotNull(p.delivery.state.value.giftError)
            assertFalse(p.onboarding.state.value!!.todoSeedPlanted)
            p.failSaves = false
            val result = runBlocking { p.controller.claim(TodoTreeGift.stageId) }
            assertEquals(PlantRewardClaimResult.Granted(TodoTreeGift.stageId, emptyList()), result)
            assertFalse(p.delivery.giftPendingNow())
            assertTrue(FileOnboardingRepository(File(root, FileOnboardingRepository.NAME)).load()!!.todoSeedPlanted)
            val notice = p.delivery.state.value.notices.single()
            assertEquals(RewardItem.TodoTree, notice.item)
            assertEquals(1_000L + NourishmentController.POPUP_DELAY_MS, notice.readyAtMs)
            assertEquals(setOf(PlantTypes.ToDoTree), p.delivery.state.value.withheld)
            assertNull(p.delivery.state.value.giftError)
            // The ledger is exactly as before: no stage claimed, no energy, same offer.
            val after = p.rewards.state.value
            assertEquals(before.claimedStageIds, after.claimedStageIds); assertEquals(before.bottle, after.bottle)
            assertEquals(before.currentStage?.id, after.currentStage?.id); assertEquals(before.unlockedPlants, after.unlockedPlants)
            // A repeat claim is refused and creates no second popup.
            assertEquals(PlantRewardClaimResult.StorageUnavailable, runBlocking { p.controller.claim(TodoTreeGift.stageId) })
            assertEquals(1, p.delivery.state.value.notices.size)
            p.delivery.confirm(notice.id)
            assertTrue(p.delivery.state.value.withheld.isEmpty()); assertFalse(p.delivery.state.value.busy)
        } finally { p.close() }
        // App closed before Confirm: a new process has no popup, withholds nothing and has no gift.
        val restarted = Profile(root)
        try {
            assertFalse(restarted.delivery.giftPendingNow())
            assertTrue(restarted.delivery.state.value.notices.isEmpty()); assertTrue(restarted.delivery.state.value.withheld.isEmpty())
        } finally { restarted.close() }
    }

    @Test fun existingPlayersNeverSeeTheGift() = temp { root ->
        val legacy = Profile(root, legacy = true)
        try {
            assertFalse(legacy.delivery.giftPendingNow())
            assertEquals(PlantRewardClaimResult.StorageUnavailable, runBlocking { legacy.controller.claim(TodoTreeGift.stageId) })
            assertTrue(legacy.delivery.state.value.notices.isEmpty())
            assertEquals(OnboardingFlags.Legacy, legacy.onboarding.state.value)
            val view = NourishmentUiState.from(legacy.rewards.state.value, null, giftPending = legacy.delivery.giftPendingNow())
            assertEquals("0/1", view.progress); assertFalse(view.gift); assertFalse(view.canClaim)
        } finally { legacy.close() }
    }

    @Test fun ledgerClaimsWithholdThePlantUntilConfirm() = temp { root ->
        val p = Profile(root, legacy = true)
        try {
            p.rewards.accept(ProductivityRewardEvent.TaskCompleted("task"))
            val stage = p.rewards.state.value.currentStage!!.id
            assertTrue(runBlocking { p.controller.claim(stage) } is PlantRewardClaimResult.Granted)
            // Owned in the ledger at once; only the scene waits for Confirm.
            assertTrue(PlantTypes.PomodoroPlant in p.rewards.state.value.unlockedPlants)
            val pomodoro = p.delivery.state.value.notices.single()
            assertEquals(RewardItem.PomodoroPlant, pomodoro.item); assertEquals(stage, pomodoro.stageId)
            assertEquals(setOf(PlantTypes.PomodoroPlant), p.delivery.state.value.withheld)
            // A duplicate claim grants nothing and adds no popup.
            assertEquals(PlantRewardClaimResult.AlreadyClaimed, runBlocking { p.controller.claim(stage) })
            assertEquals(1, p.delivery.state.value.notices.size)
            p.delivery.confirm(pomodoro.id)
            assertTrue(p.delivery.state.value.withheld.isEmpty())

            // A claim that is not full leaves no hold behind.
            val ivyStage = p.rewards.state.value.currentStage!!.id
            assertEquals(PlantRewardClaimResult.NotFull, runBlocking { p.controller.claim(ivyStage) })
            assertFalse(p.delivery.state.value.busy)

            p.rewards.accept(ProductivityRewardEvent.TaskCompleted("a")); p.rewards.accept(ProductivityRewardEvent.TaskCompleted("b"))
            assertTrue(runBlocking { p.controller.claim(ivyStage) } is PlantRewardClaimResult.Granted)
            val ivy = p.delivery.state.value.notices.single()
            assertEquals(RewardItem.MagicIvy, ivy.item); assertEquals(setOf(PlantTypes.MagicIvy), p.delivery.state.value.withheld)
            assertEquals(2, p.rewards.state.value.ivyCapacity)
            p.delivery.confirm(ivy.id)

            // Ivy capacity +1 (the JSON table's next stage): a popup, nothing withheld.
            p.delivery.finish(PlantRewardClaimResult.Granted("ivy_capacity_plus_one", listOf(PlantReward.AddMagicIvyCapacity(1))), 0)
            val capacity = p.delivery.state.value.notices.single()
            assertEquals(RewardItem.IvyCapacity, capacity.item); assertEquals(1, capacity.amount)
            assertTrue(p.delivery.state.value.withheld.isEmpty())
            assertEquals("Ivy capacity +1", RewardCopy.name(capacity))
        } finally { p.close() }
    }

    @Test fun aLedgerWithoutADeliveryClaimsExactlyAsBefore() {
        val rewards = ProductivityRewards()
        assertNull(RewardDelivery.of(rewards))
        val controller = NourishmentController(rewards, Dispatchers.Unconfined)
        assertEquals(PlantRewardClaimResult.StorageUnavailable, runBlocking { controller.claim(TodoTreeGift.stageId) })
        rewards.accept(ProductivityRewardEvent.TaskCompleted("task"))
        assertTrue(runBlocking { controller.claim(rewards.state.value.currentStage!!.id) } is PlantRewardClaimResult.Granted)
    }

    @Test fun magicTreeShowsTheGiftAsAFullClaimableSeed() {
        val view = NourishmentUiState.from(fresh, null, giftPending = true)
        assertEquals("1/1", view.progress); assertEquals("Seed Ready", view.status)
        assertEquals(TodoTreeGift.stageId, view.claimStageId); assertTrue(view.canClaim); assertTrue(view.gift)
        assertEquals("To-Do Tree", view.nextSeed); assertTrue(view.showReadyDot(false)); assertFalse(view.showReadyDot(true))
        assertEquals("Claiming…", NourishmentUiState.from(fresh, null, busy = true, giftPending = true).status)
        assertFalse(NourishmentUiState.from(fresh, null, busy = true, giftPending = true).canClaim)
        val failed = NourishmentUiState.from(fresh, null, giftPending = true, giftError = "The gift could not be saved. Try again.")
        assertTrue(failed.canClaim); assertTrue(failed.showReadyDot(false))
        // Unavailable progression never offers the gift.
        assertEquals("Progress unavailable", NourishmentUiState.from(fresh, "broken", giftPending = true).status)
        // Without the gift the ledger view is unchanged.
        assertEquals("0/1", NourishmentUiState.from(fresh, null).progress)
    }

    @Test fun guideClaimsTheGiftInsteadOfPlantingASeed() {
        val card = GuideCopy.card(OnboardingStep.GiftSeed, GuideSpace.Shared)!!
        assertEquals(GuideAction.Claim, card.action); assertNull(card.actionLabel)
        assertFalse(GuideAction.entries.any { it.name == "PlantSeed" })
        assertEquals(OnboardingStep.GiftSeed, OnboardingProjection.step(OnboardingFlags.Fresh.copy(welcomeSeen = true),
            OnboardingFacts(false, false, 0, 0, false)))
        // A restarted guide on a profile that already has its tree does not get stuck on the gift card.
        assertEquals(OnboardingStep.CompleteTask, OnboardingProjection.step(OnboardingFlags.Fresh.copy(welcomeSeen = true),
            OnboardingFacts(false, false, 1, 1, false, giftPending = false)))
    }

    @Test fun everyPopupFitsItsLayoutAndHasAnIcon() {
        for (item in RewardItem.entries) for (amount in listOf(0, 1, 9)) {
            val notice = RewardNotice(1, "stage", item, amount)
            assertTrue(RewardCopy.name(notice).length in 1..RewardCopy.MAX_NAME)
            assertTrue(RewardCopy.line(notice).length in 1..RewardCopy.MAX_LINE)
            assertTrue(RewardCopy.icon(item) != 0)
        }
        assertEquals("You received", RewardCopy.TITLE)
        // Every configured stage produces exactly one popup item.
        val config = PlantRewardConfiguration()
        assertEquals(listOf(RewardItem.PomodoroPlant, RewardItem.MagicIvy), config.stages.map { RewardNotice.item(it.rewards)!!.first })
        assertEquals(RewardItem.IvyCapacity to 1, RewardNotice.item(listOf(PlantReward.AddMagicIvyCapacity(1))))
        assertNull(RewardNotice.item(listOf(PlantReward.UnlockFeature(FeatureId("inventory")))))
    }
    @Test fun claimsThatAddGrassPatchesSayItAndMarkTheSlotOnceTheInventoryExists() = temp { root ->
        val grass = com.ivory.magicgardenspatial.domain.decor.DecorType.GrassPatch
        val patches = com.ivory.magicgardenspatial.domain.decor.GrassPatches
        val p = Profile(root)
        try {
            // The first gift is a meadow stage: its popup says so. The Inventory is there from the start, so its slot gets its dot.
            runBlocking { p.controller.claim(TodoTreeGift.stageId) }
            val gift = p.delivery.state.value.notices.single()
            assertEquals(RewardItem.TodoTree, gift.item); assertEquals(patches.PER_STAGE, gift.grass)
            assertEquals("+2 Flower Patches", RewardCopy.bonus(gift)); assertEquals(setOf(grass), gift.decor)
            assertEquals("+1 Flower Patch", RewardCopy.bonus(gift.copy(grass = 1))); assertNull(RewardCopy.bonus(gift.copy(grass = 0)))
            assertTrue(RewardCopy.bonus(gift.copy(grass = 99))!!.length <= RewardCopy.MAX_NAME); assertTrue(RewardCopy.BONUS_ICON != 0)
            p.delivery.confirm(gift.id)
            assertTrue(p.delivery.state.value.dot); assertEquals(setOf(grass), p.delivery.state.value.newDecor)
            p.delivery.slotOpened(grass); assertFalse(p.delivery.state.value.dot)
            var events = 0; var stages = 1; var dotted = 0; var silent = 0
            while (true) {
                val stage = p.rewards.state.value.currentStage ?: break
                val ledgerBefore = p.rewards.state.value.seedQuantities
                var result: PlantRewardClaimResult? = null
                repeat(40) { if (result !is PlantRewardClaimResult.Granted) {
                    p.rewards.accept(ProductivityRewardEvent.TaskCompleted("grass-${events++}")); result = runBlocking { p.controller.claim(stage.id) } } }
                assertTrue("Stage ${stage.id} was not granted", result is PlantRewardClaimResult.Granted)
                stages++
                val notice = p.delivery.state.value.notices.single()
                val expected = if (stages <= patches.STAGES) patches.PER_STAGE else 0
                assertEquals("Stage ${stage.id}", expected, notice.grass)
                // The count is worked out: the ledger holds no Flower Patch seeds.
                assertNull(p.rewards.state.value.seedQuantities[PlantTypes.GrassPatch]); assertNull(ledgerBefore[PlantTypes.GrassPatch])
                val inventory = true // from the start (2026-12-05); the ledger's feature is no longer read for this
                assertFalse("No dot before Confirm", grass in p.delivery.state.value.newDecor)
                p.delivery.confirm(notice.id)
                if (expected > 0 && inventory) {
                    dotted++
                    assertTrue(grass in p.delivery.state.value.newDecor); assertTrue(p.delivery.state.value.dot)
                    // Opening and closing the Inventory is not opening the slot.
                    p.delivery.inventoryOpened(); assertTrue(p.delivery.state.value.dot)
                    p.delivery.inventoryClosed(); assertTrue(grass in p.delivery.state.value.newDecor)
                    p.delivery.slotOpened(grass)
                    assertFalse(grass in p.delivery.state.value.newDecor)
                } else { assertFalse(grass in p.delivery.state.value.newDecor); silent++ }
                // Any other decoration of which the profile owns more follows the same rule.
                if (notice.item == RewardItem.MushroomCluster) {
                    assertTrue(com.ivory.magicgardenspatial.domain.decor.DecorType.MushroomCluster in p.delivery.state.value.newDecor)
                    p.delivery.inventoryOpened(); p.delivery.inventoryClosed(); assertTrue(p.delivery.state.value.dot)
                    p.delivery.slotOpened(com.ivory.magicgardenspatial.domain.decor.DecorType.MushroomCluster)
                }
                p.delivery.inventoryOpened(); p.delivery.inventoryClosed()
                assertFalse(p.delivery.state.value.dot)
            }
            assertTrue("The table has a stage that brings patches into an unlocked Inventory", dotted > 0)
            // A claim that is not granted adds nothing and shows nothing.
            p.delivery.begin(null); p.delivery.finish(PlantRewardClaimResult.NotFull, 0)
            assertTrue(p.delivery.state.value.notices.isEmpty())
        } finally { p.close() }
    }
}
