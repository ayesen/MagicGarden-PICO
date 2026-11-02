package com.ivory.magicgardenspatial.domain.timer

fun interface MonotonicClock { fun nowMillis(): Long }

enum class SessionType(val durationMillis: Long, val label: String) {
    Focus(25 * 60 * 1000L, "Focus"),
    ShortBreak(5 * 60 * 1000L, "Short Break"),
    LongBreak(15 * 60 * 1000L, "Long Break"),
}

enum class PomodoroPage { Selection, BreakOptions, Timer }

enum class TimerPhase { Idle, Running, Paused, Completed }

data class PomodoroConfig(val durationMillis: Long = 25 * 60 * 1000L) {
    init { require(durationMillis in 1..MAX_DURATION_MILLIS) }
    companion object {
        const val MAX_DURATION_MILLIS = 24 * 60 * 60 * 1000L
        val Default = PomodoroConfig()
        val TenSecondTest = PomodoroConfig(10_000L)
    }
}

data class TimerSnapshot(val phase: TimerPhase, val durationMillis: Long, val remainingMillis: Long,
    val sessionType: SessionType? = SessionType.Focus,
    val page: PomodoroPage = if(sessionType==null) PomodoroPage.Selection else PomodoroPage.Timer) {
    init {
        require(durationMillis in 1..PomodoroConfig.MAX_DURATION_MILLIS)
        require(sessionType != null || phase == TimerPhase.Idle)
        require((page == PomodoroPage.Timer) == (sessionType != null))
        require(remainingMillis in 0..durationMillis)
        require(phase != TimerPhase.Idle || remainingMillis == durationMillis)
        require(phase != TimerPhase.Completed || remainingMillis == 0L)
        require(phase !in listOf(TimerPhase.Running, TimerPhase.Paused) || remainingMillis > 0L)
    }
}

/** Single-owner, rendering-free state machine. Never persist or compare monotonic anchors across processes. */
class PomodoroTimer(
    private val clock: MonotonicClock,
    private val config: PomodoroConfig = PomodoroConfig.Default,
    restored: TimerSnapshot? = null,
) {
    private var value = restored?.let {
        if (it.phase == TimerPhase.Running) it.copy(phase = TimerPhase.Paused) else it
    } ?: TimerSnapshot(TimerPhase.Idle, config.durationMillis, config.durationMillis, null)
    private var anchorMillis = 0L
    private var anchorRemaining = value.remainingMillis

    fun snapshot(): TimerSnapshot {
        if (value.phase == TimerPhase.Running) {
            val elapsed = (clock.nowMillis() - anchorMillis).coerceAtLeast(0L)
            val remaining = (anchorRemaining - elapsed).coerceAtLeast(0L)
            value = value.copy(phase = if (remaining == 0L) TimerPhase.Completed else TimerPhase.Running,
                remainingMillis = remaining)
        }
        return value
    }
    fun start(): TimerSnapshot {
        when(snapshot().phase) {
            TimerPhase.Idle, TimerPhase.Paused -> if(value.sessionType!=null) run()
            TimerPhase.Completed -> { reset(); run() }
            TimerPhase.Running -> Unit
        }
        return snapshot()
    }
    fun stop(): TimerSnapshot = if(value.sessionType!=null) reset() else snapshot()
    fun pause(): TimerSnapshot {
        if (snapshot().phase == TimerPhase.Running) value = value.copy(phase = TimerPhase.Paused)
        return snapshot()
    }
    fun resume(): TimerSnapshot {
        if (snapshot().phase == TimerPhase.Paused) run()
        return snapshot()
    }
    fun reset(): TimerSnapshot {
        value = TimerSnapshot(TimerPhase.Idle, value.durationMillis, value.durationMillis, value.sessionType, value.page)
        return value
    }
    fun select(type: SessionType): TimerSnapshot {
        if (snapshot().phase == TimerPhase.Idle && value.sessionType == null) {
            // Focus honors the existing injectable 10-second test configuration.
            val duration = if (type == SessionType.Focus) config.durationMillis else type.durationMillis
            value = TimerSnapshot(TimerPhase.Idle, duration, duration, type)
        }
        return snapshot()
    }
    fun showBreakOptions(): TimerSnapshot {
        if (snapshot().phase == TimerPhase.Idle && value.sessionType == null)
            value = value.copy(page = PomodoroPage.BreakOptions)
        return snapshot()
    }
    fun back(): TimerSnapshot {
        if (snapshot().phase != TimerPhase.Running) {
            val previous = if(value.page==PomodoroPage.Timer &&
                value.sessionType in listOf(SessionType.ShortBreak,SessionType.LongBreak)) PomodoroPage.BreakOptions
                else PomodoroPage.Selection
            value = TimerSnapshot(TimerPhase.Idle, config.durationMillis, config.durationMillis, null,previous)
        }
        return snapshot()
    }
    private fun run() {
        anchorMillis = clock.nowMillis()
        anchorRemaining = value.remainingMillis
        value = value.copy(phase = TimerPhase.Running)
    }
}
