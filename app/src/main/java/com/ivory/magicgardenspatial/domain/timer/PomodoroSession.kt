package com.ivory.magicgardenspatial.domain.timer

interface TimerRepository {
    fun load(): TimerSnapshot?
    fun save(snapshot: TimerSnapshot)
}

/** IO-owner session. Commands/checkpoints save before returning; an unfinished session does not survive a restart. */
class PomodoroSession(repository: TimerRepository, clock: MonotonicClock,
    config: PomodoroConfig = PomodoroConfig.Default,
    private val rewards: com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards? = null) {
    private val repository = repository
    private val restored = repository.load()
    private val timer = PomodoroTimer(clock, config, restored)
    private var persisted: TimerSnapshot? = restored
    private var activeRewardId: String? = null
    private var lastObserved: TimerSnapshot? = null
    private var pendingReward: com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.SessionEnded? = null
    init { persist(timer.snapshot()) }
    @Synchronized fun snapshot() = persist(timer.snapshot())
    @Synchronized fun start(): TimerSnapshot { snapshot(); return persist(timer.start()) }
    /** The last state without advancing the clock. */
    @Synchronized fun peek(): TimerSnapshot = lastObserved ?: persist(timer.snapshot())
    @Synchronized fun stop(): TimerSnapshot { snapshot(); return persist(timer.stop(), stopped = true) }
    @Synchronized fun pause(): TimerSnapshot { snapshot(); return persist(timer.pause()) }
    @Synchronized fun resume(): TimerSnapshot { snapshot(); return persist(timer.resume()) }
    @Synchronized fun reset(): TimerSnapshot { snapshot(); return persist(timer.reset()) }
    @Synchronized fun select(type: SessionType): TimerSnapshot { snapshot(); return persist(timer.select(type)) }
    @Synchronized fun showBreakOptions(): TimerSnapshot { snapshot(); return persist(timer.showBreakOptions()) }
    @Synchronized fun back(): TimerSnapshot { snapshot(); return persist(timer.back()) }
    private fun persist(snapshot: TimerSnapshot, stopped: Boolean = false): TimerSnapshot {
        val previous = lastObserved
        val active = previous?.phase in listOf(TimerPhase.Running, TimerPhase.Paused)
        val ended = active && (snapshot.phase == TimerPhase.Completed || (stopped && snapshot.phase == TimerPhase.Idle))
        if (ended) {
            activeRewardId?.let { id ->
                pendingReward = com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.SessionEnded(
                    id, checkNotNull(previous?.sessionType),
                    if (snapshot.phase == TimerPhase.Completed) com.ivory.magicgardenspatial.domain.bottle.EndReason.Completed
                    else com.ivory.magicgardenspatial.domain.bottle.EndReason.Stopped)
            }
        }
        // Keep a failed-write event pending; the next successful checkpoint delivers it once.
        if (snapshot != persisted) { repository.save(snapshot); persisted = snapshot }
        pendingReward?.let { rewards?.accept(it); pendingReward = null }
        if (snapshot.phase in listOf(TimerPhase.Running, TimerPhase.Paused)) {
            if (activeRewardId == null) activeRewardId = java.util.UUID.randomUUID().toString()
        } else activeRewardId = null
        lastObserved = snapshot
        return snapshot
    }
}
