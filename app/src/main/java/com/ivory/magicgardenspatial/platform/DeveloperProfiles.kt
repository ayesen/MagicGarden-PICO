package com.ivory.magicgardenspatial.platform

import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.domain.progression.PlantRewardConfiguration
import com.ivory.magicgardenspatial.domain.todo.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class GardenDataServices(val id:String,val directory:File,val rewards:ProductivityRewards,
    val tasks:TodoTaskStore,val timer:PomodoroRuntime,val blocked:String?=null) {
    val epoch=UUID.randomUUID().toString()
    /**
     * MVP B2 receipt: which Full Space core plants were already set on a surface or placed by the player.
     * Profile-owned (QA P2-6): the Player's file is in the Player directory as before; an isolated test
     * generation has its own, and "Reset Test Progress" starts a generation without one.
     */
    val fullSurface=com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker(File(directory,com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker.FILE))
    val ivy=com.ivory.magicgardenspatial.domain.ivy.IvyStrokeStore(FileIvyRepository(File(directory,FileIvyRepository.NAME)),blocked!=null)
    /** 5B guide state. Presentation only; classified once from existing play evidence when the file is missing. */
    val onboarding=com.ivory.magicgardenspatial.domain.onboarding.OnboardingStore(
        FileOnboardingRepository(File(directory,FileOnboardingRepository.NAME)),readOnly=blocked!=null) {
        File(directory,"progression-v1.bin").exists() ||
            FileTodoTaskRepository(File(directory,"todo-tasks-v1.txt")).load().tasks.isNotEmpty()
    }
    /** v1.1: the room garden's Inventory card and star-button cue. Presentation only; its own new file. Never part of a DEV copy or reset. */
    val inventoryGuide=com.ivory.magicgardenspatial.domain.onboarding.InventoryGuideStore(
        File(directory,com.ivory.magicgardenspatial.domain.onboarding.InventoryGuideStore.NAME),readOnly=blocked!=null)
    /** 5B revision: stage-0 gift and reveal-after-Confirm. Presentation only; in memory except the gift receipt. */
    val delivery=com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery(rewards,onboarding,tasks).also {
        com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery.bind(rewards,it)}
    /** v1.1 decorative items placed in the Full Space garden. Positions only; the ledger counts the seeds. */
    val decor=com.ivory.magicgardenspatial.domain.decor.DecorStore(FileDecorRepository(File(directory,FileDecorRepository.NAME)),blocked!=null)
    /** v1.1 wall items: world anchor references, a new separate file. Never part of a DEV copy or reset. */
    val wallAnchors=com.ivory.magicgardenspatial.domain.decor.WallAnchorStore(com.ivory.magicgardenspatial.data.repository.FileWallAnchorRepository(
        File(directory,com.ivory.magicgardenspatial.data.repository.FileWallAnchorRepository.NAME)),blocked!=null)
    /** Round 7: the real-room garden's reference anchor, a new separate file. Never part of a DEV copy or reset. */
    val roomFrame=com.ivory.magicgardenspatial.data.repository.RoomFrameStore(File(directory,com.ivory.magicgardenspatial.data.repository.RoomFrameStore.NAME),blocked!=null)
    // v1.1 Immersive Garden: its own files, created on first use only. The real-room files above are not touched in that mode.
    private val immersiveIvyLazy=lazy {com.ivory.magicgardenspatial.domain.ivy.IvyStrokeStore(FileIvyRepository(File(directory,IMMERSIVE_IVY)),blocked!=null)}
    val immersiveIvy by immersiveIvyLazy
    private val immersiveDecorLazy=lazy {com.ivory.magicgardenspatial.domain.decor.DecorStore(FileDecorRepository(File(directory,IMMERSIVE_DECOR)),blocked!=null)}
    val immersiveDecor by immersiveDecorLazy
    val immersiveSurface by lazy {com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker(File(directory,IMMERSIVE_SURFACE))}
    /** The strokes, decorations and placement receipt of the garden that is open. */
    fun strokes(immersive:Boolean)=if(immersive) immersiveIvy else ivy
    fun decor(immersive:Boolean)=if(immersive) immersiveDecor else decor
    fun surface(immersive:Boolean)=if(immersive) immersiveSurface else fullSurface
    val isTest get()=id!="player"
    fun retire() {tasks.retireForDeveloperProfile();rewards.retireForDeveloperProfile();timer.retireForDeveloperProfile();ivy.retire();onboarding.retire();decor.retire()
        if(immersiveIvyLazy.isInitialized()) immersiveIvy.retire();if(immersiveDecorLazy.isInitialized()) immersiveDecor.retire()
        com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery.unbind(rewards)}
}

/** v1.1 Immersive Garden save files (per profile directory). Never part of a DEV copy or reset. */
const val IMMERSIVE_IVY="ivy-immersive-strokes-v1.bin"
const val IMMERSIVE_DECOR="garden-decorations-immersive-v1.properties"
const val IMMERSIVE_SURFACE="immersive-surface-placement-v1.properties"

/** Process-owned profile boundary. Scenes and spatial-layout owners are deliberately not replaced. */
class DeveloperProfiles(val player:File,val debugBuild:Boolean,private val config:PlantRewardConfiguration,
    private val configError:String?=null, val files:DeveloperProfileFiles=DeveloperProfileFiles(player),
    private val activateTimers:Boolean=true,private val dataChanged:suspend ()->Unit={}) {
    private val mutex=Mutex()
    /** 1.1.0 "Start over": the folder of the player's garden in use ([player] itself until the first Start over). */
    val gardens=PlayerGardens(player)
    private fun build(id:String,path:File,strict:Boolean,blocked:String?=null):GardenDataServices {
        val error=blocked ?: configError
        val rewards=ProductivityRewards(config,FileProgressionRepository(File(path,"progression-v1.bin"),config),error)
        val repository=FileTodoTaskRepository(File(path,"todo-tasks-v1.txt"))
        val loaded=if(strict) repository.load() else if(error!=null) runCatching {repository.load()}.getOrNull() else null
        if(strict) {check(!checkNotNull(loaded).recoveryRequired);check(rewards.storageError.value==null) {rewards.storageError.value ?: "Invalid progression"}}
        val snapshot=if(strict) FileTimerRepository(File(path,"pomodoro-timer-v1.txt")).load() else if(error!=null) runCatching {FileTimerRepository(File(path,"pomodoro-timer-v1.txt")).load()}.getOrNull() else null
        val tasks=TodoTaskStore(repository,rewards=rewards,initialTasks=loaded?.tasks,readOnly=error!=null)
        return GardenDataServices(id,path,rewards,tasks,PomodoroRuntime(path,rewards=rewards,
            startPolling=false,initialSnapshot=snapshot,readOnly=error!=null),error)
    }
    private fun initial():GardenDataServices {
        if(!debugBuild) return build("player",gardens.current(),false)
        return try {
            val id=files.selected();build(id,if(id=="player") gardens.current() else files.directory(id),id!="player")
        } catch(e:Exception) {
            // Never silently activate writable player data after a broken developer pointer.
            build("player",gardens.current(),false,"Developer profile could not restore; protected player is read-only. ${e.message}")
        }
    }
    private val mutable=MutableStateFlow(initial())
    val services=mutable.asStateFlow()
    @Volatile var busy=false;private set
    init {if(activateTimers) mutable.value.timer.activate()}
    suspend fun storageReady():Boolean=withContext(Dispatchers.IO) {debugBuild && runCatching {files.spaceAvailable()}.getOrDefault(false)}

    /**
     * 1.1.0 "Start over" (player builds too). The current garden's files are copied into a new, hash-checked backup
     * folder; a new empty garden folder is selected; fresh services are published. Nothing of the earlier garden is
     * moved, rewritten or deleted, and its stores are retired first, so no late write can reach the new garden.
     * [flush] lets the host write what it still holds (plant poses) before the copy. Throws when the backup or the
     * new folder cannot be made; the garden in use is then unchanged.
     * @return the backup folder.
     */
    suspend fun startOver(flush:suspend (GardenDataServices)->Unit={}):File = withContext(NonCancellable+Dispatchers.IO) {
        mutex.withLock {
            val old=mutable.value
            check(!old.isTest) {"Start over is for the player's garden; a DEV test profile is active"}
            busy=true
            try {
                runCatching {withTimeoutOrNull(3_000) {flush(old)}}
                val backup=gardens.backup(old.directory)
                val folder=gardens.fresh()
                val next=build("player",folder,false)
                old.retire()
                mutable.value=next
                if(activateTimers) next.timer.activate()
                runCatching {dataChanged()}
                backup.folder
            } finally {busy=false}
        }
    }

    internal suspend fun perform(action:DeveloperAction,expectedEpoch:String):String = withContext(NonCancellable+Dispatchers.IO) {
        mutex.withLock {
            check(debugBuild) {"Developer reset tools are unavailable in player builds"}
            val old=mutable.value
            check(old.epoch==expectedEpoch) {"Profile changed; confirm again"}
            check(!action.resets || old.isTest) {"Use an isolated test profile before resetting"}
            check(old.blocked==null) {old.blocked ?: "Profile blocked"}
            check(files.spaceAvailable()) {"Insufficient storage: reset disabled; no files changed"}
            busy=true
            try {
                if(action==DeveloperAction.RemoveIvy) {
                    old.ivy.initialize()
                    old.ivy.clearAll(File(old.directory,"ivy-clear-backups-v1"),old.id)
                    dataChanged()
                    old.ivy.flush() // Includes identity retirement of an interrupted live draft during Main cleanup.
                    check(old.ivy.state.value.let {it.error==null && it.snapshot.strokes.isEmpty()})
                    return@withLock "Remove All Ivy completed. Active: ${old.id}; saved=0. Verified backup: ${old.ivy.clearBackup?.absolutePath}"
                }
                check(old.tasks.initialize() is TaskResult.Success) {"Tasks need recovery"}
                val result=old.ivy.snapshot {
                old.timer.developerSnapshot {
                    old.tasks.developerSnapshot {tasks ->
                        old.rewards.developerSnapshot {checkpoint ->
                            val candidate=if(action==DeveloperAction.ReturnPlayer) files.stageReturn(old.id)
                                else files.stage(action,old.id,tasks,checkpoint,config)
                            val next=build(candidate.id,if(candidate.id=="player") gardens.current() else candidate.directory,true)
                            try { files.commit(candidate) }
                            catch(failure:Exception) {
                                val selected=runCatching {files.selected()}
                                if(selected.isFailure) {old.retire();throw IllegalStateException("Commit outcome uncertain; restart required. Backup: ${candidate.backup}",failure)}
                                if(selected.getOrNull()!=candidate.id) throw failure
                                // Rename succeeded despite a later IO/reporting failure. Finish the publication.
                            }
                            old.retire()
                            mutable.value=next
                            if(activateTimers) next.timer.activate()
                            "${action.title} completed. Active: ${if(next.isTest) "TEST ${next.id}" else "protected player"}. Verified backup: ${candidate.backup.absolutePath}"
                        }
                    }
                }
                }
                dataChanged()
                result
            } finally {busy=false}
        }
    }
}
