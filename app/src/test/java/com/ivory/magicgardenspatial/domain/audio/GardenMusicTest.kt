package com.ivory.magicgardenspatial.domain.audio

import com.ivory.magicgardenspatial.data.repository.AudioSettingsFile
import com.ivory.magicgardenspatial.ui.hud.MainHudSound
import java.util.Random
import org.junit.Assert.*
import org.junit.Test

/** v1.1: takes and pitch of repeated sounds, the garden music rule and the saved Music setting. */
class GardenMusicTest {
    // --- Takes ---

    @Test fun pickUpAndReleaseHaveThreeTakesAndASmallRateSpread() {
        for (sound in listOf(GardenSound.PickUp, GardenSound.Release)) {
            assertEquals(3, sound.variants)
            assertEquals(0.05f, sound.rateSpread, 0f)
            assertEquals(listOf("${sound.asset}_1", "${sound.asset}_2", "${sound.asset}_3"), sound.assets)
        }
        for (sound in GardenSound.entries - setOf(GardenSound.PickUp, GardenSound.Release)) {
            assertEquals(listOf(sound.asset), sound.assets)
            assertEquals(0f, sound.rateSpread, 0f)
        }
    }

    @Test fun theSameTakeNeverPlaysTwiceInARowAndAllTakesAreUsed() {
        for (seed in 0L until 20L) {
            val variation = SoundVariation(Random(seed))
            var previous = -1
            val seen = mutableSetOf<Int>()
            repeat(200) {
                val choice = variation.next(GardenSound.PickUp)
                assertTrue(choice.variant in 0 until 3)
                assertNotEquals("seed $seed", previous, choice.variant)
                assertTrue(choice.rate in 0.95f..1.05f)
                previous = choice.variant; seen += choice.variant
            }
            assertEquals(setOf(0, 1, 2), seen)
        }
    }

    @Test fun theRateVariesAndSingleTakeSoundsPlayUnchanged() {
        val variation = SoundVariation(Random(7))
        val rates = (1..50).map { variation.next(GardenSound.Release).rate }
        assertTrue(rates.toSet().size > 10)
        assertTrue(rates.max() - rates.min() > 0.04f)
        repeat(10) { assertEquals(SoundVariation.Choice(0, 1f), variation.next(GardenSound.Claim)) }
    }

    @Test fun eachSoundKeepsItsOwnLastTake() {
        val variation = SoundVariation(Random(3))
        var pick = variation.next(GardenSound.PickUp).variant
        var release = variation.next(GardenSound.Release).variant
        repeat(100) {
            val nextPick = variation.next(GardenSound.PickUp).variant; assertNotEquals(pick, nextPick); pick = nextPick
            val nextRelease = variation.next(GardenSound.Release).variant; assertNotEquals(release, nextRelease); release = nextRelease
        }
    }

    @Test fun thePlayerPassesTheTakeAndRateToTheEngine() {
        val calls = mutableListOf<Triple<GardenSound, Int, Float>>()
        val engine = object : AudioEngine {
            override fun play(sound: GardenSound, volume: Float) = fail("the take must be passed")
            override fun play(sound: GardenSound, volume: Float, variant: Int, rate: Float) { calls += Triple(sound, variant, rate) }
        }
        val player = GardenSoundPlayer(engine).also { it.variation = SoundVariation(Random(1)) }
        repeat(30) { assertTrue(player.play(GardenSound.PickUp)) }
        assertEquals(30, calls.size)
        for ((a, b) in calls.zipWithNext()) assertNotEquals(a.second, b.second)
        assertTrue(player.play(GardenSound.Claim))
        assertEquals(Triple(GardenSound.Claim, 0, 1f), calls.last())
    }

    @Test fun theProminentSoundsAreLouderThanTheFrequentOnes() {
        val prominent = listOf(GardenSound.Claim, GardenSound.RewardPopup, GardenSound.EnterGarden).minOf { it.gain }
        val frequent = listOf(GardenSound.PickUp, GardenSound.Release, GardenSound.TaskComplete).maxOf { it.gain }
        assertTrue(prominent > frequent)
    }

    // --- Music ---

    private class Recorder : MusicEngine {
        val calls = mutableListOf<Pair<Boolean, Float>>()
        override fun set(playing: Boolean, volume: Float) { calls += playing to volume }
    }

    @Test fun musicPlaysOnlyInTheGardenWithTheAppInFrontAndTheSettingOn() {
        var settings = AudioSettings()
        val engine = Recorder()
        val music = GardenMusic { settings }.also { it.engine = engine }
        assertFalse("not in the Workspace", music.wanted)
        music.setInGarden(true)
        assertTrue(music.wanted)
        assertEquals(true to AudioSettings.DEFAULT_VOLUME * GardenMusic.GAIN, engine.calls.last())
        music.setForeground(false); assertFalse(music.wanted)
        music.setForeground(true); assertTrue(music.wanted)
        settings = settings.copy(music = false); music.refresh(); assertFalse(music.wanted)
        settings = settings.copy(music = true); music.refresh(); assertTrue(music.wanted)
        settings = settings.copy(volume = 0f); music.refresh(); assertFalse(music.wanted)
        settings = settings.copy(volume = 1f); music.refresh()
        assertTrue(music.wanted); assertTrue(music.volume < 1f)
        music.setInGarden(false)
        assertFalse(music.wanted); assertFalse(engine.calls.last().first)
    }

    @Test fun soundOffDoesNotStopTheMusicAndMusicOffDoesNotMuteTheSounds() {
        val played = mutableListOf<GardenSound>()
        val player = GardenSoundPlayer({ sound, _ -> played += sound })
        val music = GardenMusic { player.settings.value }
        player.onSettingsChanged = music::refresh
        music.setInGarden(true)
        assertTrue("music is on by default", player.settings.value.music)
        player.setMuted(true)
        assertTrue(music.wanted); assertFalse(player.play(GardenSound.Claim))
        player.setMuted(false); player.setMusic(false)
        assertFalse(music.wanted); assertTrue(player.play(GardenSound.Claim))
        player.setMusic(true); assertTrue(music.wanted)
    }

    @Test fun anEngineFailureNeverReachesTheGame() {
        val music = GardenMusic { AudioSettings() }
        music.engine = MusicEngine { _, _ -> error("no audio device") }
        music.setInGarden(true)
        assertTrue(music.wanted)
    }

    // --- Saved setting and menu copy ---

    @Test fun theMusicSettingIsSavedAndAnOlderFileMeansMusicOn() {
        for (music in listOf(true, false)) {
            val settings = AudioSettings(muted = !music, volume = 0.3f, music = music)
            assertEquals(settings, AudioSettingsFile.decode(AudioSettingsFile.encode(settings)))
        }
        assertEquals(AudioSettings(true, 0.7f, true), AudioSettingsFile.decode("version=1\nmuted=true\nvolume=70\n"))
        assertThrows(IllegalArgumentException::class.java) { AudioSettingsFile.decode("version=1\nmuted=true\nvolume=70\nmusic=maybe\n") }
    }

    @Test fun theMenuButtonSaysTheMusicState() {
        assertEquals("Music: On", MainHudSound.musicLabel(true))
        assertEquals("Music: Off", MainHudSound.musicLabel(false))
        assertNotEquals(MainHudSound.musicDescription(true), MainHudSound.musicDescription(false))
    }
}
