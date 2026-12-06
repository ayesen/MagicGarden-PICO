package com.ivory.magicgardenspatial.domain.audio

import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * v1.1 audio layer. Every sound the game can play, with the file it expects and its relative loudness.
 * To add a sound, put `<asset>.ogg` (or `.wav` / `.mp3`) into `app/src/main/assets/audio/`; nothing else
 * changes. Without a file the event is silent. Sounds are feedback only: playing one never changes a
 * task, the timer, rewards or a save.
 */
enum class GardenSound(val asset: String, val gain: Float,
    /** Number of recorded takes. Above 1 the files are `<asset>_1`, `<asset>_2`, … and one is picked at random. */
    val variants: Int = 1,
    /** Random playback-rate change around 1 (0.05 = from 5% slower and lower to 5% faster and higher). */
    val rateSpread: Float = 0f) {
    PickUp("pick_up", 0.6f, variants = 3, rateSpread = 0.05f),
    Release("release", 0.7f, variants = 3, rateSpread = 0.05f),
    Claim("claim", 1.0f),
    RewardPopup("reward_popup", 0.9f),
    EnterGarden("enter_garden", 0.9f),
    LeaveGarden("leave_garden", 0.7f),
    TaskComplete("task_complete", 0.75f),
    PomodoroComplete("pomodoro_complete", 1.0f);

    /** File names without extension, one per take. */
    val assets: List<String> get() = if (variants <= 1) listOf(asset) else (1..variants).map { "${asset}_$it" }
}

/**
 * Picks the take and the playback rate of a sound that has several takes, so repeats do not sound
 * mechanical: a random take, never the one played last, and a rate inside the sound's spread.
 */
class SoundVariation(private val random: java.util.Random = java.util.Random()) {
    private val last = ConcurrentHashMap<GardenSound, Int>()
    data class Choice(val variant: Int, val rate: Float)
    @Synchronized fun next(sound: GardenSound): Choice {
        val previous = last[sound]
        val variant = when {
            sound.variants <= 1 -> 0
            previous == null -> random.nextInt(sound.variants)
            else -> (previous + 1 + random.nextInt(sound.variants - 1)) % sound.variants
        }
        last[sound] = variant
        val rate = if (sound.rateSpread <= 0f) 1f else 1f + (random.nextFloat() * 2f - 1f) * sound.rateSpread
        return Choice(variant, rate)
    }
}

/** Global sound setting. [volume] is 0..1; [muted] keeps the chosen volume for when sound is turned back on. */
data class AudioSettings(val muted: Boolean = false, val volume: Float = DEFAULT_VOLUME,
    /** The garden music, separate from [muted] (which is for sound effects). Default on. */
    val music: Boolean = true) {
    init { require(volume in 0f..1f) { "volume must be 0..1" } }
    /** What reaches the engine: 0 when muted. */
    val effectiveVolume: Float get() = if (muted) 0f else volume
    companion object {
        const val DEFAULT_VOLUME = 0.7f
        const val STEP = 0.1f
    }
}

/** Output device. [volume] is already the product of the setting and the sound's own gain (0..1]. */
fun interface AudioEngine {
    fun play(sound: GardenSound, volume: Float)
    /** [variant] is the take (0-based, below [GardenSound.variants]); [rate] is the playback rate around 1. */
    fun play(sound: GardenSound, volume: Float, variant: Int, rate: Float) = play(sound, volume)
}

/** No output: the engine until audio files exist. */
object SilentAudioEngine : AudioEngine {
    override fun play(sound: GardenSound, volume: Float) = Unit
}

/** Applies the setting and passes sounds to the engine. Safe to call from any thread. */
class GardenSoundPlayer(engine: AudioEngine = SilentAudioEngine) {
    /** Chooses the take and rate of sounds with several takes. */
    @Volatile var variation: SoundVariation = SoundVariation()
    /** Called after every change of [settings] (the music follows the setting). */
    @Volatile var onSettingsChanged: (() -> Unit)? = null
    /** Test/diagnostic: the take and rate of the last sound passed to the engine. */
    @Volatile var lastChoice: SoundVariation.Choice? = null; private set
    @Volatile var engine: AudioEngine = engine
    private val mutable = MutableStateFlow(AudioSettings())
    val settings: StateFlow<AudioSettings> = mutable.asStateFlow()
    /** Events requested, per sound (also counted while muted). */
    val fired = ConcurrentHashMap<GardenSound, AtomicInteger>()
    /** Events passed to the engine, per sound. */
    val sent = ConcurrentHashMap<GardenSound, AtomicInteger>()
    private val onceKeys = ConcurrentHashMap.newKeySet<String>()

    /** Sets the saved setting at app start. */
    fun restore(settings: AudioSettings) { mutable.value = settings; onSettingsChanged?.invoke() }
    fun setMuted(muted: Boolean) { mutable.update { it.copy(muted = muted) }; onSettingsChanged?.invoke() }
    fun setMusic(music: Boolean) { mutable.update { it.copy(music = music) }; onSettingsChanged?.invoke() }
    fun setVolume(volume: Float) { mutable.update { it.copy(volume = if (volume.isNaN()) it.volume else volume.coerceIn(0f, 1f)) }; onSettingsChanged?.invoke() }
    fun stepVolume(steps: Int) = setVolume(Math.round((mutable.value.volume + steps * AudioSettings.STEP) * 10f) / 10f)

    /** Returns true when the sound was passed to the engine (not muted, volume above 0). An engine failure is swallowed. */
    fun play(sound: GardenSound): Boolean {
        fired.getOrPut(sound) { AtomicInteger() }.incrementAndGet()
        val volume = mutable.value.effectiveVolume * sound.gain
        if (volume <= 0f) return false
        sent.getOrPut(sound) { AtomicInteger() }.incrementAndGet()
        val choice = variation.next(sound); lastChoice = choice
        return runCatching { engine.play(sound, volume.coerceAtMost(1f), choice.variant, choice.rate) }.isSuccess
    }

    /** Plays at most once per [key] (for one event that several observers report, such as a popup in two spaces). */
    fun playOnce(sound: GardenSound, key: String): Boolean {
        if (onceKeys.size > MAX_KEYS) onceKeys.clear()
        return if (onceKeys.add(sound.name + ":" + key)) play(sound) else false
    }

    fun firedCount(sound: GardenSound): Int = fired[sound]?.get() ?: 0
    fun sentCount(sound: GardenSound): Int = sent[sound]?.get() ?: 0

    private companion object { const val MAX_KEYS = 512 }
}

/**
 * The game events that have a sound. Each function is called from exactly one place in the app and plays
 * at most one sound per event.
 */
class GardenSoundCues(private val player: GardenSoundPlayer) {
    /** A plant was grabbed (Shared or Full Space). */
    fun pickedUp() { player.play(GardenSound.PickUp) }
    /** A grabbed plant was let go; in Full Space this is also the moment it snaps onto a surface. */
    fun released() { player.play(GardenSound.Release) }
    /** Claim Seed answered. Only a granted claim has a sound. */
    fun claimed(result: PlantRewardClaimResult?) { if (result is PlantRewardClaimResult.Granted) player.play(GardenSound.Claim) }
    /** The "item received" popup became visible. Both spaces observe the same notice; it sounds once. */
    fun rewardPopupShown(owner: Any, noticeId: Long) { player.playOnce(GardenSound.RewardPopup, "${System.identityHashCode(owner)}:$noticeId") }
    fun enteredGarden() { player.play(GardenSound.EnterGarden) }
    fun leftGarden() { player.play(GardenSound.LeaveGarden) }
    /** A task was ticked as done (not when it is unticked). */
    fun taskCompleted() { player.play(GardenSound.TaskComplete) }
    /** A focus or rest session ran to its end. Stopping a session early has no sound. */
    fun timerChanged(before: TimerPhase?, after: TimerPhase) {
        if (after == TimerPhase.Completed && (before == TimerPhase.Running || before == TimerPhase.Paused)) player.play(GardenSound.PomodoroComplete)
    }
}

/** Process-wide audio. The engine is silent until the platform installs one that found audio files. */
object GardenAudio {
    val player = GardenSoundPlayer()
    val cues = GardenSoundCues(player)
    val music = GardenMusic { player.settings.value }
    init { player.onSettingsChanged = music::refresh }
}

/** Output for the garden music. [volume] is 0..1. Called from any thread; the engine does the fading. */
fun interface MusicEngine {
    fun set(playing: Boolean, volume: Float)
}

/**
 * v1.1 garden music: plays only while the garden (Full Space) is shown, the app is in front and the Music
 * setting is on. Feedback only, like the sounds: it changes no task, timer, reward or save.
 */
class GardenMusic(private val settings: () -> AudioSettings) {
    @Volatile var engine: MusicEngine? = null
        set(value) { field = value; refresh() }
    private var inGarden = false
    private var foreground = true
    /** Whether the music should be playing now. */
    @Volatile var wanted = false; private set
    /** The volume last given to the engine. */
    @Volatile var volume = 0f; private set

    @Synchronized fun setInGarden(value: Boolean) { inGarden = value; apply() }
    @Synchronized fun setForeground(value: Boolean) { foreground = value; apply() }
    @Synchronized fun refresh() = apply()
    private fun apply() {
        val current = settings()
        volume = (current.volume * GAIN).coerceIn(0f, 1f)
        wanted = inGarden && foreground && current.music && volume > 0f
        runCatching { engine?.set(wanted, volume) }
    }

    companion object {
        const val ASSET = "music_garden"
        /** The music sits under the sound effects. */
        const val GAIN = 0.8f
        const val FADE_IN_MS = 2_000L
        const val FADE_OUT_MS = 1_200L
    }
}
