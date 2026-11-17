package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.ivy.IvySnapshot
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

/** Explicit developer destruction only. Preserve raw evidence, including unresolved/corrupt records. */
object IvyClearService {
    private val names=listOf(FileIvyRepository.NAME,FileIvyRepository.NAME+".bak",FileIvyRepository.NAME+".tmp",FileIvyRepository.NAME+".bak.tmp")
    data class Cleared(val snapshot:IvySnapshot,val backup:File)
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
    private fun durable(file:File,bytes:ByteArray)=FileOutputStream(file).use {it.write(bytes);it.fd.sync()}
    fun verifyBackup(folder:File):Boolean=runCatching {
        val lines=File(folder,"manifest-v1.txt").readLines()
        require(lines.size==3+names.size && lines[0]=="ivy-clear-backup-v1")
        val entries=lines.drop(3)
        require(entries.map {it.substringBefore('=')}.toSet()==names.toSet())
        entries.forEach {
            val file=File(folder,it.substringBefore('='));val expected=it.substringAfter('=')
            require(if(expected=="-") !file.exists() else file.isFile && hash(file.readBytes())==expected)
        };true
    }.getOrDefault(false)
    fun clear(repository:FileIvyRepository,backups:File,profile:String,verified:(File)->Unit={}):Cleared {
        require(backups.isDirectory || backups.mkdirs())
        val folder=File(backups,"ivy-${UUID.randomUUID()}").apply {check(mkdir())}
        val bytes=names.associateWith {name ->File(repository.file.parentFile,name).takeIf {it.exists()}?.let {
            require(it.isFile && it.length()<=FileIvyRepository.MAX_BYTES);it.readBytes()
        }}
        bytes.forEach {(name,data)->if(data!=null) durable(File(folder,name),data)}
        val manifest="ivy-clear-backup-v1\nprofile=$profile\nsource=${repository.file.canonicalPath}\n"+
            bytes.entries.joinToString("\n") {it.key+"="+(it.value?.let(::hash) ?: "-")}+"\n"
        durable(File(folder,"manifest-v1.txt"),manifest.toByteArray())
        check(verifyBackup(folder)) {"Ivy backup verification failed; nothing cleared"}
        verified(folder)
        val empty=IvySnapshot(repository.load().snapshot.nextId)
        try {repository.replaceWithEmpty(empty)}
        catch(e:Exception) {throw IllegalStateException("Ivy clear failed; verified backup: ${folder.absolutePath}",e)}
        check(repository.load().let {it.error==null && it.snapshot==empty})
        check(verifyBackup(folder))
        return Cleared(empty,folder)
    }
}
