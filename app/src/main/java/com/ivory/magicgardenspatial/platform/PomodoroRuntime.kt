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
class PomodoroRuntime(filesDir: File, private val config: PomodoroConfig = PomodoroConfig.Default) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val repository = FileTimerRepository(File(filesDir, "pomodoro-timer-v1.txt"))
    private var session: PomodoroSession? = null
    private val mutableState = MutableStateFlow<TimerSnapshot?>(null)
    val state: StateFlow<TimerSnapshot?> = mutableState.asStateFlow()
    private val mutableError = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = mutableError.asStateFlow()
    init {
        scope.launch {
            while (isActive) {
                try { execute { snapshot() } }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (mutableError.value == null) Log.e("MagicGardenTimer", "TIMER_UNAVAILABLE saved file preserved", e)
                    mutableError.value = "Timer could not be loaded or saved."
                }
                delay(1000)
            }
        }
    }
    suspend fun start() = execute { start() }
    suspend fun stop() = execute { stop() }
    suspend fun pause() = execute { pause() }
    suspend fun resume() = execute { resume() }
    suspend fun reset() = execute { reset() }
    suspend fun select(type: SessionType) = execute { select(type) }
    suspend fun showBreakOptions() = execute { showBreakOptions() }
    suspend fun back() = execute { back() }
    private suspend fun execute(action: PomodoroSession.() -> TimerSnapshot): TimerSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            val owner = session ?: PomodoroSession(repository, MonotonicClock { SystemClock.elapsedRealtime() }, config)
                .also { session = it; Log.i("MagicGardenTimer", "TIMER_READY phase=${it.snapshot().phase} remainingMs=${it.snapshot().remainingMillis}") }
            action(owner).also { mutableState.value = it; mutableError.value = null }
        }
    }
}
