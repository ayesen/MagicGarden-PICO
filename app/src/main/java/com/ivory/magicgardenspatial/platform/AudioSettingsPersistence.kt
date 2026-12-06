package com.ivory.magicgardenspatial.platform

import android.content.Context
import android.util.Log
import com.ivory.magicgardenspatial.data.repository.AudioSettingsFile
import com.ivory.magicgardenspatial.domain.audio.GardenAudio
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * v1.1: restores the player's sound setting at app start and saves every later change (the menu's Sound
 * button and the DEV audio controls change the same setting). Never throws; a storage problem leaves the
 * setting working for this run.
 */
internal object AudioSettingsPersistence {
    private const val TAG = "MagicGardenAudio"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var installed = false
    /** Test/diagnostic: settings written to the file in this process. */
    val saved = AtomicInteger()

    @Synchronized fun install(context: Context) {
        if (installed) return
        installed = true
        try {
            val store = AudioSettingsFile(File(context.filesDir, AudioSettingsFile.FILE))
            val loaded = store.load()
            GardenAudio.player.restore(loaded.settings)
            Log.i(TAG, "AUDIO_SETTINGS_LOADED source=${loaded.javaClass.simpleName} muted=${loaded.settings.muted} " +
                "volume=${loaded.settings.volume} writable=${loaded.writable}" + if (loaded is AudioSettingsFile.Loaded.Unreadable) " reason=${loaded.reason}" else "")
            // The first value is the restored one; only later changes are written, newest last.
            scope.launch {
                GardenAudio.player.settings.drop(1).collect { settings ->
                    val ok = store.save(settings)
                    if (ok) saved.incrementAndGet()
                    Log.i(TAG, "AUDIO_SETTINGS_SAVED ok=$ok muted=${settings.muted} volume=${settings.volume}")
                }
            }
        } catch (e: Exception) { Log.w(TAG, "AUDIO_SETTINGS_INSTALL_FAILED", e) }
    }
}
