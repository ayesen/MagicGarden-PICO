package com.ivory.magicgardenspatial.data.developer

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Explicit opt-in overlay for one active developer generation. Player files are read-only sources. */
object QaPlantPlacement {
    const val Overlay="plant-placement-v1"
    val names=listOf("garden-layout-v1.properties","tomato-clock-v1.properties","todo-tree-v1.properties",
        "room-garden-layout-v1.properties","magic-tree-shared-v1.properties","magic-tree-full-v1.properties")
    data class Result(val directory:File,val backup:File?,val applied:Boolean)
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
    private fun durable(file:File,bytes:ByteArray) {FileOutputStream(file).use {it.write(bytes);it.fd.sync()}}
    private fun stamp(id:String)="qa-plant-placement-v1\n$id\n"

    /** A domain reset must carry current opted-in QA poses forward, never recalibrate them. */
    fun inherit(player:File,sourceId:String,candidate:File) {
        val source=directory(player,sourceId,true)
        if(source.canonicalFile==player.canonicalFile) return
        val target=File(candidate,Overlay).apply {check(mkdir())}
        for(name in names) File(source,name).takeIf {it.exists()}?.let {file ->
            val bytes=file.readBytes();durable(File(target,name),bytes)
            check(File(target,name).readBytes().contentEquals(bytes))
        }
        durable(File(target,"ready-v1.txt"),stamp(candidate.name).toByteArray())
    }

    fun directory(player:File,id:String,debug:Boolean):File {
        if(!debug || id=="player") return player
        val generation=DeveloperProfileFiles(player).directory(id)
        val overlay=File(generation,Overlay).canonicalFile
        require(overlay.parentFile==generation.canonicalFile)
        if(!overlay.exists()) return player // No opt-in: existing production placement precedence.
        check(overlay.isDirectory && File(overlay,"ready-v1.txt").readText()==stamp(id)) {"Invalid QA placement overlay; preserved"}
        return overlay
    }

    fun verifyBackup(folder:File):Boolean=runCatching {
        val lines=File(folder,"manifest-v1.txt").readLines()
        require(lines.first()=="qa-plant-backup-v1")
        val entries=lines.drop(3)
        require(entries.size==names.size+1)
        require(entries.map {it.substringBefore('=')}.toSet()==(names+"old-values.txt").toSet())
        for(line in entries) {
            val name=line.substringBefore('=');val expected=line.substringAfter('=');val file=File(folder,name)
            require(if(expected=="-") !file.exists() else file.isFile && hash(file.readBytes())==expected)
        }
        true
    }.getOrDefault(false)

    /** Run before opening scene/stores. A repeat is a no-op, so subsequent manual moves survive. */
    fun recalibrate(player:File,expectedId:String,debug:Boolean):Result {
        check(debug && expectedId!="player") {"Calibration is restricted to the active isolated QA profile"}
        val profiles=DeveloperProfileFiles(player)
        check(profiles.selected()==expectedId) {"Active profile changed; no calibration"}
        val generation=profiles.directory(expectedId)
        val target=File(generation,Overlay)
        if(target.exists()) return Result(directory(player,expectedId,true),null,false)
        val bytes=names.associateWith {name ->File(player,name).takeIf {it.exists()}?.readBytes()}
        val backup=File(generation,"plant-placement-backup-${UUID.randomUUID()}").apply {check(mkdir())}
        bytes.forEach {(name,data)->if(data!=null) durable(File(backup,name),data)}
        val old=buildString {
            append("Original placement records before one-time QA calibration\n")
            for(name in names) {
                append("$name:\n")
                if(bytes[name]==null) append("  missing\n")
                else FileLayoutRepository(File(backup,name)).load()?.forEach {append("  ${it.id}: ${it.transform}\n")}
            }
        }.toByteArray()
        durable(File(backup,"old-values.txt"),old)
        val manifest="qa-plant-backup-v1\nprofile=$expectedId\nsource=${player.canonicalPath}\n"+
            (bytes+("old-values.txt" to old)).entries.joinToString("\n") {it.key+"="+(it.value?.let(::hash) ?: "-")}+"\n"
        durable(File(backup,"manifest-v1.txt"),manifest.toByteArray())
        check(verifyBackup(backup)) {"Backup verification failed; no placement change"}
        val staged=File(generation,"plant-placement-pending-${UUID.randomUUID()}").apply {check(mkdir())}
        bytes.forEach {(name,data)->if(data!=null) durable(File(staged,name),data)}
        fun replace(name:String,type:SpatialObjectType,full:Boolean,id:String?=null) {
            val repo=FileLayoutRepository(File(staged,name))
            val previous=repo.load()
            require(previous==null || previous.size==1) {"Invalid singleton placement; preserved"}
            val identity=previous?.single()?.id ?: id ?: UUID.randomUUID().toString()
            if(id!=null) require(identity==id) {"Wrong singleton identity; preserved"}
            repo.save(listOf(FlowerpotData(identity,CorePlantArrangement.pose(type,full))))
        }
        replace("tomato-clock-v1.properties",SpatialObjectType.TOMATO_CLOCK,false)
        replace("todo-tree-v1.properties",SpatialObjectType.TODO_TREE,false)
        replace("magic-tree-shared-v1.properties",SpatialObjectType.MAGIC_TREE,false,MagicTreeModel.SharedId)
        replace("magic-tree-full-v1.properties",SpatialObjectType.MAGIC_TREE,true,MagicTreeModel.FullId)
        val room=FileRoomGardenLayoutRepository(staged)
        val previousRoom=room.load() ?: RoomGardenLayout.initial()
        room.save(previousRoom.copy(clock=previousRoom.clock.copy(transform=CorePlantArrangement.pose(SpatialObjectType.TOMATO_CLOCK,true)),
            tree=previousRoom.tree.copy(transform=CorePlantArrangement.pose(SpatialObjectType.TODO_TREE,true))))
        check(verifyBackup(backup))
        check(names.all {name ->File(player,name).takeIf {it.exists()}?.readBytes().let {now ->
            val before=bytes[name];if(before==null) now==null else now!=null && before.contentEquals(now)
        }}) {"Source placements changed concurrently; no overlay published"}
        check(profiles.selected()==expectedId) {"Active profile changed; no overlay published"}
        durable(File(staged,"ready-v1.txt"),stamp(expectedId).toByteArray())
        Files.move(staged.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE)
        return Result(directory(player,expectedId,true),backup,true)
    }
}
