package com.ivory.magicgardenspatial.data.repository
import com.ivory.magicgardenspatial.domain.timer.*
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
class StartStopPersistenceTest {
    @Test fun stoppedRestSessionRestoresFullReadyAndBackRestoresRestPicker() {
        val dir=Files.createTempDirectory("start-stop").toFile()
        try {
            val file=java.io.File(dir,"timer"); var now=0L
            val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { now })
            session.select(SessionType.LongBreak); session.start(); now+=4321; session.snapshot()
            // QA round 2 (P1-B): the interrupted session is discarded; the player selects and starts again.
            val interrupted=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
            assertEquals(initialTimerSnapshot(),interrupted.snapshot())
            interrupted.showBreakOptions(); interrupted.select(SessionType.LongBreak)
            assertEquals(900000L,interrupted.start().remainingMillis)
            val ready=interrupted.stop()
            assertEquals(TimerSnapshot(TimerPhase.Idle,900000,900000,SessionType.LongBreak),ready)
            assertEquals(ready,PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot())
            interrupted.back()
            assertEquals(PomodoroPage.BreakOptions,FileTimerRepository(file).load()!!.page)
        } finally { dir.deleteRecursively() }
    }
}
