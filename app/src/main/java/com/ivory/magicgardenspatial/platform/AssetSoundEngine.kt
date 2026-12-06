package com.ivory.magicgardenspatial.platform

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.util.Log
import com.ivory.magicgardenspatial.domain.audio.AudioEngine
import com.ivory.magicgardenspatial.domain.audio.GardenAudio
import com.ivory.magicgardenspatial.domain.audio.GardenSound
import java.util.concurrent.ConcurrentHashMap

/**
 * v1.1: plays the short, non-spatial sound effects found in `assets/audio/` through Android's SoundPool
 * (the SDK documentation recommends SoundPool for short UI sounds that need no spatial processing).
 * A sound without a file stays silent. No file at all: no SoundPool is created and the silent engine stays.
 * A sound with several takes loads `<name>_1`, `<name>_2`, …; the take and the rate come from the player.
 */
internal class AssetSoundEngine private constructor(private val pool: SoundPool) : AudioEngine {
    private val ids = ConcurrentHashMap<Pair<GardenSound, Int>, Int>()
    private val loaded = ConcurrentHashMap.newKeySet<Int>()
    init { pool.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded += id else Log.w(TAG, "AUDIO_LOAD_FAILED id=$id status=$status") } }
    override fun play(sound: GardenSound, volume: Float) = play(sound, volume, 0, 1f)
    override fun play(sound: GardenSound, volume: Float, variant: Int, rate: Float) {
        val id = ids[sound to variant] ?: ids[sound to 0] ?: return
        if (id in loaded) pool.play(id, volume, volume, 1, 0, rate.coerceIn(0.5f, 2f))
    }

    companion object {
        private const val TAG = "MagicGardenAudio"
        private const val FOLDER = "audio"
        private val EXTENSIONS = listOf("ogg", "wav", "mp3")
        /** The file for one take ([asset] has no extension) among [names], by extension priority; null when there is none. */
        internal fun fileFor(asset: String, names: Collection<String>): String? =
            EXTENSIONS.map { "$asset.$it" }.firstOrNull { it in names }
        /** Every packaged take of every sound: (sound, take index) to file name. */
        internal fun filesFor(names: Collection<String>): List<Pair<Pair<GardenSound, Int>, String>> =
            GardenSound.entries.flatMap { sound -> sound.assets.mapIndexedNotNull { index, asset -> fileFor(asset, names)?.let { (sound to index) to it } } }

        /** Installs the engine into [GardenAudio] when at least one sound file is packaged. Never throws. */
        fun install(context: Context) {
            val names = runCatching { context.assets.list(FOLDER)?.toSet() }.getOrNull().orEmpty()
            val files = filesFor(names)
            if (files.isEmpty()) { Log.i(TAG, "AUDIO_ENGINE silent files=0"); return }
            runCatching {
                val pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
                // The load listener is set before the first load starts.
                val engine = AssetSoundEngine(pool)
                for ((key, file) in files) runCatching { context.assets.openFd("$FOLDER/$file").use { engine.ids[key] = pool.load(it, 1) } }
                    .onFailure { Log.w(TAG, "AUDIO_OPEN_FAILED file=$file reason=${it.message}") }
                GardenAudio.player.engine = engine
                Log.i(TAG, "AUDIO_ENGINE soundpool files=${engine.ids.size} sounds=${engine.ids.keys.map { it.first }.toSet().size} of ${GardenSound.entries.size}")
            }.onFailure { Log.w(TAG, "AUDIO_ENGINE_FAILED reason=${it.message}") }
        }
    }
}
