package com.ivory.magicgardenspatial.platform

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.data.repository.FileTimerRepository
import com.ivory.magicgardenspatial.domain.timer.*
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Process-owned service: no scene, gesture, UI, or Activity references. Future UI observes state. */
class PomodoroRuntime(filesDir: File, private val config: PomodoroConfig = PomodoroConfig.Default,
    private val rewards: com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards? = null,
    startPolling:Boolean=true, initialSnapshot:TimerSnapshot?=null, private val readOnly:Boolean=false) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val repository = FileTimerRepository(File(filesDir, "pomodoro-timer-v1.txt"))
    private var session: PomodoroSession? = null
    @Volatile private var retired=false
    private var polling=false
    private val mutableState = MutableStateFlow<TimerSnapshot?>(initialSnapshot?.afterRestart(config))
    val state: StateFlow<TimerSnapshot?> = mutableState.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = mutableError.asStateFlow()
    init {if(startPolling) activate()}
    internal fun activate() {
        if(polling || retired || readOnly) return
        polling=true
        scope.launch {
            while (isActive) {
                try { execute(tick=true) { snapshot() } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (mutableError.value == null) Log.e("MagicGardenTimer", "TIMER_UNAVAILABLE saved file preserved", e)
                    mutableError.value = com.ivory.magicgardenspatial.domain.text.Str.TIMER_UNAVAILABLE.text()
                }
                delay(1000)
            }
        }
    }
    internal suspend fun <T> developerSnapshot(block:suspend ()->T):T = withContext(Dispatchers.IO) {
        mutex.withLock {check(!retired && !readOnly && mutableError.value==null) {"Timer needs recovery"};block()}
    }
    internal fun retireForDeveloperProfile() {retired=true;scope.cancel()}
    suspend fun start() = execute { start() }
    suspend fun stop() = execute { stop() }
    suspend fun pause() = execute { pause() }
    suspend fun resume() = execute { resume() }
    suspend fun reset() = execute { reset() }
    suspend fun select(type: SessionType) = execute { select(type) }
    suspend fun showBreakOptions() = execute { showBreakOptions() }
    suspend fun back() = execute { back() }
    private suspend fun execute(tick:Boolean=false, action: PomodoroSession.() -> TimerSnapshot): TimerSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            check(!retired && !readOnly) {"Inactive developer profile"}
            val owner = session ?: PomodoroSession(repository, MonotonicClock { SystemClock.elapsedRealtime() }, config, rewards)
                .also { session = it; Log.i("MagicGardenTimer", "TIMER_READY phase=${it.peek().phase} remainingMs=${it.peek().remainingMillis} unfinishedSessionDiscarded=true") }
            val before = owner.peek().phase
            action(owner).also { mutableState.value = it; mutableError.value = null
                com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.timerChanged(before, it.phase) }
        }
    }
}
