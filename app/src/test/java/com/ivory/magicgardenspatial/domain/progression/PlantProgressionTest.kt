package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import org.junit.Assert.*
import org.junit.Test

class PlantProgressionTest {
    private fun charge(owner: ProductivityRewards, id: String) = owner.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claimCurrent(owner: ProductivityRewards) = owner.claimReward(checkNotNull(owner.state.value.currentStage).id)
    private fun throughDefaults(owner: ProductivityRewards) {
        charge(owner,"first"); assertTrue(claimCurrent(owner) is PlantRewardClaimResult.Granted)
        charge(owner,"second-a"); charge(owner,"second-b"); assertTrue(claimCurrent(owner) is PlantRewardClaimResult.Granted)
    }
    private fun stage(id: String, energy: Int, vararg rewards: PlantReward) = PlantRewardStage(id,energy,rewards.toList())
    private fun invalid(action: () -> Unit) { assertThrows(IllegalArgumentException::class.java,action) }

    @Test fun initialStateUnlocksOnlyTodoAndWaitsForOneEnergy() {
        val owner=ProductivityRewards(); val state=owner.state.value
        assertEquals(setOf(PlantTypes.ToDoTree),state.unlockedPlants)
        assertTrue(state.unlockedFeatures.isEmpty()); assertTrue(state.claimedStageIds.isEmpty())
        assertEquals(0,state.ivyCapacity); assertFalse(state.completed)
        assertEquals(1,state.bottle!!.rewardStage); assertEquals(0,state.bottle.energy)
        assertEquals(1,state.bottle.requiredEnergy)
        assertEquals(PlantRewardClaimResult.NotFull,claimCurrent(owner))
        assertSame(state,owner.state.value)
    }

    @Test fun fullBottleWaitsWithoutAutomaticallyUnlockingOrAdvancing() {
        val owner=ProductivityRewards()
        repeat(10) { charge(owner,"task-$it") }
        assertTrue(owner.state.value.bottle!!.awaitingRewardClaim)
        assertEquals(1,owner.state.value.bottle!!.energy)
        assertEquals(setOf(PlantTypes.ToDoTree),owner.state.value.unlockedPlants)
        assertTrue(owner.state.value.claimedStageIds.isEmpty())
    }

    @Test fun firstClaimUnlocksPomodoroAndAtomicallyStartsStageTwo() {
        val owner=ProductivityRewards(); charge(owner,"one")
        assertEquals(PlantRewardClaimResult.Granted(PlantRewardConfiguration.PomodoroStageId,
            listOf(PlantReward.UnlockPlant(PlantTypes.PomodoroPlant))),claimCurrent(owner))
        val state=owner.state.value
        assertEquals(setOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant),state.unlockedPlants)
        assertEquals(PlantRewardConfiguration.IvyStageId,state.currentStage!!.id)
        assertEquals(2,state.bottle!!.rewardStage); assertEquals(2,state.bottle.requiredEnergy)
        assertEquals(0,state.bottle.energy); assertEquals(0,state.ivyCapacity)
        assertEquals(setOf(PlantRewardConfiguration.PomodoroStageId),state.claimedStageIds)
    }

    @Test fun secondRewardRequiresTwoChargesAndGrantsIvyInventoryCollectionTogether() {
        val owner=ProductivityRewards(); charge(owner,"one"); claimCurrent(owner)
        charge(owner,"two")
        assertEquals(PlantRewardClaimResult.NotFull,claimCurrent(owner))
        assertFalse(PlantTypes.MagicIvy in owner.state.value.unlockedPlants)
        charge(owner,"three"); assertTrue(claimCurrent(owner) is PlantRewardClaimResult.Granted)
        val state=owner.state.value
        assertEquals(setOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant,PlantTypes.MagicIvy),state.unlockedPlants)
        assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),state.unlockedFeatures)
        assertEquals(2,state.ivyCapacity); assertTrue(state.completed)
        assertNull(state.bottle); assertNull(state.currentStage); assertEquals(2,state.claimedStageIds.size)
    }

    @Test fun staleClaimCannotConsumeANewlyFullStage() {
        val owner=ProductivityRewards(); charge(owner,"one"); claimCurrent(owner)
        charge(owner,"two"); charge(owner,"three")
        val state=owner.state.value
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner.claimReward(PlantRewardConfiguration.PomodoroStageId))
        assertEquals(PlantRewardClaimResult.StageMismatch,owner.claimReward("unknown_stage"))
        assertEquals(PlantRewardClaimResult.StageMismatch,owner.claimReward(""))
        assertSame(state,owner.state.value)
        assertEquals(0,state.ivyCapacity)
    }

    @Test fun endOfConfigurationHasNoPhantomBottleOrReward() {
        val owner=ProductivityRewards(); throughDefaults(owner)
        val completed=owner.state.value
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner.claimReward(PlantRewardConfiguration.IvyStageId))
        assertEquals(PlantRewardClaimResult.Completed,owner.claimReward("next_stage"))
        assertTrue(charge(owner,"after-completion")); assertFalse(charge(owner,"after-completion"))
        assertSame(completed,owner.state.value); assertNull(completed.bottle)
        assertEquals(2,completed.ivyCapacity)
    }

    @Test fun laterStagesUseOnlyExplicitEnergyAndCapacityUpgrades() {
        val config=PlantRewardConfiguration(listOf(
            stage("ivy_four",3,PlantReward.UpgradeMagicIvyCapacity(4)),
            stage("ivy_ten",5,PlantReward.UpgradeMagicIvyCapacity(10))))
        val owner=ProductivityRewards(config); throughDefaults(owner)
        assertEquals(3,owner.state.value.bottle!!.requiredEnergy); assertEquals(2,owner.state.value.ivyCapacity)
        repeat(3) { charge(owner,"third-$it") }
        assertEquals(2,owner.state.value.ivyCapacity)
        claimCurrent(owner)
        assertEquals(4,owner.state.value.ivyCapacity); assertEquals(5,owner.state.value.bottle!!.requiredEnergy)
        repeat(5) { charge(owner,"fourth-$it") }; claimCurrent(owner)
        assertEquals(10,owner.state.value.ivyCapacity); assertTrue(owner.state.value.completed)
    }

    @Test fun featureOnlyStageDoesNotConsumeOrAutomaticallyUpgradeIvyCapacity() {
        val feature=FeatureId("test_only_feature")
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(stage("feature_only",1,PlantReward.UnlockFeature(feature)))))
        throughDefaults(owner)
        repeat(8) { charge(owner,"charge-$it") }
        assertEquals(2,owner.state.value.ivyCapacity)
        claimCurrent(owner)
        assertTrue(feature in owner.state.value.unlockedFeatures)
        assertEquals(2,owner.state.value.ivyCapacity)
    }

    @Test fun extensiblePlantIdsAreDataOnlyAndDoNotDefineNewProductionPlants() {
        val testId=PlantTypeId("test_fixture_plant")
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(stage("test_plant",4,PlantReward.UnlockPlant(testId)))))
        throughDefaults(owner); repeat(4) { charge(owner,"later-$it") }; claimCurrent(owner)
        assertTrue(testId in owner.state.value.unlockedPlants)
        assertEquals(2,owner.state.value.ivyCapacity)
    }

    @Test fun concurrentClaimsGrantExactlyOnce() = runBlocking {
        val owner=ProductivityRewards(); charge(owner,"one")
        val results=coroutineScope { (1..100).map { async(Dispatchers.Default) {
            owner.claimReward(PlantRewardConfiguration.PomodoroStageId)
        } }.awaitAll() }
        assertEquals(1,results.count { it is PlantRewardClaimResult.Granted })
        assertEquals(99,results.count { it==PlantRewardClaimResult.AlreadyClaimed })
        assertEquals(2,owner.state.value.bottle!!.rewardStage)
        assertEquals(0,owner.state.value.bottle!!.energy)
    }

    @Test fun observersNeverSeeUnlocksSeparatedFromBottleAdvancement() = runBlocking {
        val owner=ProductivityRewards(); val seen=mutableListOf<PlantProgressionState>()
        val observer=launch(Dispatchers.Unconfined) { owner.state.collect { seen.add(it) } }
        charge(owner,"one"); claimCurrent(owner)
        observer.cancelAndJoin()
        assertEquals(3,seen.size)
        assertTrue(seen.all { state -> (PlantTypes.PomodoroPlant in state.unlockedPlants) == (state.bottle!!.rewardStage==2) })
        assertEquals(0,seen.last().bottle!!.energy)
    }

    @Test fun eventsRemainDeduplicatedAcrossClaimsAndBothSessionEndReasons() {
        val owner=ProductivityRewards(); charge(owner,"task")
        charge(owner,"full-task"); claimCurrent(owner)
        assertFalse(charge(owner,"task")); assertFalse(charge(owner,"full-task"))
        assertEquals(0,owner.state.value.bottle!!.energy)
        val stop=ProductivityRewardEvent.SessionEnded("focus",SessionType.Focus,EndReason.Stopped)
        assertTrue(owner.accept(stop))
        assertFalse(owner.accept(stop.copy(reason=EndReason.Completed)))
        assertTrue(owner.accept(ProductivityRewardEvent.SessionEnded("rest",SessionType.ShortBreak,EndReason.Completed)))
        assertTrue(owner.state.value.bottle!!.awaitingRewardClaim)
        claimCurrent(owner); assertEquals(2,owner.state.value.ivyCapacity)
    }

    @Test fun configurationAndPublishedCollectionsCannotBeMutatedExternally() {
        val rewards=mutableListOf<PlantReward>(PlantReward.UpgradeMagicIvyCapacity(4))
        val later=mutableListOf(PlantRewardStage("upgrade",3,rewards))
        val config=PlantRewardConfiguration(later)
        rewards.clear(); later.clear()
        assertEquals(3,config.stages.size); assertEquals(1,config.stages.last().rewards.size)
        val state=ProductivityRewards(config).state.value
        assertThrows(UnsupportedOperationException::class.java) { (state.unlockedPlants as MutableSet<PlantTypeId>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (config.stages as MutableList<PlantRewardStage>).clear() }
        assertThrows(UnsupportedOperationException::class.java) { (config.stages.last().rewards as MutableList<PlantReward>).clear() }
    }

    @Test fun invalidStageRequirementsAndEmptyRewardsFailFast() {
        for(energy in listOf(-1,0,6,Int.MAX_VALUE)) invalid { stage("bad",energy,PlantReward.UpgradeMagicIvyCapacity(3)) }
        invalid { PlantRewardStage("empty",3,emptyList()) }
    }

    @Test fun invalidIdsAndDuplicateStagesAreRejected() {
        for(id in listOf("", " bad", "bad id", "UPPER", "x".repeat(65))) {
            invalid { PlantTypeId(id) }; invalid { FeatureId(id) }
            invalid { stage(id,3,PlantReward.UpgradeMagicIvyCapacity(3)) }
        }
        invalid { PlantRewardConfiguration(listOf(stage(PlantRewardConfiguration.PomodoroStageId,3,PlantReward.UpgradeMagicIvyCapacity(3)))) }
        invalid { PlantRewardConfiguration(listOf(stage("same",3,PlantReward.UpgradeMagicIvyCapacity(3)),stage("same",4,PlantReward.UpgradeMagicIvyCapacity(4)))) }
    }

    @Test fun repeatedPlantAndFeatureUnlocksAreRejected() {
        for(plant in listOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant,PlantTypes.MagicIvy))
            invalid { PlantRewardConfiguration(listOf(stage("duplicate",3,PlantReward.UnlockPlant(plant)))) }
        for(feature in listOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection))
            invalid { PlantRewardConfiguration(listOf(stage("duplicate",3,PlantReward.UnlockFeature(feature)))) }
        val feature=FeatureId("test_feature")
        invalid { PlantRewardConfiguration(listOf(stage("same_stage",3,PlantReward.UnlockFeature(feature),PlantReward.UnlockFeature(feature)))) }
        invalid { PlantRewardConfiguration(listOf(stage("first",3,PlantReward.UnlockFeature(feature)),stage("second",4,PlantReward.UnlockFeature(feature)))) }
    }

    @Test fun ivyUpgradeLimitsDowngradesAndConflictsAreRejected() {
        for(capacity in listOf(-1,0,1,2,11,Int.MAX_VALUE)) invalid { PlantReward.UpgradeMagicIvyCapacity(capacity) }
        invalid { PlantRewardConfiguration(listOf(stage("four",3,PlantReward.UpgradeMagicIvyCapacity(4)),stage("lower",4,PlantReward.UpgradeMagicIvyCapacity(3)))) }
        invalid { PlantRewardConfiguration(listOf(stage("four",3,PlantReward.UpgradeMagicIvyCapacity(4)),stage("same",4,PlantReward.UpgradeMagicIvyCapacity(4)))) }
        invalid { PlantRewardConfiguration(listOf(stage("conflict",3,PlantReward.UpgradeMagicIvyCapacity(4),PlantReward.UpgradeMagicIvyCapacity(5)))) }
    }

    @Test fun newProcessOwnerStartsFreshWithoutProgressionPersistence() {
        val owner=ProductivityRewards(); throughDefaults(owner)
        val fresh=ProductivityRewards().state.value
        assertFalse(fresh.completed); assertEquals(0,fresh.bottle!!.energy)
        assertEquals(setOf(PlantTypes.ToDoTree),fresh.unlockedPlants); assertEquals(0,fresh.ivyCapacity)
    }
}
