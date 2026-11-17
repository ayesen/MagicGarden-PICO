package com.ivory.magicgardenspatial

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RewardTableInstrumentedTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private fun text()=context.assets.open("config/magic-tree-rewards.json").bufferedReader().use {it.readText()}
    private fun fixture(block:(File)->Unit) {
        val dir=File(context.cacheDir,"reward-table-${UUID.randomUUID()}").apply {mkdirs()}
        try {block(dir)} finally {dir.deleteRecursively()}
    }
    private fun owner(file:File,config:PlantRewardConfiguration)=ProductivityRewards(config,FileProgressionRepository(file,config))
    private fun charge(o:ProductivityRewards,id:String)=o.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun claim(o:ProductivityRewards) {
        val stage=o.state.value.currentStage!!
        repeat(stage.requiredEnergy) {charge(o,"${stage.id}-$it")}
        assertTrue(o.claimReward(stage.id) is PlantRewardClaimResult.Granted)
    }

    @Test fun bundledTableHasFixedTodoTutorialAndNoTransitionDoubleCharge()=fixture {dir ->
        val config=RewardTableCodec().decode(text());var rewards=owner(File(dir,"state"),config)
        assertSame(FixedTutorial.Pomodoro,config.stages.first())
        assertEquals(1,rewards.state.value.seedQuantities[PlantTypes.ToDoTree])
        val session=ProductivityRewardEvent.SessionEnded("early",SessionType.Focus,EndReason.Completed)
        rewards.accept(session);assertEquals(0,rewards.state.value.bottle!!.energy)
        charge(rewards,"first");charge(rewards,"extra")
        rewards.claimReward(FixedTutorial.Pomodoro.id)
        rewards=owner(File(dir,"state"),config)
        assertTrue(rewards.state.value.tutorialCompleted)
        assertEquals(0,rewards.state.value.bottle!!.energy)
        assertFalse(charge(rewards,"first"));assertFalse(charge(rewards,"extra"));assertFalse(rewards.accept(session))
        claim(rewards);assertEquals(2,rewards.state.value.ivyCapacity)
        claim(rewards);assertEquals(3,owner(File(dir,"state"),config).state.value.ivyCapacity)
    }

    @Test fun nativeReceiptAndQuantityPersistenceIgnoreEditsToClaimedAndPendingDefinitions()=fixture {dir ->
        val bundled=RewardTableCodec().decode(text())
        val original=PlantRewardConfiguration.fromRewardTable(bundled.stages.drop(1)+PlantRewardStage("seed_bundle",1,
            listOf(PlantReward.GrantSeeds(PlantTypes.PomodoroPlant,2),PlantReward.GrantSeeds(PlantTypes.ToDoTree,3))))
        val file=File(dir,"state");var rewards=owner(file,original)
        claim(rewards);claim(rewards)
        val edited=RewardTableCodec().decode(text().replace("\"capacity\": 2","\"capacity\": 4").replace("\"increment\": 1","\"increment\": 2"))
        val changed=PlantRewardConfiguration.fromRewardTable(edited.stages.drop(1)+original.stages.last())
        val bytes=file.readBytes();rewards=owner(file,changed)
        assertArrayEquals(bytes,file.readBytes());assertEquals(2,rewards.state.value.ivyCapacity)
        claim(rewards);assertEquals(3,rewards.state.value.ivyCapacity) // Pinned ADD 1, not edited ADD 2.
        claim(rewards);rewards=owner(file,changed)
        assertEquals(2,rewards.state.value.seedQuantities[PlantTypes.PomodoroPlant])
        assertEquals(4,rewards.state.value.seedQuantities[PlantTypes.ToDoTree])
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,rewards.claimReward("seed_bundle"))
    }

    @Test fun invalidJsonAndCorruptNativeSaveFailClosedWithoutTouchingOtherData()=fixture {dir ->
        assertThrows(IllegalArgumentException::class.java) {RewardTableCodec().decode(text().replace("\"increment\": 1","\"increment\": 9"))}
        val config=RewardTableCodec().decode(text());val file=File(dir,"state")
        charge(owner(file,config),"first")
        val bytes=file.readBytes().also {it[15]=(it[15].toInt() xor 1).toByte()};file.writeBytes(bytes)
        val other=File(dir,"tasks").apply {writeText("unchanged")}
        val blocked=owner(file,config)
        assertNotNull(blocked.storageError.value);assertFalse(charge(blocked,"second"))
        assertEquals(PlantRewardClaimResult.StorageUnavailable,blocked.claimReward(FixedTutorial.Pomodoro.id))
        assertArrayEquals(bytes,file.readBytes());assertEquals("unchanged",other.readText())
    }

    /** Cache-only seed/verify/complete phases can be run in distinct instrumentation processes. */
    @Test fun jsonRestartProbe() {
        val args=InstrumentationRegistry.getArguments()
        val phase=args.getString("rewardTableProbe")
        val id=args.getString("probeId") ?: UUID.randomUUID().toString()
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        val file=File(context.cacheDir,"json-restart-$id.bin")
        val original=RewardTableCodec().decode(text())
        val edited=RewardTableCodec().decode(text().replace("\"capacity\": 2","\"capacity\": 4").replace("\"increment\": 1","\"increment\": 2"))
        fun seed() {
            check(!file.exists())
            val o=owner(file,original)
            o.accept(ProductivityRewardEvent.SessionEnded("early-session",SessionType.Focus,EndReason.Completed))
            claim(o);claim(o);charge(o,"json-partial")
            assertEquals(2,o.state.value.ivyCapacity);assertEquals(1,o.state.value.bottle!!.energy)
        }
        fun verify() {
            check(file.exists());val bytes=file.readBytes();val o=owner(file,edited)
            assertNull(o.storageError.value);assertEquals(2,o.state.value.ivyCapacity)
            assertEquals(1,o.state.value.bottle!!.energy);assertEquals(2,o.state.value.bottle!!.requiredEnergy)
            assertFalse(charge(o,"json-partial"));assertFalse(charge(o,"unlock_pomodoro-0"))
            assertFalse(o.accept(ProductivityRewardEvent.SessionEnded("early-session",SessionType.Focus,EndReason.Completed)))
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,o.claimReward(PlantRewardConfiguration.IvyStageId))
            assertArrayEquals(bytes,file.readBytes())
        }
        fun complete() {
            verify();val o=owner(file,edited);charge(o,"json-final")
            assertTrue(o.claimReward("ivy_capacity_plus_one") is PlantRewardClaimResult.Granted)
            assertEquals(3,owner(file,edited).state.value.ivyCapacity) // Original ADD 1 receipt, not edited ADD 2.
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner(file,edited).claimReward("ivy_capacity_plus_one"))
            check(file.delete())
        }
        when(phase) {
            "seed" -> seed()
            "verify" -> verify()
            "complete" -> complete()
            null -> try {seed();verify();complete()} finally {file.delete()}
            else -> error("Unknown probe phase")
        }
        android.util.Log.i("MagicGardenProgression","REWARD_TABLE_RESTART phase=$phase pid=${android.os.Process.myPid()} verified=true")
    }
}
