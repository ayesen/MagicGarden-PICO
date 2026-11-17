package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.platform.DeveloperProfiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class IvyDeletionTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-2f,0f,0f),SurfacePoint(2f,0f,0f),SurfacePoint(2f,3f,0f),SurfacePoint(-2f,3f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private fun stroke(id:Long)=IvySavedStroke(IvyPath(id,"wall",(0..50).map {SurfacePoint(it*.006f,1f,0f)},outwardNormal=SurfacePoint(0f,0f,1f)),id,wall,"stage")
    private suspend fun fixture(block:suspend (File)->Unit) {
        val dir=Files.createTempDirectory("ivy-delete").toFile()
        try {block(dir)} finally {dir.deleteRecursively()}
    }
    private fun config()=RewardTableCodec().decode(listOf(File("src/main/assets/config/magic-tree-rewards.json"),File("app/src/main/assets/config/magic-tree-rewards.json")).first {it.exists()}.readBytes())
    @Test fun lateAcceptCannotResurrectDeletedStrokeAfterRestart()=runBlocking {fixture {dir ->
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));val store=IvyStrokeStore(repo)
        store.initialize();store.accept(stroke(1)).await();store.accept(stroke(2)).await()
        store.remove(1).await();store.accept(stroke(1)).await();store.flush()
        assertEquals(listOf(2L),repo.load().snapshot.strokes.map {it.path.id})
        val restart=IvyStrokeStore(repo);restart.initialize();restart.accept(stroke(1)).await()
        assertEquals(listOf(2L),restart.state.value.snapshot.strokes.map {it.path.id})
    }}
    @Test fun resetTestProgressMustPublishEmptyIvyWithTasksAndTutorial()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        FileIvyRepository(File(dir,FileIvyRepository.NAME)).save(IvySnapshot(4,listOf(stroke(1),stroke(2),stroke(3))))
        val owner=DeveloperProfiles(dir,true,config(),activateTimers=false)
        owner.perform(DeveloperAction.CreateTest,owner.services.value.epoch)
        owner.perform(DeveloperAction.All,owner.services.value.epoch)
        val now=owner.services.value;now.ivy.initialize()
        assertTrue(now.ivy.state.value.snapshot.strokes.isEmpty())
        assertTrue(now.tasks.state.value.tasks.isEmpty());assertEquals(0,now.rewards.state.value.ivyCapacity)
        assertEquals(0,now.rewards.state.value.bottle!!.energy)
    }}
    @Test fun eraseExactlyOneOfThreeAndRepeatedRequestsPreserveOtherSources()=runBlocking {fixture {dir ->
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));repo.save(IvySnapshot(4,(1L..3).map(::stroke)))
        val store=IvyStrokeStore(repo);store.initialize()
        val others=store.state.value.snapshot.strokes.filter {it.path.id!=2L}
        store.remove(2).await();store.remove(2).await();store.anchor(2,"late",wall.pose).await()
        assertEquals(others,store.state.value.snapshot.strokes)
        assertFalse(store.allowsRestoration(2));assertTrue(store.allowsRestoration(1))
        assertEquals(others,repo.load().snapshot.strokes)
    }}
    @Test fun canceledAndDeletedUnresolvedSourcesRejectLateBindingAndAccept()=runBlocking {fixture {dir ->
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));val store=IvyStrokeStore(repo);store.initialize()
        store.accept(stroke(1).copy(session="unresolved-old-stage")).await()
        store.remove(1).await();store.remove(2).await() // Canceled draft consumes identity, not artwork.
        store.accept(stroke(1)).await();store.accept(stroke(2)).await();store.anchor(1,"late",wall.pose).await()
        assertTrue(repo.load().snapshot.strokes.isEmpty());assertEquals(3L,repo.load().snapshot.nextId)
    }}
    @Test fun eraseDoesNotBackfillOlderParkedRecordsWhileResolutionIsPending() {
        val window=IvyRestoreWindow();val saved=IvySnapshot(4,(1L..3).map(::stroke))
        assertEquals(listOf(2L,3L),window.select(saved,2,emptySet()).map {it.path.id})
        val deleted=saved.copy(strokes=saved.strokes.filterNot {it.path.id==3L})
        assertEquals(listOf(2L),window.select(deleted,2,setOf(2)).map {it.path.id})
        assertNull(IvySpatialBinding.bind(stroke(3),emptyMap(),"later",null,null))
        assertEquals(listOf(1L,2L),window.select(deleted,3,setOf(2)).map {it.path.id}) // Deliberate capacity upgrade only.
    }
    @Test fun removeAllInvalidatesOldGenerationCallbacksAndKeepsHighWaterAcrossRestart()=runBlocking {fixture {dir ->
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));val store=IvyStrokeStore(repo);store.initialize()
        (1L..3).forEach {store.accept(stroke(it)).await()};val lease=store.generation
        val before=repo.file.readBytes();store.clearAll(File(dir,"backups"),"qa")
        assertTrue(IvyClearService.verifyBackup(store.clearBackup!!))
        assertArrayEquals(before,File(store.clearBackup,FileIvyRepository.NAME).readBytes())
        store.accept(stroke(4),lease).await();store.accept(stroke(2),store.generation).await()
        assertTrue(store.state.value.snapshot.strokes.isEmpty());assertEquals(4L,repo.load().snapshot.nextId)
        val restored=IvyStrokeStore(repo);restored.initialize();assertTrue(restored.state.value.snapshot.strokes.isEmpty())
        restored.accept(stroke(4)).await();assertEquals(listOf(4L),repo.load().snapshot.strokes.map {it.path.id})
        assertTrue(FileIvyRepository.decode(File(repo.file.path+".bak").readBytes()).strokes.isEmpty())
    }}
    @Test fun removeAllPreservesOtherProfilesAndRewardsWithoutChangingProfileIdentity()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));repo.save(IvySnapshot(3,listOf(stroke(1),stroke(2))))
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false)
        o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        val active=o.services.value;val oldTasks=File(active.directory,"todo-tasks-v1.txt").readBytes()
        val oldRewards=File(active.directory,"progression-v1.bin").readBytes();val player=repo.file.readBytes()
        o.perform(DeveloperAction.RemoveIvy,active.epoch)
        assertSame(active,o.services.value);assertTrue(active.ivy.state.value.snapshot.strokes.isEmpty())
        assertArrayEquals(oldTasks,File(active.directory,"todo-tasks-v1.txt").readBytes())
        assertArrayEquals(oldRewards,File(active.directory,"progression-v1.bin").readBytes());assertArrayEquals(player,repo.file.readBytes())
    }}
    @Test fun tasksAndRewardsAlonePreserveAllIvyIncludingUnresolvedRecords()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val saved=IvySnapshot(3,listOf(stroke(1),stroke(2).copy(session="unresolved")))
        FileIvyRepository(File(dir,FileIvyRepository.NAME)).save(saved)
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false)
        o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        for(action in listOf(DeveloperAction.Tasks,DeveloperAction.Rewards)) {
            o.perform(action,o.services.value.epoch);o.services.value.ivy.initialize()
            assertEquals(saved,o.services.value.ivy.state.value.snapshot)
        }
    }}
    @Test fun clearFailureBeforeCommitReportsErrorAndKeepsOldAuthoritativePrimary()=runBlocking {fixture {dir ->
        val file=File(dir,FileIvyRepository.NAME);FileIvyRepository(file).save(IvySnapshot(3,listOf(stroke(1),stroke(2))))
        val before=file.readBytes()
        val repo=FileIvyRepository(file) {if(it=="before-rename:${file.name}") error("interrupted clear")}
        val store=IvyStrokeStore(repo);store.initialize()
        assertTrue(runCatching {store.clearAll(File(dir,"backups"),"qa")}.isFailure)
        assertNotNull(store.state.value.error);assertArrayEquals(before,file.readBytes())
        assertEquals(listOf(1L,2L),FileIvyRepository(file).load().snapshot.strokes.map {it.path.id})
        assertTrue(File(dir,"backups").listFiles()!!.all(IvyClearService::verifyBackup))
    }}
    @Test fun explicitClearPreservesCorruptBytesAndNeverRestoresOldBackupAutomatically()=runBlocking {fixture {dir ->
        val file=File(dir,FileIvyRepository.NAME);file.writeText("damaged source")
        File(file.path+".tmp").writeText("interrupted source evidence")
        File(file.path+".bak").writeBytes(FileIvyRepository.encode(IvySnapshot(3,listOf(stroke(1),stroke(2)))))
        val store=IvyStrokeStore(FileIvyRepository(file));store.initialize();assertNotNull(store.state.value.error)
        store.clearAll(File(dir,"backups"),"qa")
        assertNull(store.state.value.error);assertTrue(store.state.value.snapshot.strokes.isEmpty())
        assertEquals("damaged source",File(store.clearBackup,FileIvyRepository.NAME).readText())
        assertEquals("interrupted source evidence",File(store.clearBackup,FileIvyRepository.NAME+".tmp").readText())
        file.writeText("damaged after clear")
        assertTrue(FileIvyRepository(file).load().snapshot.strokes.isEmpty())
    }}
    @Test fun interruptedCombinedResetKeepsOldCompleteGenerationAndRecoverySeesNoPartialReset()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val saved=IvySnapshot(3,listOf(stroke(1),stroke(2)));FileIvyRepository(File(dir,FileIvyRepository.NAME)).save(saved)
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false);o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        val old=o.services.value
        val files=com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles(dir,{Long.MAX_VALUE}) {if(it=="before-pointer") error("reset interrupted")}
        val failing=DeveloperProfiles(dir,true,config(),files=files,activateTimers=false)
        assertTrue(runCatching {failing.perform(DeveloperAction.All,failing.services.value.epoch)}.isFailure)
        val restart=DeveloperProfiles(dir,true,config(),activateTimers=false);restart.services.value.ivy.initialize()
        assertEquals(old.id,restart.services.value.id);assertEquals(saved,restart.services.value.ivy.state.value.snapshot)
        assertTrue(files.backups.listFiles()!!.all(files::verifyBackup))
    }}
    @Test fun asyncRestoreAndWallResolutionCandidatesAreInvalidAfterErase()=runBlocking {fixture {dir ->
        val repo=FileIvyRepository(File(dir,FileIvyRepository.NAME));repo.save(IvySnapshot(4,(1L..3).map(::stroke)))
        val store=IvyStrokeStore(repo);store.initialize()
        val captured=store.state.value.snapshot.strokes[1];val lease=store.generation
        val resume=CompletableDeferred<Unit>()
        val late=async {resume.await();store.accept(captured,lease).await();store.anchor(2,"late",wall.pose).await()}
        store.remove(2).await();resume.complete(Unit);late.await()
        assertFalse(store.allowsAdmission(captured.path.id,lease));assertFalse(store.allowsRestoration(2))
        assertEquals(listOf(1L,3L),repo.load().snapshot.strokes.map {it.path.id})
        assertNotNull(IvySpatialBinding.bind(captured,mapOf(wall.id to wall),"stage",null,null))
        assertFalse("Even a geometrically valid late binding cannot admit a deleted ID",store.allowsRestoration(captured.path.id))
    }}
    @Test fun reverseCallbackFromPriorClearGenerationCannotDeleteNewArtwork()=runBlocking {fixture {dir ->
        val store=IvyStrokeStore(FileIvyRepository(File(dir,FileIvyRepository.NAME)));store.initialize()
        store.accept(stroke(1)).await();val oldLease=store.generation
        store.clearAll(File(dir,"backups"),"qa");store.accept(stroke(2)).await()
        store.remove(2,oldLease).await();store.accept(stroke(3),oldLease).await()
        assertEquals(listOf(2L),store.state.value.snapshot.strokes.map {it.path.id})
    }}
    @Test fun clearAtPlayerBoundaryDoesNotSwitchOrModifyOtherProfile()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false)
        o.services.value.ivy.initialize();o.services.value.ivy.accept(stroke(1)).await()
        o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        val test=o.services.value;val testBytes=File(test.directory,FileIvyRepository.NAME).readBytes()
        o.perform(DeveloperAction.ReturnPlayer,test.epoch)
        val player=o.services.value;o.perform(DeveloperAction.RemoveIvy,player.epoch)
        assertSame(player,o.services.value);assertEquals("player",o.services.value.id)
        assertTrue(player.ivy.state.value.snapshot.strokes.isEmpty())
        assertArrayEquals(testBytes,File(test.directory,FileIvyRepository.NAME).readBytes())
    }}
    @Test fun resetAfterPointerRenameRecoversOneCompleteNewGenerationIncludingIvy()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        FileIvyRepository(File(dir,FileIvyRepository.NAME)).save(IvySnapshot(2,listOf(stroke(1))))
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false);o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        val files=com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles(dir,{Long.MAX_VALUE}) {if(it=="after-pointer") error("post-commit interruption")}
        val reset=DeveloperProfiles(dir,true,config(),files=files,activateTimers=false)
        reset.perform(DeveloperAction.All,reset.services.value.epoch)
        val restart=DeveloperProfiles(dir,true,config(),activateTimers=false);val active=restart.services.value;active.ivy.initialize()
        assertEquals(reset.services.value.id,active.id);assertTrue(active.ivy.state.value.snapshot.strokes.isEmpty())
        assertTrue(active.tasks.state.value.tasks.isEmpty());assertEquals(0,active.rewards.state.value.ivyCapacity)
    }}
    @Test fun taskAndCombinedResetsCarryForwardCurrentQaPosesWithoutRecalibration()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false);o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        val qa=com.ivory.magicgardenspatial.data.developer.QaPlantPlacement
        val overlay=qa.recalibrate(dir,o.services.value.id,true).directory
        val file=File(overlay,"magic-tree-shared-v1.properties");val repo=FileLayoutRepository(file)
        val moved=repo.load()!!.single().copy(transform=com.ivory.magicgardenspatial.domain.model.PotTransform(
            com.ivory.magicgardenspatial.domain.model.PotVector(-.41f,-.31f,.03f)))
        repo.save(listOf(moved));val bytes=file.readBytes()
        for(action in listOf(DeveloperAction.Tasks,DeveloperAction.All)) {
            o.perform(action,o.services.value.epoch)
            val next=qa.directory(dir,o.services.value.id,true)
            assertArrayEquals(bytes,File(next,file.name).readBytes())
            assertEquals(moved,FileLayoutRepository(File(next,file.name)).load()!!.single())
        }
    }}
    @Test fun resetLocksPlantingInQaWithoutChangingNormalCapacityResolution()=runBlocking {fixture {dir ->
        FileTodoTaskRepository(File(dir,"todo-tasks-v1.txt")).save(emptyList())
        val o=DeveloperProfiles(dir,true,config(),activateTimers=false);o.perform(DeveloperAction.CreateTest,o.services.value.epoch)
        o.perform(DeveloperAction.All,o.services.value.epoch)
        val state=o.services.value.rewards.state.value
        assertFalse(IvyCapacityPolicy.canPlant(state,true));assertTrue(IvyCapacityPolicy.canPlant(state,false))
        assertEquals(2,IvyCapacityPolicy.resolve(state,true).limit)
    }}
    @Test fun failedEraseKeepsOtherWallBindingsButBlocksNewAdmissionAndReportsFailure()=runBlocking {fixture {dir ->
        val file=File(dir,FileIvyRepository.NAME);FileIvyRepository(file).save(IvySnapshot(4,(1L..3).map(::stroke)))
        val repo=FileIvyRepository(file) {if(it=="before-rename:${file.name}") error("erase disk failure")}
        val store=IvyStrokeStore(repo);store.initialize()
        assertTrue(runCatching {store.remove(2).await()}.isFailure)
        assertNotNull(store.state.value.error)
        assertTrue(store.allowsBinding(1));assertTrue(store.allowsBinding(3));assertFalse(store.allowsBinding(2))
        assertFalse(store.allowsAdmission(4,store.generation))
        assertEquals(listOf(1L,2L,3L),FileIvyRepository(file).load().snapshot.strokes.map {it.path.id})
    }}
    @Test fun backupCreationFailureDoesNotClearAnySourceOrClaimSuccess()=runBlocking {fixture {dir ->
        val file=File(dir,FileIvyRepository.NAME);FileIvyRepository(file).save(IvySnapshot(2,listOf(stroke(1))))
        val before=file.readBytes();val blocked=File(dir,"blocked-backups").apply {writeText("not a directory")}
        val store=IvyStrokeStore(FileIvyRepository(file));store.initialize()
        assertTrue(runCatching {store.clearAll(blocked,"qa")}.isFailure)
        assertNotNull(store.state.value.error);assertNull(store.clearBackup);assertEquals(0L,store.generation);assertArrayEquals(before,file.readBytes())
        assertEquals(listOf(1L),FileIvyRepository(file).load().snapshot.strokes.map {it.path.id})
    }}
}
