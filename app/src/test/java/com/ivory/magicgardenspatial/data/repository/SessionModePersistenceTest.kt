package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.timer.*
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class SessionModePersistenceTest {
    private fun directory(test: (java.io.File)->Unit) {
        val dir=Files.createTempDirectory("session-modes").toFile()
        try { test(dir) } finally { dir.deleteRecursively() }
    }
    private fun encoded(payload: String)=payload+MessageDigest.getInstance("SHA-256")
        .digest(payload.toByteArray()).joinToString("") { "%02x".format(it) }+"\n"
    @Test fun allModeStatesAndUnselectedStateRoundTrip()=directory { dir ->
        val repo=FileTimerRepository(java.io.File(dir,"timer"))
        for(type in SessionType.values()) for(phase in TimerPhase.values()) {
            val remaining=if(phase==TimerPhase.Completed) 0L else if(phase==TimerPhase.Idle) type.durationMillis else 12345L
            val value=TimerSnapshot(phase,type.durationMillis,remaining,type)
            repo.save(value); assertEquals(value,repo.load())
        }
        val none=TimerSnapshot(TimerPhase.Idle,1500000,1500000,null)
        repo.save(none); assertEquals(none,repo.load())
    }
    /** QA round 2 (P1-B): a legacy running session is read as Focus, then discarded like any unfinished session. */
    @Test fun legacyRunningIsReadAsFocusAndDiscardedByTheRestart()=directory { dir ->
        val file=java.io.File(dir,"timer").apply { writeText(encoded("pomodoro-v1\nRunning\n1500000\n456789\n")) }
        assertEquals(TimerSnapshot(TimerPhase.Running,1500000,456789,SessionType.Focus),FileTimerRepository(file).load())
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        assertEquals(initialTimerSnapshot(),session.snapshot())
        assertTrue(file.readText().startsWith("pomodoro-v3\n"))
    }
    @Test fun legacyIdleOpensSelectionAndCorruptLegacyIsPreserved()=directory { dir ->
        val file=java.io.File(dir,"timer")
        val valid=encoded("pomodoro-v1\nIdle\n1500000\n1500000\n")
        file.writeText(valid)
        assertNull(PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }).snapshot().sessionType)
        val corrupt=valid.replace("1500000","1499999"); file.writeText(corrupt)
        assertThrows(IllegalArgumentException::class.java) { PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 }) }
        assertEquals(corrupt,file.readText())
    }
    @Test fun pausedBackDurablyDiscardsSessionAndRestartStaysInSelection()=directory { dir ->
        val file=java.io.File(dir,"timer"); var now=0L
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { now })
        session.select(SessionType.LongBreak); session.start(); now=10000; session.pause(); session.back()
        assertNull(FileTimerRepository(file).load()!!.sessionType)
        val restored=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        assertNull(restored.snapshot().sessionType)
        assertEquals(PomodoroPage.BreakOptions,restored.snapshot().page)
        assertEquals(300000L,restored.select(SessionType.ShortBreak).durationMillis)
    }
    @Test fun restoredSelectedIdleUsesBackBeforeChoosingAnotherMode()=directory { dir ->
        val file=java.io.File(dir,"timer")
        FileTimerRepository(file).save(TimerSnapshot(TimerPhase.Idle,1500000,1500000,SessionType.Focus))
        val session=PomodoroSession(FileTimerRepository(file),MonotonicClock { 0 })
        session.back()
        val selected=session.select(SessionType.ShortBreak)
        assertEquals(TimerSnapshot(TimerPhase.Idle,300000,300000,SessionType.ShortBreak),selected)
        assertEquals(selected,FileTimerRepository(file).load())
        assertEquals(selected,session.reset())
    }
    @Test fun invalidModeAndChecksumCannotReplaceExistingSave()=directory { dir ->
        val file=java.io.File(dir,"timer")
        for(payload in listOf("pomodoro-v2\nPaused\n300000\n10000\nUnknown\n",
            "pomodoro-v2\nRunning\n300000\n10000\nNone\n")) {
            val invalid=encoded(payload); file.writeText(invalid)
            assertThrows(IllegalArgumentException::class.java) { FileTimerRepository(file).load() }
            assertEquals(invalid,file.readText())
        }
    }
}
