package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.*
import java.io.StringReader
import java.io.StringWriter
import java.security.MessageDigest
import java.util.Properties

/** Versioned, checksummed local format. No Android/SDK objects cross this boundary. */
class LayoutCodec {
    fun encode(pots: List<FlowerpotData>): String {
        LayoutValidation.validate(pots)
        val fields = Properties()
        fields["version"] = "1"
        fields["count"] = pots.size.toString()
        pots.forEachIndexed { index, pot ->
            fields["pot.$index.id"] = pot.id
            val (p, q, s) = pot.transform
            fields["pot.$index.transform"] = listOf(p.x,p.y,p.z,q.x,q.y,q.z,q.w,s.x,s.y,s.z).joinToString(",")
        }
        fields["checksum"] = checksum(fields)
        return StringWriter().also { fields.store(it, "MagicGarden layout") }.toString()
    }

    fun decode(text: String): List<FlowerpotData> {
        require(text.length <= 256_000) { "Layout is too large" }
        val fields = Properties().apply { load(StringReader(text)) }
        require(fields.getProperty("version") == "1") { "Unsupported layout version" }
        require(fields.remove("checksum") == checksum(fields)) { "Layout checksum mismatch" }
        val count = fields.getProperty("count")?.toIntOrNull()
            ?: error("Missing pot count")
        require(count in 0..LayoutValidation.MAX_POTS) { "Invalid pot count" }
        require(fields.size == 2 + count * 2) { "Unexpected layout fields" }
        return (0 until count).map { index ->
            val id = checkNotNull(fields.getProperty("pot.$index.id")) { "Missing pot ID" }
            val values = checkNotNull(fields.getProperty("pot.$index.transform")) { "Missing transform" }
                .split(',').map { it.toFloat() }
            require(values.size == 10) { "Invalid transform size" }
            FlowerpotData(id, PotTransform(
                PotVector(values[0],values[1],values[2]),
                PotRotation(values[3],values[4],values[5],values[6]),
                PotVector(values[7],values[8],values[9]),
            ))
        }.also(LayoutValidation::validate)
    }

    private fun checksum(fields: Properties): String {
        val canonical = fields.stringPropertyNames().sorted().joinToString("\n") { "$it=${fields.getProperty(it)}" }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
