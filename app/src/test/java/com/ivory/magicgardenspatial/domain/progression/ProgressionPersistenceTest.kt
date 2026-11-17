package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.data.repository.FileProgressionRepository
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProgressionPersistenceTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "progression-v1.bin")
    private fun owner(config: PlantRewardConfiguration = PlantRewardConfiguration()) =
        ProductivityRewards(config, FileProgressionRepository(file, config))
    private fun charge(owner: ProductivityRewards, id: String) = owner.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(owner: ProductivityRewards) = owner.claimReward(owner.state.value.currentStage!!.id)
    private fun unlockIvy(owner: ProductivityRewards) {
        charge(owner,"one"); claim(owner); charge(owner,"two"); charge(owner,"three"); claim(owner)
    }

    @Test fun missingSaveMigratesPreV3WithoutTouchingExistingData() {
        val legacy = File(folder.root,"todo-tasks-v1.txt").apply { writeText("legacy bytes") }
        val rewards = owner()
        assertEquals(0,rewards.state.value.bottle!!.energy)
        assertEquals(setOf(PlantTypes.ToDoTree),rewards.state.value.unlockedPlants)
        assertEquals(0,rewards.state.value.ivyCapacity)
        assertFalse(file.exists())
        assertEquals("legacy bytes",legacy.readText())
        assertNull(rewards.storageError.value)
    }

    @Test fun fullBottleWaitsForExplicitClaimAfterReload() {
        charge(owner(),"task")
        val restored = owner()
        assertEquals(1,restored.state.value.bottle!!.energy)
        assertTrue(restored.state.value.bottle!!.awaitingRewardClaim)
        assertFalse(PlantTypes.PomodoroPlant in restored.state.value.unlockedPlants)
        assertTrue(claim(restored) is PlantRewardClaimResult.Granted)
        assertEquals(2,owner().state.value.bottle!!.rewardStage)
        assertEquals(2,owner().state.value.bottle!!.requiredEnergy)
        assertEquals(0,owner().state.value.bottle!!.energy)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner().claimReward(PlantRewardConfiguration.PomodoroStageId))
    }

    @Test fun partialStageTwoProgressRestoresAndTaskDedupSurvivesRestart() {
        var rewards=owner(); charge(rewards,"a"); claim(rewards); charge(rewards,"b")
        rewards=owner()
        assertFalse(charge(rewards,"a")); assertFalse(charge(rewards,"b"))
        assertEquals(1,rewards.state.value.bottle!!.energy)
        assertEquals(setOf("a","b"),rewards.rewardedTaskIds())
        assertTrue(charge(rewards,"c")); assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
    }

    @Test fun eventsConsumedWhileFullRemainConsumedAfterClaimAndRestart() {
        var rewards=owner(); charge(rewards,"first"); charge(rewards,"while-full")
        val event=ProductivityRewardEvent.SessionEnded("session",SessionType.Focus,EndReason.Stopped)
        assertTrue(rewards.accept(event)); claim(rewards)
        rewards=owner()
        assertFalse(charge(rewards,"while-full"))
        assertFalse(rewards.accept(event.copy(type=SessionType.ShortBreak,reason=EndReason.Completed)))
        assertEquals(0,rewards.state.value.bottle!!.energy)
    }

    @Test fun sessionTypesAndReasonsDeduplicateByIdentityAcrossReload() {
        var rewards=owner(); charge(rewards,"first"); claim(rewards)
        for ((index,type) in SessionType.entries.withIndex()) {
            val event=ProductivityRewardEvent.SessionEnded("session-$index",type,EndReason.Completed)
            assertTrue(rewards.accept(event)); rewards=owner()
            assertFalse(rewards.accept(event.copy(reason=EndReason.Stopped)))
        }
        assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
    }

    @Test fun claimedIvyInventoryCollectionAndCompletedStateSurviveTwentyRestarts() {
        unlockIvy(owner())
        repeat(20) {
            val rewards=owner()
            assertTrue(rewards.state.value.completed); assertNull(rewards.state.value.bottle)
            assertEquals(2,rewards.state.value.ivyCapacity)
            assertEquals(setOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant,PlantTypes.MagicIvy),rewards.state.value.unlockedPlants)
            assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),rewards.state.value.unlockedFeatures)
            assertEquals(2,rewards.state.value.claimedStageIds.size)
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,rewards.claimReward(PlantRewardConfiguration.IvyStageId))
            assertTrue(charge(rewards,"post-completion-$it"))
        }
    }

    @Test fun designerCapacityUpgradeAndTargetPersistWithoutInventedRewards() {
        val config=PlantRewardConfiguration(listOf(PlantRewardStage("ivy_ten",5,listOf(PlantReward.UpgradeMagicIvyCapacity(10)))))
        var rewards=owner(config); unlockIvy(rewards)
        assertEquals(5,owner(config).state.value.bottle!!.requiredEnergy)
        repeat(5) { charge(rewards,"upgrade-$it") }
        rewards=owner(config); assertTrue(claim(rewards) is PlantRewardClaimResult.Granted)
        assertEquals(10,owner(config).state.value.ivyCapacity)
        assertTrue(owner(config).state.value.completed)
    }

    @Test fun corruptChecksumFailsClosedAndPreservesSaveAndOtherFiles() {
        charge(owner(),"a")
        val bytes=file.readBytes().also { it[12]=(it[12].toInt() xor 1).toByte() }; file.writeBytes(bytes)
        val other=File(folder.root,"timer.txt").apply { writeText("timer") }
        val rewards=owner()
        assertNotNull(rewards.storageError.value)
        assertFalse(charge(rewards,"b"))
        assertEquals(PlantRewardClaimResult.StorageUnavailable,rewards.claimReward(PlantRewardConfiguration.PomodoroStageId))
        assertArrayEquals(bytes,file.readBytes()); assertEquals("timer",other.readText())
    }

    @Test fun oldAndFutureVersionsAreRetainedWithoutSilentReset() {
        for (version in listOf(0,3)) {
            file.delete(); charge(owner(),"a")
            val bytes=file.readBytes(); bytes[7]=version.toByte()
            val payload=bytes.copyOf(bytes.size-32)
            val modified=payload+MessageDigest.getInstance("SHA-256").digest(payload)
            file.writeBytes(modified)
            val rewards=owner(); assertNotNull(rewards.storageError.value)
            assertFalse(charge(rewards,"b")); assertArrayEquals(modified,file.readBytes())
        }
    }

    @Test fun changedRewardConfigurationPreservesPinnedOfferWithoutRewrite() {
        charge(owner(),"a")
        val before=file.readBytes()
        val changed=PlantRewardConfiguration(listOf(PlantRewardStage("ivy_three",3,listOf(PlantReward.UpgradeMagicIvyCapacity(3)))))
        assertNull(owner(changed).storageError.value)
        assertTrue(owner(changed).state.value.bottle!!.awaitingRewardClaim)
        assertArrayEquals(before,file.readBytes())
    }

    @Test fun invalidClaimUnlockCapacityAndTargetSnapshotsAreRejected() {
        val rewards=owner(); charge(rewards,"a")
        val good=FileProgressionRepository(file).load()!!
        val invalid=listOf(good.copy(claimedStages=listOf(PlantRewardConfiguration.IvyStageId)),
            good.copy(plants=setOf("magic_ivy")),good.copy(features=setOf("inventory")),
            good.copy(ivyCapacity=10),good.copy(requiredEnergy=5),good.copy(stage=2),good.copy(energy=2),
            good.copy(tasks=setOf(" ")),good.copy(claimedStages=listOf("unknown")))
        val before=file.readBytes()
        invalid.forEach { snapshot ->
            try { FileProgressionRepository(file).save(snapshot); fail("Accepted invalid snapshot") } catch (_: IllegalArgumentException) { }
        }
        assertArrayEquals(before,file.readBytes())
    }

    @Test fun failedWritesDoNotPublishChargeDedupeOrUnlockAndCanRetry() {
        var failWrites=true
        var saved: ProgressionCheckpoint?=null
        val repository=object: ProgressionRepository {
            override fun load()=saved
            override fun save(checkpoint: ProgressionCheckpoint) {
                if(failWrites) throw java.io.IOException("disk unavailable")
                saved=checkpoint
            }
        }
        val rewards=ProductivityRewards(repository=repository)
        assertFalse(charge(rewards,"a")); assertEquals(0,rewards.state.value.bottle!!.energy)
        assertTrue(rewards.rewardedTaskIds().isEmpty())
        failWrites=false; assertTrue(charge(rewards,"a")); assertNull(rewards.storageError.value)
        failWrites=true; assertEquals(PlantRewardClaimResult.StorageUnavailable,claim(rewards))
        assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
        assertFalse(PlantTypes.PomodoroPlant in rewards.state.value.unlockedPlants)
        failWrites=false; assertTrue(claim(rewards) is PlantRewardClaimResult.Granted)
        assertEquals(2,ProductivityRewards(repository=repository).state.value.bottle!!.rewardStage)
    }

    @Test fun abandonedTemporaryFileDoesNotOverrideCommittedSnapshot() {
        charge(owner(),"a")
        File(file.path+".tmp").writeText("interrupted candidate")
        assertTrue(owner().state.value.bottle!!.awaitingRewardClaim)
        assertTrue(claim(owner()) is PlantRewardClaimResult.Granted)
        assertFalse(File(file.path+".tmp").exists())
    }

    @Test fun oversizedOrTruncatedFilesArePreservedAndBlocked() {
        for (bytes in listOf(byteArrayOf(1,2),ByteArray(FileProgressionRepository.MAX_BYTES+1))) {
            file.writeBytes(bytes)
            assertNotNull(owner().storageError.value)
            assertFalse(charge(owner(),"a")); assertArrayEquals(bytes,file.readBytes())
        }
    }

    @Test fun concurrentSpaceCallbacksShareOneDurableTransaction() {
        val rewards=owner()
        val threads=List(12) { Thread { repeat(10) { charge(rewards,"same-task") } } }
        threads.forEach(Thread::start); threads.forEach(Thread::join)
        assertEquals(setOf("same-task"),owner().rewardedTaskIds())
        assertEquals(1,owner().state.value.bottle!!.energy)
        val claims=List(8) { Thread { rewards.claimReward(PlantRewardConfiguration.PomodoroStageId) } }
        claims.forEach(Thread::start); claims.forEach(Thread::join)
        assertEquals(setOf(PlantRewardConfiguration.PomodoroStageId),owner().state.value.claimedStageIds)
        assertEquals(0,owner().state.value.bottle!!.energy)
    }
}
