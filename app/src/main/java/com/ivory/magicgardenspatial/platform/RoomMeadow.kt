package com.ivory.magicgardenspatial.platform

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ivory.magicgardenspatial.data.repository.RoomMeadowSettingFile
import java.io.File

/**
 * v1.1 "Room meadow: On / Off" (settings page): Off hides the Magic Meadow round the Magic Tree in the ROOM garden
 * only. The Immersive Garden always shows it. Display only: the meadow's growth is not affected.
 */
object RoomMeadow {
    var on by mutableStateOf(true); private set
    @Volatile private var store: RoomMeadowSettingFile? = null

    /** Main thread, once, before any UI. */
    fun install(context: Context) {
        val file = RoomMeadowSettingFile(File(context.filesDir, RoomMeadowSettingFile.FILE))
        val loaded = file.load()
        store = file; on = loaded.on
        Log.i("MagicGardenMeadow", "ROOM_MEADOW_LOADED source=${loaded.javaClass.simpleName} on=$on writable=${loaded.writable}")
    }

    /** Applies at once; saved when the file can be written. @return whether it was saved. */
    fun set(next: Boolean): Boolean {
        if (next == on) return true
        on = next
        val saved = store?.save(next) == true
        Log.i("MagicGardenMeadow", "ROOM_MEADOW_SET on=$next saved=$saved")
        return saved
    }

    /** Whether the meadow is shown in a garden of this kind. */
    fun shownIn(immersive: Boolean): Boolean = immersive || on
}
