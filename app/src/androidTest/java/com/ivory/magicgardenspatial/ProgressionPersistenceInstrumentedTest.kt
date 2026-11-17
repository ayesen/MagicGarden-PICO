package com.ivory.magicgardenspatial

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProgressionPersistenceInstrumentedTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun owner(file: File, config: PlantRewardConfiguration=PlantRewardConfiguration()) =
        ProductivityRewards(config,FileProgressionRepository(file,config))
    private fun charge(rewards: ProductivityRewards,id: String) = rewards.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(rewards: ProductivityRewards) = rewards.claimReward(rewards.state.value.currentStage!!.id)
    private fun fixture(block: (File)->Unit) {
        val dir=File(context.cacheDir,"progression-test-${UUID.randomUUID()}")
        check(dir.mkdir())
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun nativeFilesPreserveTaskDedupeAndFocusRestEventsAcrossOwners() = runBlocking {
        fixture { dir -> runBlocking {
            val file=File(dir,"progression.bin")
            var rewards=owner(file)
            var tasks=TodoTaskStore(FileTodoTaskRepository(File(dir,"tasks.txt")),rewards=rewards)
            tasks.initialize()
            val task=(tasks.create("Persistence fixture") as TaskResult.Success).task!!
            tasks.toggleCompletion(task.id)
            rewards=owner(file)
            assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
            assertTrue(claim(rewards) is PlantRewardClaimResult.Granted)
            tasks=TodoTaskStore(FileTodoTaskRepository(File(dir,"tasks.txt")),rewards=rewards)
            tasks.initialize(); tasks.toggleCompletion(task.id); tasks.toggleCompletion(task.id)
            assertEquals(0,rewards.state.value.bottle!!.energy)
            var now=0L
            var timer=PomodoroSession(FileTimerRepository(File(dir,"timer.txt")),MonotonicClock { now },PomodoroConfig.TenSecondTest,rewards)
            timer.select(SessionType.Focus); timer.start(); timer.stop()
            rewards=owner(file)
            assertEquals(1,rewards.state.value.bottle!!.energy)
            timer=PomodoroSession(FileTimerRepository(File(dir,"timer.txt")),MonotonicClock { now },PomodoroConfig.TenSecondTest,rewards)
            timer.snapshot(); assertEquals(1,rewards.state.value.bottle!!.energy)
            timer.select(SessionType.ShortBreak); timer.start(); now=10_000L; timer.snapshot()
            assertTrue(owner(file).state.value.bottle!!.awaitingRewardClaim)
            assertTrue(claim(owner(file)) is PlantRewardClaimResult.Granted)
            val restored=owner(file)
            assertEquals(2,restored.state.value.ivyCapacity)
            assertTrue(restored.state.value.completed)
            assertTrue(ProgressionFeatures.Inventory in restored.state.value.unlockedFeatures)
            assertTrue(ProgressionFeatures.PlantCollection in restored.state.value.unlockedFeatures)
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,restored.claimReward(PlantRewardConfiguration.IvyStageId))
        } }
    }

    @Test fun nativeCapacityUpgradeSurvivesRepeatedReopen() = fixture { dir ->
        val config=PlantRewardConfiguration(listOf(PlantRewardStage("ivy_ten",3,listOf(PlantReward.UpgradeMagicIvyCapacity(10)))))
        val file=File(dir,"progression.bin")
        var rewards=owner(file,config)
        charge(rewards,"one"); claim(rewards); charge(rewards,"two"); charge(rewards,"three"); claim(rewards)
        repeat(3) { charge(rewards,"upgrade-$it") }; claim(rewards)
        repeat(10) {
            rewards=owner(file,config)
            assertEquals(10,rewards.state.value.ivyCapacity)
            assertTrue(rewards.state.value.completed)
            assertFalse(charge(rewards,"upgrade-0"))
        }
    }

    @Test fun nativeCorruptionPreservesPrimaryAndUnrelatedFiles() = fixture { dir ->
        val file=File(dir,"progression.bin")
        charge(owner(file),"a")
        val broken=file.readBytes().also { it[10]=(it[10].toInt() xor 1).toByte() }; file.writeBytes(broken)
        val other=File(dir,"timer.txt").apply { writeText("unchanged") }
        val rewards=owner(file)
        assertNotNull(rewards.storageError.value)
        assertFalse(charge(rewards,"b"))
        assertEquals(PlantRewardClaimResult.StorageUnavailable,rewards.claimReward(PlantRewardConfiguration.PomodoroStageId))
        assertArrayEquals(broken,file.readBytes()); assertEquals("unchanged",other.readText())
    }

    @Test fun applicationExposesOneRestoredOwnerForBothSpaces() {
        val application=context.applicationContext as SpatialApplication
        assertSame(application.productivityRewards,application.productivityRewards)
        assertNull(application.productivityRewards.storageError.value)
        assertNull(com.ivory.magicgardenspatial.platform.DeveloperFeatures.ivyCapacityOverride)
    }

    /** Optional multi-instrumentation probe: fixed fixture is in cache, never player files or owner. */
    @Test fun processRestartProbe() {
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("progressionProbe")
        val id=args.getString("probeId") ?: UUID.randomUUID().toString()
        require(id.matches(Regex("[a-zA-Z0-9-]+")))
        val file=File(context.cacheDir,"progression-restart-$id.bin")
        fun seed() {
            check(!file.exists())
            val rewards=owner(file)
            charge(rewards,"first"); claim(rewards); charge(rewards,"second")
            assertEquals(1,rewards.state.value.bottle!!.energy)
        }
        fun verify() {
            check(file.exists())
            val bytes=file.readBytes()
            val rewards=owner(file)
            assertEquals(2,rewards.state.value.bottle!!.rewardStage)
            assertEquals(1,rewards.state.value.bottle!!.energy)
            assertFalse(charge(rewards,"first")); assertFalse(charge(rewards,"second"))
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,rewards.claimReward(PlantRewardConfiguration.PomodoroStageId))
            assertArrayEquals(bytes,file.readBytes())
        }
        when(phase) {
            "seed" -> seed()
            "verify" -> verify()
            "cleanup" -> { verify(); check(file.delete()) }
            null -> try { seed(); verify() } finally { file.delete() }
            else -> error("Unknown progression probe phase")
        }
        android.util.Log.i("MagicGardenProgression","PROGRESSION_RESTART_PROBE phase=$phase pid=${android.os.Process.myPid()} verified=true")
    }
}
