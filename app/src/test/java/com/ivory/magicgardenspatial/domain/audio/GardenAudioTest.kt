package com.ivory.magicgardenspatial.domain.audio

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.ui.magictree.NourishmentController
import com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState
import com.ivory.magicgardenspatial.ui.todo.TodoPanelController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** v1.1 audio layer: the global setting, and that each game event plays its sound exactly once. */
class GardenAudioTest {
    private class Recorder : AudioEngine {
        val played = mutableListOf<Pair<GardenSound, Float>>()
        override fun play(sound: GardenSound, volume: Float) { played += sound to volume }
        fun count(sound: GardenSound) = played.count { it.first == sound }
    }
    private fun fixture(): Triple<Recorder, GardenSoundPlayer, GardenSoundCues> {
        val engine = Recorder(); val player = GardenSoundPlayer(engine)
        return Triple(engine, player, GardenSoundCues(player))
    }

    // --- Setting ---

    @Test fun defaultSettingIsAudibleAndBelowFullVolume() {
        val settings = GardenSoundPlayer().settings.value
        assertFalse(settings.muted)
        assertEquals(AudioSettings.DEFAULT_VOLUME, settings.volume, 0f)
        assertTrue(settings.volume in 0.5f..0.9f)
        assertEquals(settings.volume, settings.effectiveVolume, 0f)
    }

    @Test fun volumeScalesEverySoundByItsOwnGain() {
        val (engine, player, _) = fixture()
        player.setVolume(0.5f)
        for (sound in GardenSound.entries) assertTrue(player.play(sound))
        assertEquals(GardenSound.entries.size, engine.played.size)
        for ((sound, volume) in engine.played) {
            assertEquals(sound.name, 0.5f * sound.gain, volume, 1e-6f)
            assertTrue(volume > 0f && volume <= 1f)
        }
    }

    @Test fun muteSilencesEverythingAndKeepsTheChosenVolume() {
        val (engine, player, _) = fixture()
        player.setVolume(0.4f); player.setMuted(true)
        assertEquals(0f, player.settings.value.effectiveVolume, 0f)
        for (sound in GardenSound.entries) assertFalse(player.play(sound))
        assertTrue(engine.played.isEmpty())
        // The event is still counted, so a muted game behaves the same apart from the output.
        for (sound in GardenSound.entries) { assertEquals(1, player.firedCount(sound)); assertEquals(0, player.sentCount(sound)) }
        player.setMuted(false)
        assertEquals(0.4f, player.settings.value.volume, 0f)
        assertTrue(player.play(GardenSound.Claim))
        assertEquals(0.4f * GardenSound.Claim.gain, engine.played.single().second, 1e-6f)
    }

    @Test fun volumeIsClampedSteppedAndZeroIsSilent() {
        val (engine, player, _) = fixture()
        player.setVolume(7f); assertEquals(1f, player.settings.value.volume, 0f)
        player.setVolume(-3f); assertEquals(0f, player.settings.value.volume, 0f)
        assertFalse(player.play(GardenSound.PickUp)); assertTrue(engine.played.isEmpty())
        player.setVolume(Float.NaN); assertEquals(0f, player.settings.value.volume, 0f)
        repeat(3) { player.stepVolume(1) }; assertEquals(0.3f, player.settings.value.volume, 1e-6f)
        repeat(20) { player.stepVolume(1) }; assertEquals(1f, player.settings.value.volume, 0f)
        player.stepVolume(-1); assertEquals(0.9f, player.settings.value.volume, 1e-6f)
        assertThrows(IllegalArgumentException::class.java) { AudioSettings(volume = 1.5f) }
    }

    @Test fun aFailingEngineNeverBreaksTheGame() {
        val player = GardenSoundPlayer { _, _ -> error("audio device lost") }
        assertFalse(player.play(GardenSound.Claim))
        assertEquals(1, player.firedCount(GardenSound.Claim))
    }

    @Test fun silentEngineIsTheDefaultAndEverySoundHasAUniqueFileName() {
        assertSame(SilentAudioEngine, GardenSoundPlayer().engine)
        assertTrue(GardenSoundPlayer().play(GardenSound.Claim)) // Passed on; the silent engine drops it.
        assertEquals(GardenSound.entries.size, GardenSound.entries.map { it.asset }.toSet().size)
        for (sound in GardenSound.entries) {
            assertTrue(sound.asset.matches(Regex("[a-z][a-z_]*")))
            assertTrue(sound.gain > 0f && sound.gain <= 1f)
        }
        assertEquals(8, GardenSound.entries.size)
    }

    // --- Each event fires once ---

    @Test fun eachCueMapsToExactlyOneSound() {
        val (engine, _, cues) = fixture()
        val expected = listOf<Pair<GardenSound, () -> Unit>>(
            GardenSound.PickUp to { cues.pickedUp() },
            GardenSound.Release to { cues.released() },
            GardenSound.Claim to { cues.claimed(PlantRewardClaimResult.Granted("stage", emptyList())) },
            GardenSound.RewardPopup to { cues.rewardPopupShown(this, 1L) },
            GardenSound.EnterGarden to { cues.enteredGarden() },
            GardenSound.LeaveGarden to { cues.leftGarden() },
            GardenSound.TaskComplete to { cues.taskCompleted() },
            GardenSound.PomodoroComplete to { cues.timerChanged(TimerPhase.Running, TimerPhase.Completed) },
        )
        assertEquals(GardenSound.entries.toSet(), expected.map { it.first }.toSet())
        for ((sound, event) in expected) {
            val before = engine.played.size
            event()
            assertEquals("$sound plays once", before + 1, engine.played.size)
            assertEquals(sound, engine.played.last().first)
        }
        for (sound in GardenSound.entries) assertEquals(sound.name, 1, engine.count(sound))
    }

    @Test fun onlyAGrantedClaimSounds() {
        val (engine, _, cues) = fixture()
        cues.claimed(null); cues.claimed(PlantRewardClaimResult.AlreadyClaimed); cues.claimed(PlantRewardClaimResult.StorageUnavailable)
        assertTrue(engine.played.isEmpty())
    }

    @Test fun oneRewardPopupSoundsOnceHoweverManySpacesShowIt() {
        val (engine, _, cues) = fixture()
        val delivery = Any(); val other = Any()
        cues.rewardPopupShown(delivery, 1L); cues.rewardPopupShown(delivery, 1L) // Shared and Full observe the same notice.
        assertEquals(1, engine.count(GardenSound.RewardPopup))
        cues.rewardPopupShown(delivery, 2L); cues.rewardPopupShown(other, 1L)
        assertEquals(3, engine.count(GardenSound.RewardPopup))
    }

    @Test fun onlyASessionThatRunsToItsEndSounds() {
        val (engine, _, cues) = fixture()
        for (before in listOf(null, TimerPhase.Idle, TimerPhase.Completed)) cues.timerChanged(before, TimerPhase.Completed)
        for (after in listOf(TimerPhase.Idle, TimerPhase.Running, TimerPhase.Paused)) for (before in TimerPhase.entries) cues.timerChanged(before, after)
        assertTrue(engine.played.isEmpty())
        cues.timerChanged(TimerPhase.Paused, TimerPhase.Completed)
        assertEquals(1, engine.count(GardenSound.PomodoroComplete))
    }

    @Test fun aRealTimerSessionSoundsOnceAtCompletionAndNotWhenStopped() {
        val (engine, _, cues) = fixture()
        var now = 0L
        val memory = object : TimerRepository {
            var saved: TimerSnapshot? = null
            override fun load() = saved
            override fun save(snapshot: TimerSnapshot) { saved = snapshot }
        }
        val session = PomodoroSession(memory, MonotonicClock { now }, PomodoroConfig.TenSecondTest)
        fun step(action: PomodoroSession.() -> TimerSnapshot) { val before = session.peek().phase; cues.timerChanged(before, session.action().phase) }
        step { select(SessionType.Focus) }; step { start() }; now += 3_000; step { snapshot() }
        assertEquals(TimerPhase.Running, session.peek().phase)
        step { stop() }
        assertEquals("stopping early is silent", 0, engine.count(GardenSound.PomodoroComplete))
        step { reset() }; step { select(SessionType.Focus) }; step { start() }
        assertEquals(TimerPhase.Running, session.peek().phase)
        now += 60_000; step { snapshot() }
        assertEquals(TimerPhase.Completed, session.peek().phase)
        assertEquals(1, engine.count(GardenSound.PomodoroComplete))
        now += 5_000; step { snapshot() }; step { snapshot() }
        assertEquals("observing a finished session again is silent", 1, engine.count(GardenSound.PomodoroComplete))
    }

    // --- The real call sites that run on the JVM (they use the process-wide player; counts are compared before/after) ---

    @Test fun tickingATaskSoundsOnceAndUntickingIsSilent() = runBlocking {
        val repository = object : TodoTaskRepository {
            var tasks = emptyList<TodoTask>()
            override fun load() = TaskLoad(tasks)
            override fun restoreBackup() = load()
            override fun save(tasks: List<TodoTask>) { this.tasks = tasks }
        }
        val store = TodoTaskStore(repository, Dispatchers.Unconfined); store.initialize()
        val ui = TodoPanelController(store)
        ui.draft("Water the tree"); ui.submit()
        val id = store.state.value.tasks.single().id
        val player = GardenAudio.player
        val before = player.firedCount(GardenSound.TaskComplete)
        ui.toggle(id)
        assertEquals(before + 1, player.firedCount(GardenSound.TaskComplete))
        ui.toggle(id) // Untick.
        assertEquals(before + 1, player.firedCount(GardenSound.TaskComplete))
        ui.toggle("missing")
        assertEquals(before + 1, player.firedCount(GardenSound.TaskComplete))
    }

    @Test fun aGrantedClaimSoundsOnceAndARepeatedClaimIsSilent() = runBlocking {
        val rewards = ProductivityRewards()
        rewards.accept(ProductivityRewardEvent.TaskCompleted("task"))
        val controller = NourishmentController(rewards)
        val stage = NourishmentUiState.from(rewards.state.value, rewards.storageError.value).claimStageId!!
        val player = GardenAudio.player
        val before = player.firedCount(GardenSound.Claim)
        assertTrue(controller.claim(stage) is PlantRewardClaimResult.Granted)
        assertEquals(before + 1, player.firedCount(GardenSound.Claim))
        assertEquals(PlantRewardClaimResult.AlreadyClaimed, controller.claim(stage))
        assertEquals(before + 1, player.firedCount(GardenSound.Claim))
    }
}
