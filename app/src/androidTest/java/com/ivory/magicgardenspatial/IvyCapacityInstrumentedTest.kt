package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real native stems/foliage/reverse clocks offscreen. Overrides touch only this fixture's resolver. */
@RunWith(AndroidJUnit4::class)
class IvyCapacityInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val app=inst.targetContext
    private fun path(id:Long)=IvyPath(id,"capacity-wall",(0..100).map {
        val x=it*.01f;SurfacePoint(x,.035f*kotlin.math.sin(x*3f)+id*.025f,0f)
    })
    private inner class Fixture(val rewards:ProductivityRewards=ProductivityRewards(),var override:Int?=null) {
        lateinit var root:Entity
        lateinit var renderer:IvyStemRenderer
        var paths=emptyList<IvyPath>()
        var now=0L
        var maxRetractions=0
        var protectDeveloperReset=false
        var epoch="initial"
        val retention=com.ivory.magicgardenspatial.domain.developer.DeveloperIvyRetention()
        val wall=IvyWall("capacity-wall",DetectedSurface("capacity-wall",
            listOf(SurfacePoint(-2f,-2f,0f),SurfacePoint(2f,-2f,0f),SurfacePoint(2f,2f,0f),SurfacePoint(-2f,2f,0f)),
            listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
        init {
            app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
            inst.waitForIdleSync()
            inst.runOnMainSync {
                root=Entity()
                renderer=IvyStemRenderer(root,app) {
                    val limit=IvyCapacityPolicy.resolve(rewards.state.value,true,override).limit
                    if(protectDeveloperReset) retention.limit(epoch,limit,renderer.retainedIds().size) else limit
                }
            }
        }
        fun tick() {
            inst.runOnMainSync {
                val retired=renderer.render(paths,mapOf(wall.id to wall),true,now)
                paths=paths.filterNot { it.id in retired }
                maxRetractions=maxOf(maxRetractions,renderer.retractingIds().size)
                assertTrue(renderer.retractingIds().size<=2)
                assertTrue(renderer.sources().size<=12)
                assertEquals(0,renderer.leafMetrics().failed)
            }
            now+=33L;SystemClock.sleep(5)
        }
        fun until(message:String, condition:()->Boolean) {
            val deadline=SystemClock.uptimeMillis()+120_000L
            var done=false
            while(!done && SystemClock.uptimeMillis()<deadline) { tick();inst.runOnMainSync { done=condition() } }
            assertTrue(message,done)
        }
        fun settled()=renderer.retractingIds().isEmpty() && renderer.retainedIds().size==paths.size &&
            renderer.completeCount()==paths.size && renderer.leafStats().first && renderer.leafMetrics().pending==0 &&
            renderer.leafStats().second==renderer.leafStats().third
        fun close() {
            inst.runOnMainSync {
                renderer.close();renderer.close();root.destroy()
                assertEquals(0,IvyStemRenderer.liveOwners.get());assertEquals(0,IvyLeafRenderer.liveOwners.get())
            }
        }
    }
    private fun verifyCapacity(capacity:Int) {
        val f=Fixture(override=capacity)
        val progression=f.rewards.state.value
        try {
            f.paths=(1L..capacity.toLong()).map(::path)
            f.until("Initial capacity must mature with all foliage") { f.settled() }
            var oldest:com.pico.spatial.core.ecs.resource.MeshResource?=null
            var survivorScales=emptyMap<String,Float>()
            inst.runOnMainSync {
                oldest=f.root.getChildren().first { it.getName()=="IvyAuthoredStem_1" }.components[ModelComponent::class.java]!!.mesh
                survivorScales=f.renderer.instanceScales(2)
                assertEquals(capacity,f.renderer.activeCapacity())
            }
            f.paths=f.paths+path(capacity+1L)
            f.until("Overflow must admit after starting whole-stroke retraction") { capacity+1L in f.renderer.retainedIds() }
            inst.runOnMainSync {
                assertEquals((2L..capacity+1L).toList(),f.renderer.retainedIds())
                assertTrue(f.renderer.retractingIds().contains(1L));assertTrue(oldest!!.valid)
                assertEquals(survivorScales,f.renderer.instanceScales(2))
            }
            f.until("FIFO retraction cleans old foliage and new foliage matures") { f.settled() }
            inst.runOnMainSync {
                assertFalse(oldest!!.valid);assertTrue(f.renderer.instanceScales(1).isEmpty())
                assertTrue(f.renderer.retract(2,f.now));assertFalse(f.renderer.retract(2,f.now))
                assertEquals(capacity,f.renderer.activeCapacity())
                assertEquals(capacity-1,f.renderer.retainedIds().size)
            }
            f.paths=f.paths+path(capacity+2L)
            f.until("An erased slot must refill without evicting another retained stroke") { capacity+2L in f.renderer.retainedIds() }
            inst.runOnMainSync {
                assertEquals((3L..capacity+2L).toList(),f.renderer.retainedIds())
                assertTrue(f.renderer.retractingIds().all { it==2L })
            }
            f.until("Manual erase cleanup and replacement leaf growth complete") { f.settled() }
            inst.runOnMainSync {
                assertEquals(capacity,f.renderer.activeCapacity())
                assertEquals(capacity,f.renderer.completeCount())
                assertSame(progression,f.rewards.state.value)
                Log.i(RoomIvySession.TAG,"IVY_CAPACITY_NATIVE limit=$capacity retained=${f.renderer.retainedIds()} maxRetractions=${f.maxRetractions} visibleLeaves=${f.renderer.leafMetrics().visible} progressionUnchanged=true")
            }
        } finally { f.close() }
    }
    @Test fun capacityTwoThirdStrokeFifoAndManualErase() = verifyCapacity(2)
    @Test fun capacityThreeFourthStrokeFifoAndManualErase() = verifyCapacity(3)
    @Test fun capacityTenEleventhStrokeFifoAndManualErase() = verifyCapacity(10)

    @Test fun developerResetPreservesExistingNativeStrokesUntilManualErase() {
        val f=Fixture(override=3);f.protectDeveloperReset=true
        try {
            f.paths=(1L..3L).map(::path);f.until("Three retained strokes mature") {f.settled()}
            val before=f.renderer.instanceScales(2)
            f.epoch="reset";f.override=2
            repeat(8) {f.tick()}
            inst.runOnMainSync {
                assertEquals(listOf(1L,2L,3L),f.renderer.retainedIds());assertTrue(f.renderer.retractingIds().isEmpty())
                assertEquals(before,f.renderer.instanceScales(2));assertTrue(f.retention.retainingExcess)
                assertTrue(f.renderer.retract(1,f.now))
            }
            f.until("Manual erase releases the protected excess slot") {f.settled()}
            inst.runOnMainSync {
                assertEquals(listOf(2L,3L),f.renderer.retainedIds());assertEquals(2,f.renderer.activeCapacity())
                assertFalse(f.retention.retainingExcess)
            }
        } finally {f.close()}
    }

    @Test fun liveDecreaseDrainsOldestWithTwoRetiringSlotsAndDefersNewAdmission() {
        val f=Fixture(override=10)
        try {
            f.paths=(1L..10).map(::path);f.until("Ten mature strokes") { f.settled() }
            val progression=f.rewards.state.value
            f.override=2;f.paths=f.paths+path(11)
            f.tick()
            inst.runOnMainSync {
                assertEquals(2,f.renderer.activeCapacity())
                assertEquals(listOf(1L,2L),f.renderer.retractingIds())
                assertEquals((3L..10).toList(),f.renderer.retainedIds())
                assertFalse(11L in f.renderer.retainedIds())
            }
            f.until("Decrease and deferred FIFO admission finish without abrupt resource destruction") {
                f.renderer.retainedIds()==listOf(10L,11L) && f.settled()
            }
            assertSame(progression,f.rewards.state.value)
            assertEquals(2,f.maxRetractions)
        } finally { f.close() }
    }

    @Test fun designerClaimUpgradesLiveRendererWithoutResettingExistingStrokes() {
        val rewards=ProductivityRewards(PlantRewardConfiguration(listOf(
            PlantRewardStage("capacity_three",3,listOf(PlantReward.UpgradeMagicIvyCapacity(3))))))
        fun claim() {
            val stage=rewards.state.value.currentStage!!
            repeat(stage.requiredEnergy) { rewards.accept(ProductivityRewardEvent.TaskCompleted("${stage.id}-$it")) }
            rewards.claimReward(stage.id)
        }
        claim();claim()
        val f=Fixture(rewards)
        try {
            f.paths=listOf(path(1),path(2));f.until("Two progression-controlled strokes") { f.settled() }
            inst.runOnMainSync { assertEquals(2,f.renderer.activeCapacity()) }
            claim();f.tick()
            inst.runOnMainSync { assertEquals(3,f.renderer.activeCapacity());assertEquals(listOf(1L,2L),f.renderer.retainedIds()) }
            f.paths=f.paths+path(3);f.until("Upgraded third slot matures without eviction") { f.settled() }
            inst.runOnMainSync { assertEquals(listOf(1L,2L,3L),f.renderer.retainedIds()) }
            f.paths=f.paths+path(4);f.until("Fourth stroke uses upgraded FIFO") { f.renderer.retainedIds()==listOf(2L,3L,4L) && f.settled() }
        } finally { f.close() }
    }

    @Test fun jsonRewardClaimsSetTwoThenAddOneImmediatelyAndPersistWithNativeFifo() {
        val dir=java.io.File(app.cacheDir,"json-ivy-${java.util.UUID.randomUUID()}").apply {mkdirs()}
        val config=app.assets.open("config/magic-tree-rewards.json").use {
            com.ivory.magicgardenspatial.data.repository.RewardTableCodec().decode(it.readBytes())
        }
        val file=java.io.File(dir,"progression.bin")
        val rewards=ProductivityRewards(config,com.ivory.magicgardenspatial.data.repository.FileProgressionRepository(file,config))
        fun claimCurrent() {
            val stage=rewards.state.value.currentStage!!
            repeat(stage.requiredEnergy) {rewards.accept(ProductivityRewardEvent.TaskCompleted("${stage.id}-$it"))}
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
        claimCurrent();claimCurrent()
        val f=Fixture(rewards)
        try {
            f.paths=listOf(path(1),path(2));f.until("JSON SET 2 admits two growing strokes") {f.settled()}
            inst.runOnMainSync {assertEquals(2,f.renderer.activeCapacity())}
            rewards.accept(ProductivityRewardEvent.SessionEnded("focus-json",com.ivory.magicgardenspatial.domain.timer.SessionType.Focus,EndReason.Stopped))
            rewards.accept(ProductivityRewardEvent.SessionEnded("rest-json",com.ivory.magicgardenspatial.domain.timer.SessionType.ShortBreak,EndReason.Completed))
            f.tick();inst.runOnMainSync {assertEquals(2,f.renderer.activeCapacity())}
            // v1.1 review round 2: the Mushroom Cluster gift now sits between Magic Ivy and capacity +1; it leaves capacity at 2.
            val gift=rewards.state.value.currentStage!!
            assertEquals("gift_mushroom_cluster",gift.id)
            // 2026-12-05 curve: the gift needs 3; the two sessions above may not fill it.
            var extra=0
            while(rewards.state.value.bottle!!.energy<gift.requiredEnergy) rewards.accept(ProductivityRewardEvent.TaskCompleted("gift-json-${extra++}"))
            assertTrue(rewards.claimReward(gift.id) is PlantRewardClaimResult.Granted)
            f.tick();inst.runOnMainSync {assertEquals(2,f.renderer.activeCapacity())}
            val plus=rewards.state.value.currentStage!!
            repeat(plus.requiredEnergy) {rewards.accept(ProductivityRewardEvent.TaskCompleted("${plus.id}-json-$it"))}
            val stage=plus.id
            assertTrue(rewards.claimReward(stage) is PlantRewardClaimResult.Granted)
            f.tick() // Existing render tick reads the same authoritative state; no scene reconstruction.
            inst.runOnMainSync {assertEquals(3,f.renderer.activeCapacity());assertEquals(listOf(1L,2L),f.renderer.retainedIds())}
            f.paths=f.paths+path(3);f.until("JSON ADD 1 gives third free slot") {f.settled()}
            inst.runOnMainSync {assertEquals(listOf(1L,2L,3L),f.renderer.retainedIds())}
            f.paths=f.paths+path(4);f.until("JSON capacity 3 retracts oldest whole stroke") {f.renderer.retainedIds()==listOf(2L,3L,4L) && f.settled()}
            val restored=ProductivityRewards(config,com.ivory.magicgardenspatial.data.repository.FileProgressionRepository(file,config))
            assertEquals(3,restored.state.value.ivyCapacity)
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,restored.claimReward(stage))
        } finally {f.close();dir.deleteRecursively()}
    }
}
