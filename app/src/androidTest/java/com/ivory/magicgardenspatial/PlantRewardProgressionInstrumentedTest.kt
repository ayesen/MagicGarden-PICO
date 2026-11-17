package com.ivory.magicgardenspatial

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.domain.todo.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Production event sources and native atomic files in an isolated cache fixture, never player saves. */
@RunWith(AndroidJUnit4::class)
class PlantRewardProgressionInstrumentedTest {
    @Test fun taskAndFocusEventsFeedOneExplicitClaimProgression() = runBlocking {
        val directory=File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,"reward-test-${UUID.randomUUID()}")
        check(directory.mkdir())
        try {
            val rewards=ProductivityRewards()
            val tasks=TodoTaskStore(FileTodoTaskRepository(File(directory,"tasks.txt")),rewards=rewards)
            tasks.initialize()
            val task=(tasks.create("Isolated reward task") as TaskResult.Success).task!!
            tasks.toggleCompletion(task.id)
            assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
            assertFalse(PlantTypes.PomodoroPlant in rewards.state.value.unlockedPlants)
            assertTrue(rewards.claimReward(PlantRewardConfiguration.PomodoroStageId) is PlantRewardClaimResult.Granted)
            tasks.toggleCompletion(task.id); tasks.toggleCompletion(task.id)
            assertEquals(0,rewards.state.value.bottle!!.energy)
            var now=0L
            val timer=PomodoroSession(FileTimerRepository(File(directory,"timer.txt")),MonotonicClock { now },
                PomodoroConfig.TenSecondTest,rewards)
            timer.select(SessionType.Focus); timer.start(); timer.stop()
            assertEquals(1,rewards.state.value.bottle!!.energy)
            timer.start(); now=10_000L; timer.snapshot(); timer.stop()
            assertTrue(rewards.state.value.bottle!!.awaitingRewardClaim)
            assertTrue(rewards.claimReward(PlantRewardConfiguration.IvyStageId) is PlantRewardClaimResult.Granted)
            assertEquals(2,rewards.state.value.ivyCapacity)
            assertTrue(rewards.state.value.completed)
            assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),rewards.state.value.unlockedFeatures)
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,rewards.claimReward(PlantRewardConfiguration.IvyStageId))
        } finally { directory.deleteRecursively() }
    }
}
