package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.timer.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class FileTimerRepositoryTest {
    private class Clock(var now: Long=1000) : MonotonicClock { override fun nowMillis()=now }
    private fun inDirectory(test: (java.io.File)->Unit) {
        val dir=Files.createTempDirectory("pomodoro-test").toFile()
        try { test(dir) } finally { dir.deleteRecursively() }
    }
    @Test fun allStatesRoundTripWithoutTouchingLayoutFiles() = inDirectory { dir ->
        val pots=java.io.File(dir,"garden-layout-v1.properties").apply { writeText("existing pot data") }
        val clock=java.io.File(dir,"tomato-clock-v1.properties").apply { writeText("existing clock data") }
        val file=java.io.File(dir,"pomodoro-timer-v1.txt"); val repo=FileTimerRepository(file)
        assertNull(repo.load())
        for (state in listOf(TimerSnapshot(TimerPhase.Idle,10000,10000),TimerSnapshot(TimerPhase.Running,10000,9000),
            TimerSnapshot(TimerPhase.Paused,10000,8000),TimerSnapshot(TimerPhase.Completed,10000,0))) {
            repo.save(state); assertEquals(state,FileTimerRepository(file).load())
        }
        assertEquals("existing pot data",pots.readText()); assertEquals("existing clock data",clock.readText())
        assertFalse(java.io.File(dir,"pomodoro-timer-v1.txt.tmp").exists())
    }
    /** QA round 2 (P1-B): the unfinished session is discarded by the restart, and stays discarded. */
    @Test fun processRestartDiscardsTheUnfinishedSessionAndStaysIdleAcrossAnotherRestart() = inDirectory { dir ->
        val file=java.io.File(dir,"timer"); val c=Clock()
        val session=PomodoroSession(FileTimerRepository(file),c,PomodoroConfig.TenSecondTest)
        session.select(SessionType.Focus); session.start(); c.now+=3250; session.snapshot()
        val restored=PomodoroSession(FileTimerRepository(file),Clock(0))
        assertEquals(initialTimerSnapshot(),restored.snapshot())
        assertEquals(initialTimerSnapshot(),FileTimerRepository(file).load())
        assertEquals(restored.snapshot(),PomodoroSession(FileTimerRepository(file),Clock(999999)).snapshot())
    }
    @Test fun commandsAndCompletionPersistImmediately() = inDirectory { dir ->
        val file=java.io.File(dir,"timer"); val repo=FileTimerRepository(file); val c=Clock()
        val session=PomodoroSession(repo,c,PomodoroConfig.TenSecondTest)
        assertEquals(TimerPhase.Idle,repo.load()!!.phase)
        session.select(SessionType.Focus); session.start(); assertEquals(TimerPhase.Running,repo.load()!!.phase)
        c.now+=2500; session.pause(); assertEquals(7500L,repo.load()!!.remainingMillis)
        session.resume(); c.now+=7500; session.snapshot(); assertEquals(TimerPhase.Completed,repo.load()!!.phase)
        session.reset(); assertEquals(TimerSnapshot(TimerPhase.Idle,10000,10000),repo.load())
    }
    @Test fun corruptedOrFutureFileIsPreservedAndFailsClosed() = inDirectory { dir ->
        val file=java.io.File(dir,"timer"); val repo=FileTimerRepository(file)
        repo.save(TimerSnapshot(TimerPhase.Paused,10000,5000))
        val valid=file.readText()
        for (broken in listOf(valid.replace("5000","4999"),valid.replace("pomodoro-v3","pomodoro-v4"),"x".repeat(1025))) {
            file.writeText(broken)
            assertThrows(IllegalArgumentException::class.java) { PomodoroSession(repo,Clock()) }
            assertEquals(broken,file.readText())
        }
    }
    @Test fun failedWriteIsReportedAndRetriedWithoutClaimingDurability() {
        val repository=object : TimerRepository {
            var value: TimerSnapshot?=null
            var fail=false
            override fun load()=value
            override fun save(snapshot: TimerSnapshot) { if(fail) error("disk full"); value=snapshot }
        }
        val session=PomodoroSession(repository,Clock(),PomodoroConfig.TenSecondTest)
        session.select(SessionType.Focus)
        repository.fail=true
        assertThrows(IllegalStateException::class.java) { session.start() }
        assertEquals(TimerPhase.Idle,repository.value!!.phase)
        repository.fail=false; session.snapshot(); assertEquals(TimerPhase.Running,repository.value!!.phase)
    }
}
