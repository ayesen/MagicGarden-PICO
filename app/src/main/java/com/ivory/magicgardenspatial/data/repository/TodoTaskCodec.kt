package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.todo.*
import java.security.MessageDigest
import java.util.Base64

/** Deterministic UTF-8 format; encoded titles support arbitrary Unicode, tabs and newlines. */
class TodoTaskCodec {
    fun encode(tasks: List<TodoTask>): ByteArray {
        TodoTasks.validate(tasks)
        val payload = buildString {
            append("magic-garden-tasks-v1\n")
            tasks.sortedWith(TodoTasks.ordering).forEach {
                append(it.id).append('\t').append(if(it.completed) "1" else "0").append('\t')
                    .append(it.createdAtMillis).append('\t')
                    .append(Base64.getEncoder().encodeToString(it.title.toByteArray(Charsets.UTF_8))).append('\n')
            }
        }
        return (payload + "sha256=" + hash(payload.toByteArray(Charsets.UTF_8)) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): List<TodoTask> {
        require(bytes.size <= MAX_BYTES) { "Task file too large" }
        val text = bytes.toString(Charsets.UTF_8)
        require(text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) { "Invalid UTF-8" }
        val lines = text.split('\n')
        require(lines.size >= 3 && lines.first() == "magic-garden-tasks-v1") { "Unsupported task format" }
        require(lines.last().isEmpty()) { "Truncated task file" }
        val payload = lines.dropLast(2).joinToString("\n") + "\n"
        require(lines[lines.lastIndex-1] == "sha256=" + hash(payload.toByteArray(Charsets.UTF_8))) { "Task checksum mismatch" }
        return lines.drop(1).dropLast(2).map { line ->
            val fields = line.split('\t')
            require(fields.size == 4 && fields[1] in listOf("0", "1")) { "Invalid task record" }
            val titleBytes = Base64.getDecoder().decode(fields[3])
            val title = titleBytes.toString(Charsets.UTF_8)
            require(title.toByteArray(Charsets.UTF_8).contentEquals(titleBytes)) { "Invalid title encoding" }
            TodoTask(fields[0], title, fields[1] == "1", fields[2].toLong())
        }.also(TodoTasks::validate).sortedWith(TodoTasks.ordering)
    }

    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    companion object { const val MAX_BYTES = 16 * 1024 * 1024 }
}
