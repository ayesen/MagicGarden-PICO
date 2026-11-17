package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import org.junit.Assert.*
import org.junit.Test

class IvyCapacityTest {
    private fun claim(owner: ProductivityRewards) {
        val stage=owner.state.value.currentStage!!
        repeat(stage.requiredEnergy) { owner.accept(ProductivityRewardEvent.TaskCompleted("${stage.id}-$it")) }
        assertTrue(owner.claimReward(stage.id) is PlantRewardClaimResult.Granted)
    }
    @Test fun thirdFourthAndEleventhStrokesEvictExactlyTheOldestWholeId() {
        for(capacity in listOf(2,3,10)) {
            val ledger=IvyStrokeLifecycle(capacity)
            (1L..capacity.toLong()).forEach { assertNull(ledger.accept(it).evicted) }
            assertEquals(1L,ledger.evictionCandidate)
            assertEquals(IvyStrokeLifecycle.Admission(true,1L),ledger.accept(capacity+1L))
            assertEquals((2L..capacity+1L).toList(),ledger.ids)
            assertEquals(capacity,ledger.capacity)
        }
    }
    @Test fun manualEraseFreesSlotWithoutReducingCapacityOrReorderingSurvivors() {
        for(capacity in listOf(2,3,10)) {
            val ledger=IvyStrokeLifecycle(capacity)
            (1L..capacity.toLong()).forEach { ledger.accept(it) }
            assertTrue(ledger.release(2));assertFalse(ledger.release(2))
            assertEquals(capacity,ledger.capacity);assertNull(ledger.evictionCandidate)
            assertNull(ledger.accept(capacity+1L).evicted)
            assertEquals((1L..capacity+1L).filterNot { it==2L },ledger.ids)
            assertEquals(1L,ledger.accept(capacity+2L).evicted)
        }
    }
    @Test fun upgradeAddsRoomWithoutChangingExistingOwnershipOrGrantingStrokes() {
        val ledger=IvyStrokeLifecycle(2);ledger.accept(1);ledger.accept(2)
        ledger.updateCapacity(3)
        assertEquals(listOf(1L,2L),ledger.ids);assertNull(ledger.evictionCandidate)
        assertNull(ledger.accept(3).evicted)
        ledger.updateCapacity(10)
        assertEquals(listOf(1L,2L,3L),ledger.ids)
        (4L..10).forEach { assertNull(ledger.accept(it).evicted) }
        assertEquals(1L,ledger.accept(11).evicted)
    }
    @Test fun decreaseNeverSilentlyDropsOwnershipAndBlocksAdmissionUntilRetractionsReleaseIt() {
        val ledger=IvyStrokeLifecycle();(1L..10).forEach { ledger.accept(it) }
        ledger.updateCapacity(2)
        assertEquals((1L..10).toList(),ledger.ids)
        assertEquals(IvyStrokeLifecycle.Admission(false),ledger.accept(11))
        val victims=mutableListOf<Long>()
        while(ledger.excessCandidate!=null) {
            val id=ledger.excessCandidate!!;victims.add(id);ledger.release(id)
        }
        assertEquals((1L..8).toList(),victims);assertEquals(listOf(9L,10L),ledger.ids)
        assertEquals(9L,ledger.accept(11).evicted)
    }
    @Test fun duplicateCompletionCannotEvictAndInvalidLimitsLeaveLedgerUnchanged() {
        val ledger=IvyStrokeLifecycle(2);ledger.accept(1);ledger.accept(2)
        assertFalse(ledger.accept(2).accepted);assertEquals(listOf(1L,2L),ledger.ids)
        for(value in listOf(-1,0,11,Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { ledger.updateCapacity(value) }
            assertThrows(IllegalArgumentException::class.java) { IvyStrokeLifecycle(value) }
        }
        assertEquals(2,ledger.capacity);assertEquals(listOf(1L,2L),ledger.ids)
        assertEquals(10,IvyStrokeTuning.MAX_IVY_STROKES)
        assertEquals(IvyRewardCapacity.AbsoluteMaximum,IvyStrokeTuning.MAX_IVY_STROKES)
    }
    @Test fun lockedDevelopmentInterfaceUsesTwoWithoutUnlockingProgression() {
        val owner=ProductivityRewards();val before=owner.state.value
        val selected=IvyCapacityPolicy.resolve(before,false)
        assertEquals(IvyCapacitySelection(2,IvyCapacitySource.DevelopmentAccess),selected)
        val ledger=IvyStrokeLifecycle(selected.limit);ledger.accept(1);ledger.accept(2);ledger.accept(3);ledger.release(2)
        assertSame(before,owner.state.value);assertEquals(0,before.ivyCapacity)
        assertFalse(PlantTypes.MagicIvy in before.unlockedPlants)
        assertTrue(before.claimedStageIds.isEmpty())
    }
    @Test fun normalCapacityTracksExplicitDesignerClaimsIncludingFourAndTen() {
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(
            PlantRewardStage("four",3,listOf(PlantReward.UpgradeMagicIvyCapacity(4))),
            PlantRewardStage("ten",5,listOf(PlantReward.UpgradeMagicIvyCapacity(10))))))
        claim(owner);claim(owner)
        assertEquals(IvyCapacitySelection(2,IvyCapacitySource.Progression),IvyCapacityPolicy.resolve(owner.state.value,false))
        claim(owner);assertEquals(4,IvyCapacityPolicy.resolve(owner.state.value,false).limit)
        claim(owner);assertEquals(10,IvyCapacityPolicy.resolve(owner.state.value,false).limit)
    }
    @Test fun debugOverridesTwoThreeTenAndResetNeverMutateProgression() {
        val owner=ProductivityRewards();val before=owner.state.value
        for(capacity in listOf(2,3,10)) {
            assertEquals(IvyCapacitySelection(capacity,IvyCapacitySource.DeveloperOverride),IvyCapacityPolicy.resolve(before,true,capacity))
            assertSame(before,owner.state.value)
        }
        assertEquals(IvyCapacitySelection(2,IvyCapacitySource.DevelopmentAccess),IvyCapacityPolicy.resolve(before,true,null))
        assertSame(before,owner.state.value)
    }
    @Test fun resettingOverrideRestoresUnlockedCapacityWithoutDowngradingMetadata() {
        val owner=ProductivityRewards(PlantRewardConfiguration(listOf(
            PlantRewardStage("four",3,listOf(PlantReward.UpgradeMagicIvyCapacity(4))))))
        repeat(3) { claim(owner) }
        val before=owner.state.value
        assertEquals(2,IvyCapacityPolicy.resolve(before,true,2).limit)
        assertEquals(10,IvyCapacityPolicy.resolve(before,true,10).limit)
        assertEquals(4,IvyCapacityPolicy.resolve(before,true,null).limit)
        assertSame(before,owner.state.value);assertEquals(4,before.ivyCapacity)
    }
    @Test fun nonDebuggableBuildIgnoresEveryOverrideEvenAnInvalidOne() {
        val owner=ProductivityRewards();claim(owner);claim(owner)
        val before=owner.state.value
        for(override in listOf(-1,0,1,2,3,4,10,11))
            assertEquals(IvyCapacitySelection(2,IvyCapacitySource.Progression),IvyCapacityPolicy.resolve(before,false,override))
        assertSame(before,owner.state.value)
    }
    @Test fun unsupportedDebugConfigurationsAreRejectedWithoutProgressionChanges() {
        val owner=ProductivityRewards();val before=owner.state.value
        for(override in listOf(-1,0,1,4,9,11))
            assertThrows(IllegalArgumentException::class.java) { IvyCapacityPolicy.resolve(before,true,override) }
        assertSame(before,owner.state.value)
    }
}
