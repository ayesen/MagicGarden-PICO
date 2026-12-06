package com.ivory.magicgardenspatial.domain.developer

import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.platform.DeveloperProfiles
import com.ivory.magicgardenspatial.ui.developer.DeveloperPanelController
import com.ivory.magicgardenspatial.ui.garden.PlantAccess
import com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DeveloperResetTest {
    @get:Rule val temp=TemporaryFolder()
    private val config get()=RewardTableCodec().decode(listOf(File("src/main/assets/config/magic-tree-rewards.json"),File("app/src/main/assets/config/magic-tree-rewards.json")).first {it.exists()}.readBytes())
    private fun root():File=temp.newFolder().also {dir ->
        for(name in listOf("garden-layout-v1.properties","tomato-clock-v1.properties","todo-tree-v1.properties","room-garden-layout-v1.properties","main-hud-layout-v1.properties")) File(dir,name).writeText("protected spatial state $name")
        val rewards=ProductivityRewards(config,FileProgressionRepository(File(dir,"progression-v1.bin"),config))
        fun complete(id:String) {assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted(id)))}
        complete("tutorial");rewards.claimReward(FixedTutorial.Pomodoro.id)
        complete("ivy-one");complete("ivy-two");rewards.claimReward("unlock_magic_ivy")
        complete("mushroom-one");complete("mushroom-two");complete("mushroom-three");rewards.claimReward("gift_mushroom_cluster")
        complete("upgrade-one");complete("upgrade-two");complete("upgrade-three");rewards.claimReward("ivy_capacity_plus_one")
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(listOf(TodoTask("00000000-0000-0000-0000-000000000001","Completed task",true,1),TodoTask("00000000-0000-0000-0000-000000000002","Unfinished task",false,2)))
        PomodoroSession(FileTimerRepository(File(dir,"pomodoro-timer-v1.txt")),MonotonicClock {0})
    }
    private fun owner(dir:File,space:()->Long={Long.MAX_VALUE},debug:Boolean=true)=DeveloperProfiles(dir,debug,config,
        files=DeveloperProfileFiles(dir,space),activateTimers=false)
    private suspend fun act(owner:DeveloperProfiles,action:DeveloperAction)=owner.perform(action,owner.services.value.epoch)
    private fun bytes(dir:File)=dir.listFiles()!!.filter {it.isFile}.associate {it.name to it.readBytes().toList()}
    /** 5B: building services classifies the guide once and adds only that file; every existing file is untouched. */
    private fun unchangedExceptGuide(original:Map<String,List<Byte>>,dir:File) {
        val now=bytes(dir)
        assertEquals(original,now.filterKeys {it in original})
        assertEquals(setOf(FileOnboardingRepository.NAME),now.keys-original.keys)
        assertEquals(com.ivory.magicgardenspatial.domain.onboarding.OnboardingFlags.Legacy,FileOnboardingRepository(File(dir,FileOnboardingRepository.NAME)).load())
    }

    /** Headset QA P2-6: only "Reset Test Progress" of an isolated profile makes the Full Space placement run again. */
    @Test fun resetTestProgressDropsTheFullSurfaceReceiptOfTheTestProfileOnly()=runBlocking {
        val root=root()
        File(root,DeveloperProfileFiles.FULL_SURFACE).writeText("version=1\nsettled=MAGIC_TREE,TOMATO_CLOCK,TODO_TREE\n")
        assertEquals(com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker.FILE,DeveloperProfileFiles.FULL_SURFACE)
        val original=bytes(root);val o=owner(root)
        assertTrue(o.services.value.fullSurface.unsettled().isEmpty())
        act(o,DeveloperAction.CreateTest);assertTrue(o.services.value.fullSurface.unsettled().isEmpty())
        act(o,DeveloperAction.Tasks);assertTrue(o.services.value.fullSurface.unsettled().isEmpty())
        act(o,DeveloperAction.Rewards);assertTrue(o.services.value.fullSurface.unsettled().isEmpty())
        act(o,DeveloperAction.All)
        assertEquals(com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker.Core,o.services.value.fullSurface.unsettled())
        // A placement in the reset profile writes its own receipt; the Player's files are byte-identical.
        assertTrue(o.services.value.fullSurface.settle(setOf(com.ivory.magicgardenspatial.domain.model.SpatialObjectType.MAGIC_TREE)))
        assertEquals(original,bytes(root).filterKeys {it in original})
        act(o,DeveloperAction.ReturnPlayer);assertTrue(o.services.value.fullSurface.unsettled().isEmpty())
    }
    /** Headset QA round 2 (P1-B): "Reset Test Progress" clears every timer state; other actions discard an unfinished session. */
    @Test fun resetTestProgressClearsTimerStateAndProfileSwitchesDiscardUnfinishedSessions()=runBlocking {
        val root=root();val original=bytes(root);val o=owner(root)
        act(o,DeveloperAction.CreateTest)
        fun timer()=FileTimerRepository(File(o.services.value.directory,"pomodoro-timer-v1.txt"))
        timer().save(TimerSnapshot(TimerPhase.Completed,1_500_000L,0L,SessionType.Focus))
        act(o,DeveloperAction.Tasks);assertEquals(TimerPhase.Completed,timer().load()!!.phase)
        act(o,DeveloperAction.All);assertEquals(initialTimerSnapshot(),timer().load())
        for(phase in listOf(TimerPhase.Running,TimerPhase.Paused)) {
            timer().save(TimerSnapshot(phase,300_000L,1_234L,SessionType.ShortBreak))
            act(o,DeveloperAction.Rewards);assertEquals(initialTimerSnapshot(),timer().load())
            assertEquals(initialTimerSnapshot(),o.services.value.timer.state.value ?: initialTimerSnapshot())
        }
        assertEquals(original,bytes(root).filterKeys {it in original})
    }
    @Test fun resetTasksKeepsGrantsAndBlocksRemovedTaskCallbacks()=runBlocking {
        val root=root();val original=bytes(root);val o=owner(root)
        act(o,DeveloperAction.CreateTest);val before=o.services.value
        act(o,DeveloperAction.Tasks);val now=o.services.value
        assertTrue(now.tasks.state.value.tasks.isEmpty());assertEquals(3,now.rewards.state.value.ivyCapacity)
        assertEquals(before.rewards.state.value.claimedStageIds,now.rewards.state.value.claimedStageIds)
        assertFalse(now.rewards.accept(ProductivityRewardEvent.TaskCompleted("00000000-0000-0000-0000-000000000001")))
        assertFalse(now.rewards.accept(ProductivityRewardEvent.TaskCompleted("00000000-0000-0000-0000-000000000002")))
        assertEquals(TaskResult.NotReady,before.tasks.create("late callback"))
        assertEquals(PlantRewardClaimResult.StorageUnavailable,before.rewards.claimReward(FixedTutorial.Pomodoro.id))
        assertEquals(original,bytes(root).filterKeys {it in original})
    }
    @Test fun rewardResetPreservesTasksAndOldClaimsCannotReplay()=runBlocking {
        val o=owner(root());act(o,DeveloperAction.CreateTest);act(o,DeveloperAction.Rewards)
        val now=o.services.value;val p=now.rewards.state.value
        assertEquals(2,now.tasks.state.value.totalCount);assertEquals(1,now.tasks.state.value.completedCount)
        assertEquals("0/1",NourishmentUiState.from(p,null).progress);assertFalse(PlantAccess.pomodoro(p))
        assertEquals(0,p.ivyCapacity);assertTrue(p.claimedStageIds.isEmpty())
        now.tasks.toggleCompletion("00000000-0000-0000-0000-000000000001");now.tasks.toggleCompletion("00000000-0000-0000-0000-000000000001")
        assertEquals(0,now.rewards.state.value.bottle!!.energy)
        now.tasks.toggleCompletion("00000000-0000-0000-0000-000000000002");assertEquals(1,now.rewards.state.value.bottle!!.energy)
        assertTrue(now.rewards.claimReward(FixedTutorial.Pomodoro.id) is PlantRewardClaimResult.Granted)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,now.rewards.claimReward(FixedTutorial.Pomodoro.id))
        assertEquals("0/2",NourishmentUiState.from(now.rewards.state.value,null).progress)
    }
    @Test fun combinedResetRestartsEmptyTutorialAndPersists()=runBlocking {
        val dir=root();val o=owner(dir);act(o,DeveloperAction.CreateTest);act(o,DeveloperAction.All)
        val restored=owner(dir);val state=restored.services.value
        assertTrue(state.isTest);assertTrue(state.tasks.state.value.tasks.isEmpty())
        assertEquals(setOf(PlantTypes.ToDoTree),state.rewards.state.value.unlockedPlants)
        assertTrue(state.rewards.state.value.unlockedFeatures.isEmpty());assertEquals(0,state.rewards.state.value.ivyCapacity)
        assertEquals("0/1",NourishmentUiState.from(state.rewards.state.value,null).progress)
        assertFalse(state.rewards.accept(ProductivityRewardEvent.TaskCompleted("00000000-0000-0000-0000-000000000001")))
        assertFalse(state.rewards.accept(ProductivityRewardEvent.TaskCompleted("00000000-0000-0000-0000-000000000002")))
        val task=(state.tasks.create("Fresh task") as TaskResult.Success).task!!
        state.tasks.toggleCompletion(task.id);assertEquals(1,state.rewards.state.value.bottle!!.energy)
    }
    @Test fun protectedProfileCannotBeResetAndReleaseIgnoresTestPointer()=runBlocking {
        val dir=root();val original=bytes(dir);val o=owner(dir)
        try {act(o,DeveloperAction.All);fail("Player reset accepted")} catch(_:IllegalStateException) {}
        unchangedExceptGuide(original,dir);act(o,DeveloperAction.CreateTest)
        val release=owner(dir,debug=false);assertFalse(release.services.value.isTest)
        try {act(release,DeveloperAction.Tasks);fail("Release reset accepted")} catch(_:IllegalStateException) {}
    }
    @Test fun verifiedUniqueBackupsAndReturnPreservePlayerFiles()=runBlocking {
        val dir=root();val original=bytes(dir);val o=owner(dir)
        act(o,DeveloperAction.CreateTest);act(o,DeveloperAction.All);act(o,DeveloperAction.ReturnPlayer)
        assertFalse(o.services.value.isTest);assertEquals(3,o.services.value.rewards.state.value.ivyCapacity)
        assertEquals(2,o.services.value.tasks.state.value.totalCount)
        assertEquals(original,bytes(dir).filterKeys {it in original})
        val backups=o.files.backups.listFiles()!!;assertEquals(3,backups.size)
        assertTrue(backups.all(o.files::verifyBackup))
        assertEquals(3,backups.map {it.name}.toSet().size)
    }
    @Test fun lowSpaceMakesNoBackupOrStateChanges()=runBlocking {
        val dir=root();val before=bytes(dir);val o=owner(dir,{0})
        assertFalse(o.storageReady())
        try {act(o,DeveloperAction.CreateTest);fail("Low-space operation accepted")} catch(_:IllegalStateException) {}
        unchangedExceptGuide(before,dir);assertFalse(o.files.backups.exists());assertFalse(o.services.value.isTest)
    }
    @Test fun interruptedGenerationsChooseOldOrNewWholeState() {
        for(point in listOf("backup-verified","generation-verified","before-pointer","after-pointer")) runBlocking {
            val dir=root();val seed=owner(dir);act(seed,DeveloperAction.CreateTest)
            val oldId=seed.files.selected();val current=seed.services.value
            val cp=current.rewards.developerSnapshot {it}
            val files=DeveloperProfileFiles(dir,{Long.MAX_VALUE}) {if(it==point) throw IllegalStateException("Simulated process death")}
            try {
                val candidate=files.stage(DeveloperAction.All,oldId,current.tasks.state.value.tasks,cp,config)
                files.commit(candidate);fail("Fault not reached")
            } catch(_:IllegalStateException) {}
            val restart=owner(dir).services.value
            if(point=="after-pointer") {assertTrue(restart.tasks.state.value.tasks.isEmpty());assertEquals(0,restart.rewards.state.value.ivyCapacity)}
            else {assertEquals(oldId,restart.id);assertEquals(2,restart.tasks.state.value.totalCount);assertEquals(3,restart.rewards.state.value.ivyCapacity)}
        }
    }
    @Test fun corruptedBackupBlocksCommitAndKeepsActiveGeneration()=runBlocking {
        val dir=root();val o=owner(dir);act(o,DeveloperAction.CreateTest);val current=o.services.value
        val cp=current.rewards.developerSnapshot {it};val candidate=o.files.stage(DeveloperAction.All,current.id,current.tasks.state.value.tasks,cp,config)
        File(candidate.backup,"progression-v1.bin").appendText("corrupt")
        assertFalse(o.files.verifyBackup(candidate.backup))
        try {o.files.commit(candidate);fail("Damaged backup accepted")} catch(_:IllegalStateException) {}
        assertEquals(current.id,o.files.selected())
    }
    @Test fun reportingFailureAfterAtomicRenamePublishesCommittedGenerationOnce()=runBlocking {
        val dir=root();val first=owner(dir);act(first,DeveloperAction.CreateTest)
        val files=DeveloperProfileFiles(dir,{Long.MAX_VALUE}) {if(it=="after-pointer") throw IllegalStateException("Post-commit reporting failed")}
        val o=DeveloperProfiles(dir,true,config,files=files,activateTimers=false)
        val previous=o.services.value
        act(o,DeveloperAction.All)
        assertEquals(files.selected(),o.services.value.id)
        assertTrue(o.services.value.tasks.state.value.tasks.isEmpty())
        assertEquals(0,o.services.value.rewards.state.value.ivyCapacity)
        assertFalse(previous.rewards.accept(ProductivityRewardEvent.TaskCompleted("late")))
        assertEquals(o.services.value.id,owner(dir).services.value.id)
        assertEquals(2,files.backups.listFiles()!!.size)
    }
    @Test fun pointerTraversalAndFutureSchemaFailClosed() {
        val dir=root();File(dir,"developer-active-profile-v1.txt").writeText("future-version\n../../player\n")
        val o=owner(dir);assertNotNull(o.services.value.blocked)
        assertNotNull(o.services.value.rewards.storageError.value)
        assertFalse(o.services.value.isTest)
    }
    @Test fun confirmationCancelledOnCloseOrHostChange()=runBlocking {
        val o=owner(root());val c=DeveloperPanelController(o);c.toggle();c.request(DeveloperAction.CreateTest)
        val token=c.state.value.confirmation!!.token;c.hostChanged("Full")
        c.confirm(token);assertFalse(o.services.value.isTest)
        c.request(DeveloperAction.CreateTest);c.close();assertNull(c.state.value.confirmation)
        assertFalse(DeveloperPanelController(o).state.value.open)
    }
    @Test fun doubleConfirmationAndStaleEpochCannotResetAgain()=runBlocking {
        val o=owner(root());val c=DeveloperPanelController(o);c.toggle();c.request(DeveloperAction.CreateTest)
        val token=c.state.value.confirmation!!.token
        coroutineScope {listOf(async {c.confirm(token)},async {c.confirm(token)}).awaitAll()}
        assertTrue(o.services.value.isTest);assertEquals(1,o.files.backups.listFiles()!!.size)
        val epoch=o.services.value.epoch;act(o,DeveloperAction.All)
        try {o.perform(DeveloperAction.Rewards,epoch);fail("Stale operation accepted")} catch(_:IllegalStateException) {}
        assertEquals(2,o.files.backups.listFiles()!!.size)
    }
    @Test fun activePaintingRejectsConfirmation()=runBlocking {
        val o=owner(root());val c=DeveloperPanelController(o) {false};c.toggle();c.request(DeveloperAction.CreateTest)
        c.confirm(c.state.value.confirmation!!.token)
        assertFalse(o.services.value.isTest);assertFalse(o.files.backups.exists());assertTrue(c.state.value.message!!.contains("Exit Plant Ivy"))
    }
    @Test fun resetCapacityRetainsSceneryUntilManualErase() {
        val guard=DeveloperIvyRetention();assertEquals(3,guard.limit("old",3,3))
        assertEquals(3,guard.limit("reset",2,3));assertTrue(guard.retainingExcess)
        assertEquals(2,guard.limit("reset",2,2));assertFalse(guard.retainingExcess)
        assertEquals(2,guard.limit("reset",2,1))
        assertEquals(10,guard.limit("ten",10,1))
        assertEquals(10,guard.limit("again",2,10));assertTrue(guard.retainingExcess)
    }
}
