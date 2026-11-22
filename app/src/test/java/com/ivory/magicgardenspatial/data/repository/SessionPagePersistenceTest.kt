package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.timer.*
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class SessionPagePersistenceTest {
    private fun directory(test: (java.io.File)->Unit) {
        val dir=Files.createTempDirectory("session-pages").toFile()
        try { test(java.io.File(dir,"timer")) } finally { dir.deleteRecursively() }
    }
    private fun encoded(payload: String)=payload+MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray()).joinToString("") { "%02x".format(it) }+"\n"
    @Test fun selectionAndBreakOptionsSurviveProcessRestart()=directory { file ->
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        assertEquals(PomodoroPage.Selection,session.snapshot().page)
        session.showBreakOptions()
        val saved=session.snapshot()
        assertNull(saved.sessionType)
        assertEquals(PomodoroPage.BreakOptions,PomodoroSession(FileTimerRepository(file),MonotonicClock { 999 }).snapshot().page)
        assertEquals(saved,FileTimerRepository(file).load())
        session.back()
        assertEquals(PomodoroPage.Selection,PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot().page)
    }
    @Test fun selectedIdleRestoresTimerPageAndBackDurablyDiscardsIt()=directory { file ->
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        session.select(SessionType.LongBreak)
        assertEquals(TimerSnapshot(TimerPhase.Idle,900000,900000,SessionType.LongBreak),
            PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot())
        session.back()
        val restarted=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot()
        assertNull(restarted.sessionType); assertEquals(PomodoroPage.BreakOptions,restarted.page)
    }
    /** QA round 2 (P1-B): after a restart the unfinished session is gone and the mode selection page shows. */
    @Test fun runningRestartsOnTheSelectionPageWithoutTheSession()=directory { file ->
        var now=0L
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { now })
        session.select(SessionType.ShortBreak); session.start(); now+=4321
        assertEquals(TimerPhase.Running,session.snapshot().phase)
        val restored=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot()
        assertEquals(initialTimerSnapshot(),restored)
        assertEquals(PomodoroPage.Selection,restored.page)
    }
    @Test fun resetKeepsCurrentModeAndTimerPageAcrossRestart()=directory { file ->
        var now=0L
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { now })
        session.select(SessionType.ShortBreak); session.start(); now+=1000; session.pause()
        val reset=session.reset()
        assertEquals(TimerSnapshot(TimerPhase.Idle,300000,300000,SessionType.ShortBreak),reset)
        assertEquals(reset,PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot())
    }
    @Test fun completedBackDiscardsAndRunningBackDoesNotNavigate()=directory { file ->
        var now=0L
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { now },PomodoroConfig.TenSecondTest)
        session.select(SessionType.Focus); session.start(); now+=1000
        assertEquals(TimerPhase.Running,session.back().phase)
        assertEquals(PomodoroPage.Timer,FileTimerRepository(file).load()!!.page)
        now+=9000; assertEquals(TimerPhase.Completed,session.snapshot().phase)
        assertEquals(PomodoroPage.Timer,PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot().page)
        session.back()
        assertEquals(PomodoroPage.Selection,FileTimerRepository(file).load()!!.page)
        assertNull(FileTimerRepository(file).load()!!.sessionType)
    }
    @Test fun v2SelectedIdleMigratesToTimerPageWithoutDiscardingMode()=directory { file ->
        file.writeText(encoded("pomodoro-v2\nIdle\n900000\n900000\nLongBreak\n"))
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        assertEquals(TimerSnapshot(TimerPhase.Idle,900000,900000,SessionType.LongBreak),session.snapshot())
    }
    @Test fun invalidV3PageAndInconsistentModeFailClosed()=directory { file ->
        for(page in listOf("Unknown","Selection","BreakOptions")) {
            val invalid=encoded("pomodoro-v3\nIdle\n900000\n900000\nLongBreak\n"+page+"\n")
            file.writeText(invalid)
            assertThrows(IllegalArgumentException::class.java) { FileTimerRepository(file).load() }
            assertEquals(invalid,file.readText())
        }
    }
}
