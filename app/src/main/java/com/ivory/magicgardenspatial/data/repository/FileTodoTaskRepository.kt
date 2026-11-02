package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.todo.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** One process-owned repository; synchronized IO follows the existing fsync/atomic-rename pattern. */
class FileTodoTaskRepository(private val file: File, private val codec: TodoTaskCodec = TodoTaskCodec()) : TodoTaskRepository {
    private val backup = File(file.path + ".bak")
    private fun read(source: File): ByteArray {
        require(source.length() <= TodoTaskCodec.MAX_BYTES) { "Task file too large" }
        return source.readBytes()
    }

    @Synchronized override fun load(): TaskLoad {
        if (!file.exists() && !backup.exists()) return TaskLoad(emptyList())
        if (file.exists()) {
            try { return TaskLoad(codec.decode(read(file))) }
            catch (failure: Exception) {
                if (!backup.exists()) throw failure
                return TaskLoad(codec.decode(read(backup)), recoveryRequired = true)
            }
        }
        return TaskLoad(codec.decode(read(backup)), recoveryRequired = true)
    }

    @Synchronized override fun save(tasks: List<TodoTask>) {
        val bytes = codec.encode(tasks)
        require(bytes.size <= TodoTaskCodec.MAX_BYTES)
        check(!load().recoveryRequired) { "Restore backup before editing tasks" }
        // Validate before replacing the backup. Never copy damaged data over a good backup.
        if (file.exists()) {
            val previous = read(file)
            codec.decode(previous)
            atomicWrite(backup, previous)
        } else atomicWrite(backup, bytes)
        atomicWrite(file, bytes)
    }

    @Synchronized override fun restoreBackup(): TaskLoad {
        check(load().recoveryRequired) { "No recovery is required" }
        val bytes = read(backup)
        val tasks = codec.decode(bytes)
        if (file.exists()) {
            // Unique retained copy is never overwritten, even across repeated recovery attempts.
            Files.copy(file.toPath(), File(file.path + ".damaged-" + UUID.randomUUID()).toPath())
        }
        atomicWrite(file, bytes)
        return TaskLoad(tasks)
    }

    private fun atomicWrite(target: File, bytes: ByteArray) {
        target.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
        val temporary = File(target.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }
}
