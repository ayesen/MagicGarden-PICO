package com.ivory.magicgardenspatial.platform

import android.app.Activity
import android.app.Application
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.ivory.magicgardenspatial.domain.audio.GardenAudio
import com.ivory.magicgardenspatial.domain.audio.GardenMusic
import com.ivory.magicgardenspatial.domain.audio.MusicEngine

/**
 * v1.1: plays the garden music file from `assets/audio/` with Android's MediaPlayer (the SDK documentation
 * names MediaPlayer for application-wide background music). The file loops; its end is already crossfaded
 * into its beginning. Fades in and out on the main thread. No file: nothing is created.
 */
internal class AssetMusicEngine private constructor(private val context: Context, private val file: String) : MusicEngine {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var prepared = false
    private var target = false
    private var ceiling = 0f
    private var level = 0f
    private var ticking = false
    /** Test/diagnostic. */
    @Volatile var playing = false; private set
    @Volatile var starts = 0; private set
    @Volatile var failed: String? = null; private set

    override fun set(playing: Boolean, volume: Float) { handler.post { target = playing; ceiling = volume; if (playing) ensure(); tick() } }

    private fun ensure() {
        if (player != null || failed != null) return
        try {
            val created = MediaPlayer()
            created.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            context.assets.openFd("$FOLDER/$file").use { created.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            created.isLooping = true
            created.setVolume(0f, 0f)
            created.setOnPreparedListener { prepared = true; Log.i(TAG, "MUSIC_PREPARED durationMs=${it.duration}"); tick() }
            created.setOnErrorListener { _, what, extra -> fail("error what=$what extra=$extra"); true }
            player = created
            created.prepareAsync()
        } catch (e: Exception) { fail(e.javaClass.simpleName + ": " + e.message) }
    }

    private fun fail(reason: String) {
        failed = reason; playing = false; prepared = false
        runCatching { player?.release() }; player = null
        Log.w(TAG, "MUSIC_FAILED reason=$reason")
    }

    private fun tick() {
        if (ticking) return
        ticking = true; step()
    }

    private fun step() {
        val current = player
        if (current == null || !prepared) { ticking = false; return }
        try {
            if (target && !current.isPlaying) { current.start(); starts++; playing = true; Log.i(TAG, "MUSIC_STATE playing=true starts=$starts positionMs=${current.currentPosition}") }
            val delta = STEP_MS.toFloat() / (if (target) GardenMusic.FADE_IN_MS else GardenMusic.FADE_OUT_MS)
            level = if (target) (level + delta).coerceAtMost(1f) else (level - delta).coerceAtLeast(0f)
            val volume = level * level * ceiling // Squared: an even-sounding fade.
            current.setVolume(volume, volume)
            if (!target && level <= 0f) {
                if (current.isPlaying) { current.pause(); Log.i(TAG, "MUSIC_STATE playing=false positionMs=${current.currentPosition}") }
                playing = false; ticking = false; return
            }
            if (target && level >= 1f) { ticking = false; return }
            handler.postDelayed(::step, STEP_MS)
        } catch (e: Exception) { ticking = false; fail(e.javaClass.simpleName + ": " + e.message) }
    }

    companion object {
        private const val TAG = "MagicGardenAudio"
        private const val FOLDER = "audio"
        private const val STEP_MS = 50L
        /** Test/diagnostic: the installed engine, if a music file is packaged. */
        @Volatile var current: AssetMusicEngine? = null; private set

        /** Installs the music engine when the file is packaged, and follows the app going to the back. Never throws. */
        fun install(application: Application) {
            runCatching {
                val names = application.assets.list(FOLDER)?.toSet().orEmpty()
                val file = AssetSoundEngine.fileFor(GardenMusic.ASSET, names)
                if (file == null) { Log.i(TAG, "MUSIC_ENGINE silent (no file)"); return }
                val engine = AssetMusicEngine(application, file)
                current = engine
                GardenAudio.music.engine = engine
                // No activity of the app started = the app is not in front: the music stops and resumes later.
                application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
                    private var started = 0
                    override fun onActivityStarted(activity: Activity) { started++; GardenAudio.music.setForeground(true) }
                    override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0); if (started == 0) GardenAudio.music.setForeground(false) }
                    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
                    override fun onActivityResumed(activity: Activity) = Unit
                    override fun onActivityPaused(activity: Activity) = Unit
                    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
                    override fun onActivityDestroyed(activity: Activity) = Unit
                })
                Log.i(TAG, "MUSIC_ENGINE mediaplayer file=$file")
            }.onFailure { Log.w(TAG, "MUSIC_ENGINE_FAILED reason=${it.message}") }
        }
    }
}
