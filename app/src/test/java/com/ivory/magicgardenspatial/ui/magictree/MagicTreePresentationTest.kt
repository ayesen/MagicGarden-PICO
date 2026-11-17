package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.data.repository.FileProgressionRepository
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import java.io.File
import java.util.Base64
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MagicTreePresentationTest {
    @get:Rule val directory = TemporaryFolder()
    private fun charge(owner: ProductivityRewards, id: String) = owner.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(owner: ProductivityRewards) = owner.claimReward(owner.state.value.currentStage!!.id)
    private fun unlockIvy(owner: ProductivityRewards) {
        charge(owner,"first"); claim(owner); charge(owner,"second"); charge(owner,"third"); claim(owner)
    }

    @Test fun initialPresentationIsAnEmptyTenSegmentRing() {
        val owner=ProductivityRewards()
        val snapshot=owner.state.value
        val view=MagicTreePresentation.from(snapshot)
        assertEquals(0,view.currentNourishment); assertEquals(1,view.requiredNourishment)
        assertEquals(0.0,view.progressFraction,0.0)
        assertEquals((0..9).toList(),view.runeSegments.map { it.index })
        assertTrue(view.runeSegments.all { it.fillFraction==0.0 })
        assertEquals(MagicTreePhase.Nourishing,view.phase)
        assertFalse(view.rewardReady); assertEquals(HollowGlowState.Off,view.hollowGlow)
        assertNull(view.claimableRewardIdentity); assertNull(view.claimableReward)
        assertSame(snapshot,owner.state.value)
    }

    @Test fun fractionsAndPartialSegmentsMatchEverySupportedRequirement() {
        for(required in 1..5) for(energy in 0..required) {
            val config=PlantRewardConfiguration(listOf(PlantRewardStage("test_upgrade",required,
                listOf(PlantReward.UpgradeMagicIvyCapacity(3)))))
            val owner=ProductivityRewards(config)
            unlockIvy(owner)
            repeat(energy) { charge(owner,"nourish-$it") }
            val view=MagicTreePresentation.from(owner.state.value)
            assertEquals(energy,view.currentNourishment); assertEquals(required,view.requiredNourishment)
            assertEquals(energy.toDouble()/required,view.progressFraction,1e-12)
            assertEquals(10,view.runeSegments.size)
            assertTrue(view.runeSegments.all { it.fillFraction in 0.0..1.0 })
            assertEquals(view.progressFraction*10,view.runeSegments.sumOf { it.fillFraction },1e-12)
            assertEquals(energy*10/required,view.runeSegments.count { it.fillFraction==1.0 })
            assertTrue(view.runeSegments.count { it.fillFraction>0.0 && it.fillFraction<1.0 }<=1)
            assertEquals(energy==required,view.rewardReady)
        }
    }

    @Test fun thirdsProducePartialRuneWithoutRoundingNourishment() {
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(PlantRewardStage("thirds",3,
            listOf(PlantReward.UpgradeMagicIvyCapacity(3))))))
        unlockIvy(owner); charge(owner,"one-third")
        val view=MagicTreePresentation.from(owner.state.value)
        assertEquals(listOf(1.0,1.0,1.0),view.runeSegments.take(3).map { it.fillFraction })
        assertEquals(1.0/3,view.runeSegments[3].fillFraction,1e-12)
        assertTrue(view.runeSegments.drop(4).all { it.fillFraction==0.0 })
        assertEquals(1,owner.state.value.bottle!!.energy)
    }

    @Test fun firstReadyRewardOffersPomodoroSeedAndWaitsForExistingClaim() {
        val owner=ProductivityRewards(); charge(owner,"first")
        val before=owner.state.value
        repeat(3) {
            val view=MagicTreePresentation.from(owner.state.value)
            assertTrue(view.rewardReady); assertEquals(1.0,view.progressFraction,0.0)
            assertEquals(HollowGlowState.RewardReady,view.hollowGlow)
            assertTrue(view.runeSegments.all { it.fillFraction==1.0 })
            assertEquals(PlantRewardConfiguration.PomodoroStageId,view.claimableRewardIdentity)
            assertEquals(listOf(PlantTypes.PomodoroPlant),view.claimableReward!!.seeds.map { it.plantType })
        }
        assertSame(before,owner.state.value)
        assertFalse(PlantTypes.PomodoroPlant in before.unlockedPlants)
        assertTrue(before.claimedStageIds.isEmpty())
        val offer=MagicTreePresentation.from(before).claimableReward!!
        assertTrue(owner.claimReward(offer.stageId) is PlantRewardClaimResult.Granted)
        assertTrue(MagicTreeDesign.isAvailable(PlantTypes.PomodoroPlant,owner.state.value))
        val next=MagicTreePresentation.from(owner.state.value)
        assertEquals(2,next.requiredNourishment); assertEquals(0,next.currentNourishment)
        assertEquals(HollowGlowState.Off,next.hollowGlow); assertNull(next.claimableRewardIdentity)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner.claimReward(offer.stageId))
    }

    @Test fun secondRewardPreservesIvyInventoryCollectionBundle() {
        val owner=ProductivityRewards(); charge(owner,"first"); claim(owner); charge(owner,"second")
        val partial=MagicTreePresentation.from(owner.state.value)
        assertEquals(0.5,partial.progressFraction,0.0)
        assertEquals(5,partial.runeSegments.count { it.fillFraction==1.0 })
        assertFalse(partial.rewardReady)
        charge(owner,"third")
        val offer=MagicTreePresentation.from(owner.state.value).claimableReward!!
        assertEquals(MagicTreeFirstLaunch.secondRewardStageId,offer.stageId)
        assertEquals(listOf(PlantTypes.MagicIvy),offer.seeds.map { it.plantType })
        assertEquals(3,offer.rewards.size)
        owner.claimReward(offer.stageId)
        assertEquals(2,owner.state.value.ivyCapacity)
        assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),owner.state.value.unlockedFeatures)
    }

    @Test fun completedProgressionHasNoFakeRewardOrDivisionByZero() {
        val owner=ProductivityRewards(); unlockIvy(owner)
        val view=MagicTreePresentation.from(owner.state.value)
        assertEquals(MagicTreePhase.ProgressionComplete,view.phase)
        assertEquals(0,view.currentNourishment); assertEquals(0,view.requiredNourishment)
        assertEquals(0.0,view.progressFraction,0.0)
        assertTrue(view.progressFraction.isFinite())
        assertTrue(view.runeSegments.all { it.fillFraction==0.0 })
        assertNull(view.claimableReward); assertEquals(HollowGlowState.Off,view.hollowGlow)
    }

    @Test fun capacityOnlyStageOffersNoInventedSeed() {
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(PlantRewardStage("upgrade_ten",1,
            listOf(PlantReward.UpgradeMagicIvyCapacity(10))))))
        unlockIvy(owner); charge(owner,"upgrade")
        val offer=MagicTreePresentation.from(owner.state.value).claimableReward!!
        assertTrue(offer.seeds.isEmpty())
        assertEquals(listOf(PlantReward.UpgradeMagicIvyCapacity(10)),offer.rewards)
        assertEquals(2,owner.state.value.ivyCapacity)
    }

    @Test fun unavailablePersistenceCannotAdvertiseAClaimOrReadyGlow() {
        val owner=ProductivityRewards(); charge(owner,"first")
        val view=MagicTreePresentation.from(owner.state.value,progressionAvailable=false)
        assertEquals(MagicTreePhase.Unavailable,view.phase)
        assertFalse(view.rewardReady); assertNull(view.claimableRewardIdentity)
        assertEquals(HollowGlowState.Off,view.hollowGlow)
        assertEquals(1.0,view.progressFraction,0.0) // Last supplied snapshot, not a reset.
    }

    @Test fun firstLaunchPlanKeepsMagicTreeIntrinsicAndTodoSeedFreeWithoutMutatingLegacyUnlocks() {
        val owner=ProductivityRewards()
        assertEquals(MagicTreeDesign.MagicTree,MagicTreeFirstLaunch.initiallyAvailableTree)
        assertEquals(PlantTypes.ToDoTree,MagicTreeFirstLaunch.freeTodoTreeSeed.plantType)
        assertEquals("initial_todo_tree_seed",MagicTreeFirstLaunch.freeTodoTreeSeed.grantId)
        assertTrue(MagicTreeDesign.isAvailable(MagicTreeDesign.MagicTree,owner.state.value))
        assertTrue(MagicTreeDesign.isAvailable(PlantTypes.ToDoTree,owner.state.value))
        assertFalse(MagicTreeDesign.isAvailable(PlantTypes.PomodoroPlant,owner.state.value))
        assertEquals(setOf(PlantTypes.ToDoTree),owner.state.value.unlockedPlants)
        assertTrue(owner.state.value.unlockedFeatures.isEmpty())
        assertEquals(0,owner.state.value.ivyCapacity)
    }

    @Test fun exactlyThreeCorePlantsSupportBothSpacesAndDecorationsOnlyFullSpace() {
        assertEquals(setOf(MagicTreeDesign.MagicTree,PlantTypes.ToDoTree,PlantTypes.PomodoroPlant),MagicTreeDesign.permanentCorePlants)
        MagicTreeDesign.permanentCorePlants.forEach { plant ->
            assertEquals(GardenPresentationSpace.entries.toSet(),MagicTreeDesign.allowedSpaces(plant))
            assertEquals(GardenPresentationSpace.entries.toSet(),MagicTreeDesign.allowedSpaces(plant,decorative=true))
        }
        assertEquals(setOf(GardenPresentationSpace.FullSpace),MagicTreeDesign.allowedSpaces(PlantTypeId("test_decoration"),decorative=true))
        assertNull(MagicTreeDesign.allowedSpaces(PlantTypes.MagicIvy))
    }

    @Test fun presentationCollectionsCannotBeMutatedByFutureConsumers() {
        val owner=ProductivityRewards(); charge(owner,"first")
        val view=MagicTreePresentation.from(owner.state.value)
        try { (view.runeSegments as MutableList).clear(); fail("Mutable rune list") } catch (_: UnsupportedOperationException) { }
        try { (view.claimableReward!!.seeds as MutableList).clear(); fail("Mutable seed list") } catch (_: UnsupportedOperationException) { }
        try { (MagicTreeDesign.permanentCorePlants as MutableSet).clear(); fail("Mutable core list") } catch (_: UnsupportedOperationException) { }
        assertTrue(owner.state.value.bottle!!.awaitingRewardClaim)
    }

    @Test fun pinned5A5SaveProjectsWithoutRewritingAndRetainsClaimAndEventDeduplication() {
        val fixture=checkNotNull(javaClass.getResourceAsStream("/progression/5a5-partial-stage-two.b64"))
            .bufferedReader().use { Base64.getMimeDecoder().decode(it.readText()) }
        val file=File(directory.root,"progression-v1.bin").apply { writeBytes(fixture) }
        val owner=ProductivityRewards(repository=FileProgressionRepository(file))
        assertNull(owner.storageError.value)
        val view=MagicTreePresentation.from(owner.state.value)
        assertEquals(1,view.currentNourishment); assertEquals(2,view.requiredNourishment)
        assertEquals(0.5,view.progressFraction,0.0)
        assertTrue(MagicTreeDesign.isAvailable(MagicTreeDesign.MagicTree,owner.state.value))
        assertTrue(MagicTreeDesign.isAvailable(PlantTypes.PomodoroPlant,owner.state.value))
        assertFalse(charge(owner,"first")); assertFalse(charge(owner,"second"))
        assertFalse(owner.accept(ProductivityRewardEvent.SessionEnded("session-seen",SessionType.Focus,EndReason.Stopped)))
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner.claimReward(PlantRewardConfiguration.PomodoroStageId))
        assertArrayEquals(fixture,file.readBytes())
        assertEquals(setOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant),owner.state.value.unlockedPlants)
        charge(owner,"new-task")
        val restored=ProductivityRewards(repository=FileProgressionRepository(file))
        assertEquals(PlantRewardConfiguration.IvyStageId,MagicTreePresentation.from(restored.state.value).claimableRewardIdentity)
    }
}
