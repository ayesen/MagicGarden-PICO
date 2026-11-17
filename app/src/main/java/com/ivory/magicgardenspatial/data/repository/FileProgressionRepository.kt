package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.progression.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Independent versioned snapshot, using the existing fsync + same-directory atomic rename pattern. */
class FileProgressionRepository(
    private val file: File,
    private val configuration: PlantRewardConfiguration = PlantRewardConfiguration(),
) : ProgressionRepository {
    @Synchronized override fun load(): ProgressionCheckpoint? {
        if (!file.exists()) return null
        require(file.length() in 36..MAX_BYTES.toLong()) { "Invalid progression file size" }
        return decode(file.readBytes())
    }

    @Synchronized override fun save(checkpoint: ProgressionCheckpoint) {
        checkpoint.restore(configuration)
        // Never overwrite an unsupported/corrupt previous save with a default state.
        load()
        val bytes = encode(checkpoint)
        require(bytes.size <= MAX_BYTES) { "Progression file too large" }
        decode(bytes) // A successful write must always be readable by this version, including collection limits.
        file.parentFile?.let { check(it.isDirectory || it.mkdirs()) }
        if(file.exists()) {
            val old=file.readBytes()
            if(DataInputStream(ByteArrayInputStream(old)).use {it.readInt();it.readInt()}==1) {
                val archive=File(file.path+".schema1")
                if(!archive.exists()) atomicWrite(archive,old)
            }
        }
        atomicWrite(file,bytes)
    }

    private fun atomicWrite(target: File,bytes: ByteArray) {
        val temporary = File(target.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(bytes); it.fd.sync() }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temporary.delete() }
    }

    private fun encode(value: ProgressionCheckpoint): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { out ->
            out.writeInt(MAGIC); out.writeInt(VERSION); out.writeUTF(value.configuration)
            fun strings(values: Collection<String>) { out.writeInt(values.size); values.forEach(out::writeUTF) }
            strings(value.claimedStages)
            out.writeInt(value.stage); out.writeInt(value.energy); out.writeInt(value.requiredEnergy)
            strings(value.plants.sorted()); strings(value.features.sorted()); out.writeInt(value.ivyCapacity)
            strings(value.tasks.sorted()); strings(value.sessions.sorted())
            strings(checkNotNull(value.claimedDefinitions).map(::stageKey))
            out.writeBoolean(value.activeDefinition!=null)
            value.activeDefinition?.let {out.writeUTF(stageKey(it))}
            val seeds=checkNotNull(value.seeds).toSortedMap()
            out.writeInt(seeds.size)
            seeds.forEach {(id,count)->out.writeUTF(id);out.writeInt(count)}
        }
        val payload = buffer.toByteArray()
        return payload + MessageDigest.getInstance("SHA-256").digest(payload)
    }

    private fun decode(bytes: ByteArray): ProgressionCheckpoint {
        val payload = bytes.copyOf(bytes.size - 32)
        require(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(payload), bytes.takeLast(32).toByteArray())) { "Progression checksum mismatch" }
        return DataInputStream(ByteArrayInputStream(payload)).use { input ->
            require(input.readInt() == MAGIC) { "Not a progression save" }
            val version=input.readInt()
            require(version in 1..VERSION) { "Unsupported progression version; save preserved" }
            val key = input.readUTF()
            fun strings(): List<String> {
                val count = input.readInt()
                require(count in 0..100_000 && count <= input.available() / 2) { "Invalid progression collection size" }
                val values = List(count) { input.readUTF() }
                require(values.toSet().size == values.size) { "Duplicate saved identity" }
                return values
            }
            val claims = strings()
            val stage = input.readInt(); val energy = input.readInt(); val required = input.readInt()
            val plants = strings().toSet(); val features = strings().toSet(); val capacity = input.readInt()
            val tasks=strings().toSet(); val sessions=strings().toSet()
            val history=if(version==2) strings().map(::stageFromKey) else null
            val active=if(version==2 && input.readBoolean()) stageFromKey(input.readUTF()) else null
            val seeds=if(version==2) {
                val count=input.readInt(); require(count in 0..100_000 && count<=input.available()/6)
                val result=linkedMapOf<String,Int>()
                repeat(count) {val id=input.readUTF();require(id !in result);result[id]=input.readInt()}
                result
            } else null
            val value = ProgressionCheckpoint(key, claims, stage, energy, required, plants, features, capacity,
                tasks,sessions,history,active,seeds)
            require(input.available() == 0) { "Trailing progression data" }
            // Validate committed data independently of new future offers in an edited table.
            value.restore(configuration,includeNewStages=false)
            value
        }
    }

    companion object {
        private const val MAGIC = 0x4d475052 // MGPR
        private const val VERSION = 2
        const val MAX_BYTES = 4 * 1024 * 1024
    }
}
