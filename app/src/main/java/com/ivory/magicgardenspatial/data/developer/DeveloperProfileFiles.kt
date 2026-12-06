package com.ivory.magicgardenspatial.data.developer

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.developer.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import com.ivory.magicgardenspatial.domain.todo.TodoTask
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Reset commits select a complete new generation; they never replace player files in place. */
class DeveloperProfileFiles(val player:File,
    private val space:()->Long = {player.usableSpace},
    private val fault:(String)->Unit = {}) {
    val profiles=File(player,"developer-profiles-v1")
    val backups=File(player,"developer-reset-backups-v1")
    private val pointer=File(player,"developer-active-profile-v1.txt")
    data class Candidate(val id:String,val directory:File,val backup:File)
    fun selected():String {
        if(!pointer.exists()) return "player"
        require(pointer.length()<256) {"Developer profile pointer too large; preserved"}
        val lines=pointer.readText().split('\n')
        require(lines.size==4 && lines[0]=="developer-pointer-v1" && lines[3].isEmpty()) {"Invalid developer pointer; preserved"}
        require(hash((lines.take(2).joinToString("\n")+"\n").toByteArray())==lines[2]) {"Developer pointer checksum mismatch; preserved"}
        validateId(lines[1]);return lines[1]
    }
    fun directory(id:String):File {
        validateId(id)
        if(id=="player") return player
        val path=File(profiles,id).canonicalFile
        require(profiles.canonicalFile.parentFile==player.canonicalFile)
        require(path.parentFile==profiles.canonicalFile && path.isDirectory) {"Missing developer generation; preserved"}
        require(File(path,"ready-v1.txt").length()<256)
        require(File(path,"ready-v1.txt").readText()=="developer-generation-v1\n$id\n") {"Incomplete developer generation; preserved"}
        return path
    }
    private fun validateId(id:String) {require(id=="player" || id.matches(Regex("g-[0-9a-f-]{36}"))) {"Invalid developer profile ID"}}
    fun spaceAvailable():Boolean = space()>=reserveBytes+4*16L*1024*1024
    private fun requireSpace(bytes:Long) {check(space()>=reserveBytes+4*bytes) {"Not enough free storage for verified backup and reset. No reset performed."}}
    private fun unique(parent:File,prefix:String):File {
        check(parent.isDirectory || parent.mkdirs()) {"Cannot create developer storage"}
        require(parent.canonicalFile.parentFile==player.canonicalFile) {"Developer storage escaped player directory"}
        val folder=File(parent,prefix+UUID.randomUUID())
        check(folder.mkdir()) {"Refuse to overwrite a developer backup/generation"}
        require(folder.canonicalFile.parentFile==parent.canonicalFile)
        return folder
    }
    private fun durable(file:File,bytes:ByteArray) {FileOutputStream(file).use {it.write(bytes);it.fd.sync()}}
    private fun snapshot(source:File):Map<String,ByteArray?> = names.associateWith {name ->
        val file=File(source,name)
        if(!file.exists()) null else {require(file.isFile && file.length()<=16*1024*1024) {"Save too large or invalid: $name"};file.readBytes()}
    }
    fun verifyBackup(folder:File):Boolean = runCatching {
        require(File(folder,"manifest-v1.txt").length()<=64*1024)
        val manifest=File(folder,"manifest-v1.txt").readLines()
        require(manifest.first()=="developer-backup-v1")
        val entries=manifest.drop(3)
        val keys=entries.map {it.substringBefore('=')}
        require(keys.size==keys.distinct().size)
        // Backups written before a file joined the profile set stay valid: accept every historical key set.
        require(keys.toSet() in listOf(names,guideNames,ivyNames,legacyNames).map {(it+"active-pointer.txt").toSet()})
        for(line in entries) {
            val pair=line.split('=');require(pair.size==2 && pair[0] in names+"active-pointer.txt")
            val file=File(folder,pair[0])
            require(if(pair[1]=="-") !file.exists() else file.isFile && hash(file.readBytes())==pair[1])
        }
        true
    }.getOrDefault(false)
    private fun backup(source:File,action:DeveloperAction):Pair<File,Map<String,ByteArray?>> {
        val bytes=snapshot(source);requireSpace(bytes.values.sumOf {it?.size?.toLong() ?: 0})
        val folder=unique(backups,"b-")
        val all=bytes+("active-pointer.txt" to pointer.takeIf {it.exists()}?.readBytes())
        for((name,data) in all) if(data!=null) durable(File(folder,name),data)
        val manifest="developer-backup-v1\n${action.name}\n${source.canonicalPath}\n"+
            all.entries.joinToString("\n") {it.key+"="+(it.value?.let(::hash) ?: "-")}+"\n"
        durable(File(folder,"manifest-v1.txt"),manifest.toByteArray())
        check(verifyBackup(folder)) {"Backup verification failed; reset blocked"}
        fault("backup-verified")
        return folder to bytes
    }
    fun stage(action:DeveloperAction,sourceId:String,tasks:List<TodoTask>,checkpoint:ProgressionCheckpoint,
        config:PlantRewardConfiguration):Candidate {
        check(action!=DeveloperAction.ReturnPlayer && action!=DeveloperAction.RemoveIvy)
        check(!action.resets || sourceId!="player") {"Reset is restricted to the CURRENT isolated test profile"}
        val source=directory(sourceId)
        val (backup,bytes)=backup(source,action)
        val candidate=unique(profiles,"g-")
        // v1.1: placed decorations follow the profile, except through "Reset Test Progress", which starts
        // without them (its ledger has no seeds). Only this unpublished test generation is written.
        for((name,data) in bytes) if(data!=null && !(action==DeveloperAction.All && name in decorNames)) durable(File(candidate,name),data)
        // QA P2-6: the Full Space surface receipt follows the profile, except through "Reset Test Progress":
        // a reset test profile has none, so the first Full Space placement runs again. Only this unpublished
        // test generation is written; the Player's receipt and every placement file stay as they are.
        if(action!=DeveloperAction.All) File(source,FULL_SURFACE).takeIf { it.isFile && it.length()<=1024 }?.let { durable(File(candidate,FULL_SURFACE),it.readBytes()) }
        val plan=DeveloperResetPlan.create(action,tasks,checkpoint,config)
        val taskRepo=FileTodoTaskRepository(File(candidate,"todo-tasks-v1.txt"))
        if(action==DeveloperAction.Tasks || action==DeveloperAction.All) {taskRepo.save(plan.tasks);taskRepo.save(plan.tasks)}
        else if(!File(candidate,"todo-tasks-v1.txt").exists()) taskRepo.save(plan.tasks)
        FileProgressionRepository(File(candidate,"progression-v1.bin"),config).save(plan.progression)
        // A profile switch behaves like a timer restart (QA round 2, P1-B): an unfinished session is discarded
        // without Stop/reward callbacks. "Reset Test Progress" clears every timer state of the new generation.
        val timer=FileTimerRepository(File(candidate,"pomodoro-timer-v1.txt"))
        val idle=com.ivory.magicgardenspatial.domain.timer.initialTimerSnapshot()
        if(action==DeveloperAction.All) timer.save(idle)
        else timer.load()?.takeIf {it.phase==TimerPhase.Running || it.phase==TimerPhase.Paused}?.let {timer.save(idle)}
        val loaded=taskRepo.load();check(!loaded.recoveryRequired && loaded.tasks.toSet()==plan.tasks.toSet())
        val restored=checkNotNull(FileProgressionRepository(File(candidate,"progression-v1.bin"),config).load())
        // Stage objects deliberately use reference identity; compare their serialized receipts instead.
        check(restored.claimedDefinitions?.map(::stageKey)==plan.progression.claimedDefinitions?.map(::stageKey))
        check(restored.activeDefinition?.let(::stageKey)==plan.progression.activeDefinition?.let(::stageKey))
        check(restored.copy(claimedDefinitions=plan.progression.claimedDefinitions,
            activeDefinition=plan.progression.activeDefinition)==plan.progression)
        timer.load()
        // A reset tutorial also restarts the guide. Other actions keep the copied guide state.
        if(action==DeveloperAction.Rewards || action==DeveloperAction.All)
            FileOnboardingRepository(File(candidate,FileOnboardingRepository.NAME)).save(com.ivory.magicgardenspatial.domain.onboarding.OnboardingFlags.Fresh)
        if(action.clearsIvy) {
            // Candidate is unpublished: tasks, rewards and Ivy become authoritative together at pointer rename.
            IvyClearService.clear(FileIvyRepository(File(candidate,FileIvyRepository.NAME)),File(candidate,"ivy-clear-backups-v1"),sourceId)
            check(FileIvyRepository(File(candidate,FileIvyRepository.NAME)).load().let {it.error==null && it.snapshot.strokes.isEmpty()})
        }
        check(verifyBackup(backup)) {"Backup changed during preparation"}
        QaPlantPlacement.inherit(player,sourceId,candidate)
        durable(File(candidate,"ready-v1.txt"),"developer-generation-v1\n${candidate.name}\n".toByteArray())
        fault("generation-verified")
        return Candidate(candidate.name,candidate,backup)
    }
    fun stageReturn(sourceId:String):Candidate {
        val (backup,_)=backup(directory(sourceId),DeveloperAction.ReturnPlayer)
        return Candidate("player",player,backup)
    }
    fun commit(candidate:Candidate) {
        check(verifyBackup(candidate.backup)) {"Backup verification failed before commit"}
        requireSpace(0)
        val payload="developer-pointer-v1\n${candidate.id}\n"
        val temp=File(player,"developer-active-profile-v1.tmp")
        durable(temp,(payload+hash(payload.toByteArray())+"\n").toByteArray())
        fault("before-pointer")
        Files.move(temp.toPath(),pointer.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        fault("after-pointer")
    }
    companion object {
        const val reserveBytes=64L*1024*1024
        /** Same name as `FullSurfaceMarker.FILE`; kept here so the data layer does not depend on the UI layer. */
        const val FULL_SURFACE="full-surface-placement-v1.properties"
        private val legacyNames=listOf("todo-tasks-v1.txt","todo-tasks-v1.txt.bak","progression-v1.bin","progression-v1.bin.schema1","pomodoro-timer-v1.txt")
        private val ivyNames=legacyNames+listOf(FileIvyRepository.NAME,FileIvyRepository.NAME+".bak")
        private val guideNames=ivyNames+FileOnboardingRepository.NAME
        private val decorNames=listOf(FileDecorRepository.NAME,FileDecorRepository.NAME+".bak")
        val names=guideNames+decorNames
        private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {"%02x".format(it)}
    }
}
