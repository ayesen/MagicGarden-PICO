package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.audio.AudioSettings
import com.ivory.magicgardenspatial.domain.audio.GardenSound
import com.ivory.magicgardenspatial.domain.audio.GardenSoundPlayer
import com.ivory.magicgardenspatial.ui.hud.MainHudSound
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class AudioSettingsFileTest {
    private fun dir(): File = Files.createTempDirectory("audio-settings").toFile()
    private fun store(dir: File) = AudioSettingsFile(File(dir, AudioSettingsFile.FILE))

    @Test fun aMissingFileMeansSoundOnAndIsNotCreatedByReading() {
        val dir = dir()
        val loaded = store(dir).load()
        assertEquals(AudioSettingsFile.Loaded.Missing, loaded)
        assertEquals(AudioSettings(), loaded.settings)
        assertFalse(loaded.settings.muted)
        assertTrue(loaded.writable)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun theSettingSurvivesARestart() {
        val dir = dir()
        assertTrue(store(dir).save(AudioSettings(muted = true, volume = 0.4f)))
        val loaded = store(dir).load()
        assertEquals(AudioSettingsFile.Loaded.Saved(AudioSettings(true, 0.4f)), loaded)
        assertTrue(store(dir).save(AudioSettings(muted = false, volume = 0.4f)))
        assertFalse(store(dir).load().settings.muted)
        assertEquals(listOf(AudioSettingsFile.FILE), dir.list()!!.toList()) // No temporary file is left.
    }

    @Test fun everyVolumeStepRoundTrips() {
        for (step in 0..10) {
            val settings = AudioSettings(step % 2 == 0, step / 10f)
            assertEquals(settings.volume, AudioSettingsFile.decode(AudioSettingsFile.encode(settings)).volume, 0.0001f)
            assertEquals(settings.muted, AudioSettingsFile.decode(AudioSettingsFile.encode(settings)).muted)
        }
    }

    @Test fun anUnreadableFileIsKeptAndNeverOverwritten() {
        for (text in listOf("", "garbage", "version=2\nmuted=true\nvolume=70\n", "version=1\nmuted=yes\nvolume=70\n",
            "version=1\nmuted=true\nvolume=170\n", "version=1\nmuted=true\n", "version=1\nmuted=true\nvolume=70\nextra=1\n",
            "version=1\nmuted=true\nmuted=false\nvolume=70\n")) {
            val dir = dir()
            val file = File(dir, AudioSettingsFile.FILE).apply { writeText(text) }
            val store = store(dir)
            val loaded = store.load()
            assertTrue("accepted: $text", loaded is AudioSettingsFile.Loaded.Unreadable)
            assertEquals(AudioSettings(), loaded.settings)
            assertFalse(store.save(AudioSettings(muted = true)))
            assertFalse(store(dir).save(AudioSettings(muted = true))) // Also without a load call first.
            assertEquals(text, file.readText())
        }
    }

    @Test fun aRestoredMuteSilencesThePlayerAndCanBeTurnedBackOn() {
        var played = 0
        val player = GardenSoundPlayer { _, _ -> played++ }
        player.restore(AudioSettings(muted = true, volume = 0.5f))
        assertFalse(player.play(GardenSound.Claim))
        assertEquals(0, played)
        player.setMuted(false)
        assertTrue(player.play(GardenSound.Claim))
        assertEquals(1, played)
        assertEquals(0.5f, player.settings.value.volume, 0.0001f)
    }

    @Test fun theMenuButtonSaysTheCurrentState() {
        assertEquals("Sound: On", MainHudSound.label(false))
        assertEquals("Sound: Off", MainHudSound.label(true))
        assertNotEquals(MainHudSound.description(false), MainHudSound.description(true))
    }
}
