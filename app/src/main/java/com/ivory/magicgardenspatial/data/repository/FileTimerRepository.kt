package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.timer.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Separate, bounded, versioned, checksummed atomic file. Invalid files are never silently reset. */
class FileTimerRepository(private val file: File) : TimerRepository {
    @Synchronized override fun load(): TimerSnapshot? {
        if (!file.exists()) return null
        require(file.length() <= 1024) { "Timer file too large" }
        val lines = file.readText(Charsets.UTF_8).split('\n')
        val version = lines.firstOrNull()
        val legacy = version == "pomodoro-v1"
        require(version in listOf("pomodoro-v1", "pomodoro-v2", "pomodoro-v3")) { "Unsupported timer save" }
        val fields = when(version) { "pomodoro-v1" -> 4; "pomodoro-v2" -> 5; else -> 6 }
        require(lines.size == fields + 2) { "Invalid timer save" }
        val payload = lines.take(fields).joinToString("\n") + "\n"
        require(lines[fields] == hash(payload) && lines.last().isEmpty()) { "Timer checksum mismatch" }
        val phase = TimerPhase.valueOf(lines[1])
        // Old idle saves have no chosen mode; interrupted/completed legacy sessions remain Focus.
        val type = if (legacy) {
            if (phase == TimerPhase.Idle) null else SessionType.Focus
        } else if (lines[4] == "None") null else SessionType.valueOf(lines[4])
        val page = if(version=="pomodoro-v3") PomodoroPage.valueOf(lines[5])
            else if(type==null) PomodoroPage.Selection else PomodoroPage.Timer
        return TimerSnapshot(phase, lines[2].toLong(), lines[3].toLong(), type, page)
    }
    @Synchronized override fun save(snapshot: TimerSnapshot) {
        val payload = "pomodoro-v3\n" + snapshot.phase + "\n" + snapshot.durationMillis + "\n" +
            snapshot.remainingMillis + "\n" + (snapshot.sessionType?.name ?: "None") + "\n" + snapshot.page + "\n"
        val bytes = (payload + hash(payload) + "\n").toByteArray(Charsets.UTF_8)
        file.parentFile?.let { require(it.isDirectory || it.mkdirs()) }
        val temp = File(file.parentFile, "${file.name}.tmp")
        try {
            FileOutputStream(temp).use { it.write(bytes); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    private fun hash(value: String) = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
