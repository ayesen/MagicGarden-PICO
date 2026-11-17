package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.onboarding.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Strict, checksummed text. Unknown or damaged content is rejected, never guessed. */
object OnboardingCodec {
    const val HEADER = "magic-garden-onboarding-v1"
    const val MAX_BYTES = 1024
    private const val OPTIONAL = "ivyIntroSeen"
    private val keys = listOf("origin", "welcomeSeen", "todoSeedPlanted", "otherSpaceSeen", "pomodoroIntroSeen", "finished")

    private fun hash(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    fun encode(flags: OnboardingFlags): ByteArray {
        val body = HEADER + "\n" +
            "origin=" + flags.origin.name.lowercase() + "\n" +
            "welcomeSeen=" + flags.welcomeSeen + "\n" +
            "todoSeedPlanted=" + flags.todoSeedPlanted + "\n" +
            "otherSpaceSeen=" + flags.otherSpaceSeen + "\n" +
            "pomodoroIntroSeen=" + flags.pomodoroIntroSeen + "\n" +
            "finished=" + flags.finished.name.lowercase() + "\n" +
            // Optional seventh field, written only once it is true: files of players who have not
            // reached Magic Ivy keep the first v1 layout byte for byte.
            (if (flags.ivyIntroSeen) "$OPTIONAL=true\n" else "")
        return (body + "sha256=" + hash(body) + "\n").toByteArray(Charsets.UTF_8)
    }

    fun decode(bytes: ByteArray): OnboardingFlags {
        require(bytes.size <= MAX_BYTES) { "Onboarding file too large" }
        val text = String(bytes, Charsets.UTF_8)
        val lines = text.split('\n')
        val extra = lines.size == keys.size + 4
        require((lines.size == keys.size + 3 || extra) && lines.last().isEmpty() && lines[0] == HEADER) { "Invalid onboarding file" }
        val fields = keys.size + if (extra) 1 else 0
        val body = lines.take(fields + 1).joinToString("\n") + "\n"
        require(lines[fields + 1] == "sha256=" + hash(body)) { "Onboarding checksum mismatch" }
        require(!extra || lines[keys.size + 1] == "$OPTIONAL=true") { "Invalid onboarding field" }
        val values = lines.subList(1, keys.size + 1).mapIndexed { index, line ->
            val pair = line.split('=')
            require(pair.size == 2 && pair[0] == keys[index]) { "Invalid onboarding field" }
            pair[1]
        }
        fun bool(value: String) = when (value) { "true" -> true; "false" -> false; else -> throw IllegalArgumentException("Invalid onboarding flag") }
        val origin = OnboardingOrigin.entries.firstOrNull { it.name.lowercase() == values[0] }
        val finished = OnboardingFinish.entries.firstOrNull { it.name.lowercase() == values[5] }
        require(origin != null && finished != null) { "Invalid onboarding value" }
        return OnboardingFlags(origin, bool(values[1]), bool(values[2]), bool(values[3]), bool(values[4]), finished, extra)
    }
}

/** Called on an IO worker; fsync then atomic rename, like the other small profile stores. */
class FileOnboardingRepository(private val file: File) : OnboardingRepository {
    @Synchronized override fun load(): OnboardingFlags? {
        if (!file.exists()) return null
        require(file.isFile && file.length() <= OnboardingCodec.MAX_BYTES) { "Onboarding file too large" }
        return OnboardingCodec.decode(file.readBytes())
    }

    @Synchronized override fun save(flags: OnboardingFlags) {
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) { "Cannot create onboarding directory" } }
        val temporary = File(file.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(OnboardingCodec.encode(flags)); it.fd.sync() }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    companion object { const val NAME = "onboarding-v1.properties" }
}
