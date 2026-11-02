package com.ivory.magicgardenspatial.domain.timer

interface TimerRepository {
    fun load(): TimerSnapshot?
    fun save(snapshot: TimerSnapshot)
}

/** IO-owner session. Commands/checkpoints save before returning; running restores safely paused. */
class PomodoroSession(repository: TimerRepository, clock: MonotonicClock,
    config: PomodoroConfig = PomodoroConfig.Default) {
    private val repository = repository
    private val restored = repository.load()
    private val timer = PomodoroTimer(clock, config, restored)
    private var persisted: TimerSnapshot? = restored
    init { persist(timer.snapshot()) }
    @Synchronized fun snapshot() = persist(timer.snapshot())
    @Synchronized fun start() = persist(timer.start())
    @Synchronized fun stop() = persist(timer.stop())
    @Synchronized fun pause() = persist(timer.pause())
    @Synchronized fun resume() = persist(timer.resume())
    @Synchronized fun reset() = persist(timer.reset())
    @Synchronized fun select(type: SessionType) = persist(timer.select(type))
    @Synchronized fun showBreakOptions() = persist(timer.showBreakOptions())
    @Synchronized fun back() = persist(timer.back())
    private fun persist(snapshot: TimerSnapshot): TimerSnapshot {
        if (snapshot != persisted) { repository.save(snapshot); persisted = snapshot }
        return snapshot
    }
}
