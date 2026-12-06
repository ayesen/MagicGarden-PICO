package com.ivory.magicgardenspatial.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoomMeadowSettingFileTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file() = File(folder.root, RoomMeadowSettingFile.FILE)

    @Test fun missingFileMeansOnAndNothingIsWrittenUntilTheSettingChanges() {
        val store = RoomMeadowSettingFile(file())
        assertEquals(RoomMeadowSettingFile.Loaded.Missing, store.load())
        assertTrue(RoomMeadowSettingFile.Loaded.Missing.on); assertFalse(file().exists())
    }

    @Test fun theChoiceIsSavedAndReadBack() {
        val store = RoomMeadowSettingFile(file())
        assertTrue(store.save(false))
        assertEquals("version=1\nmeadow=off\n", file().readText())
        assertEquals(RoomMeadowSettingFile.Loaded.Saved(false), RoomMeadowSettingFile(file()).load())
        assertTrue(store.save(true))
        assertEquals(RoomMeadowSettingFile.Loaded.Saved(true), RoomMeadowSettingFile(file()).load())
        assertFalse(File(folder.root, RoomMeadowSettingFile.FILE + ".tmp").exists())
    }

    @Test fun anUnreadableOrFutureFileMeansOnAndIsKeptAsItIs() {
        for (text in listOf("version=2\nmeadow=off\n", "meadow=off\n", "version=1\nmeadow=maybe\n", "version=1\nmeadow=off\nextra=1\n", "garbage")) {
            file().writeText(text)
            val store = RoomMeadowSettingFile(file())
            val loaded = store.load()
            assertTrue(text, loaded is RoomMeadowSettingFile.Loaded.Unreadable && loaded.on && !loaded.writable)
            assertFalse("not overwritten", store.save(false))
            assertEquals(text, file().readText())
        }
    }
}
