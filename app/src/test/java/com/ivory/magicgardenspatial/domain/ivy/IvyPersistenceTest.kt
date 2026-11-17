package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.data.repository.FileIvyRepository
import java.nio.file.Files
import java.io.File
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class IvyPersistenceTest {
    private val mesh=DetectedSurface("wall",listOf(SurfacePoint(-2f,0f,0f),SurfacePoint(2f,0f,0f),SurfacePoint(2f,3f,0f),SurfacePoint(-2f,3f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL")
    private val wall=IvyWall("wall",mesh,IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private fun stroke(id:Long=1)=IvySavedStroke(IvyPath(id,"wall",(0..50).map {SurfacePoint(it*.006f,1f,0f)},
        listOf(IvyRawSample(100,SurfacePoint(0f,1f,0f))),SurfacePoint(0f,0f,1f)),id,wall,"stage")
    private fun snapshot(vararg ids:Long)=IvySnapshot((ids.maxOrNull() ?: 0)+1,ids.map(::stroke))
    private fun fixture(block:(File)->Unit) {val dir=Files.createTempDirectory("ivy-save-test").toFile();try {block(File(dir,FileIvyRepository.NAME))} finally {dir.deleteRecursively()}}
    @Test fun completedSourceRoundTripsIncludingRawNormalStyleAndOrder() {
        val s=snapshot(1,4,9);assertEquals(s,FileIvyRepository.decode(FileIvyRepository.encode(s)))
    }
    @Test fun emptySaveRetainsHighWaterAfterErase() {assertEquals(IvySnapshot(20),FileIvyRepository.decode(FileIvyRepository.encode(IvySnapshot(20))))}
    @Test fun missingIsEmptyAndDoesNotWriteDefaults()=fixture {f->assertEquals(IvySnapshot(),FileIvyRepository(f).load().snapshot);assertFalse(f.exists())}
    @Test fun duplicatesOutOfOrderNanUnsupportedStyleAndHugeIdsAreRejected() {
        for(s in listOf(IvySnapshot(3,listOf(stroke(),stroke())),snapshot(2,1),
            IvySnapshot(2,listOf(stroke().copy(style=2))),IvySnapshot(Long.MAX_VALUE),
            IvySnapshot(2,listOf(stroke().copy(path=stroke().path.copy(points=listOf(SurfacePoint(Float.NaN,0f,0f))))))))
            assertTrue(runCatching {FileIvyRepository.encode(s)}.isFailure)
    }
    @Test fun corruptPrimaryUsesTrustedBackupReadOnlyAndPreservesBytes()=fixture {f ->
        val repo=FileIvyRepository(f);repo.save(snapshot(1));repo.save(snapshot(1,2));f.writeBytes(byteArrayOf(9,8,7))
        val loaded=repo.load();assertNotNull(loaded.error);assertEquals(snapshot(1),loaded.snapshot)
        assertTrue(runCatching {repo.save(IvySnapshot())}.isFailure);assertArrayEquals(byteArrayOf(9,8,7),f.readBytes())
        repo.restoreBackup();assertEquals(snapshot(1),repo.load().snapshot)
        assertTrue(f.parentFile!!.listFiles()!!.any {it.name.contains(".damaged-")})
    }
    @Test fun bothCorruptBlockWritesWithoutDeletingEvidence()=fixture {f ->
        f.writeText("broken");File(f.path+".bak").writeText("broken backup")
        assertNotNull(FileIvyRepository(f).load().error);assertTrue(runCatching {FileIvyRepository(f).save(IvySnapshot())}.isFailure)
        assertEquals("broken",f.readText())
    }
    @Test fun interruptedPrimaryRenameLeavesOldPrimaryAndTemporaryEvidence()=fixture {f ->
        FileIvyRepository(f).save(snapshot(1))
        val repo=FileIvyRepository(f) {if(it=="before-rename:${f.name}") error("power loss")}
        assertTrue(runCatching {repo.save(snapshot(1,2))}.isFailure)
        assertEquals(snapshot(1),FileIvyRepository(f).load().snapshot);assertTrue(File(f.path+".tmp").exists())
    }
    @Test fun truncatedChecksumAndFutureSchemaFailClosed() {
        val bytes=FileIvyRepository.encode(snapshot(1));assertTrue(runCatching {FileIvyRepository.decode(bytes.dropLast(1).toByteArray())}.isFailure)
        bytes[7]=2
        val data=bytes.copyOf(bytes.size-32);val future=data+java.security.MessageDigest.getInstance("SHA-256").digest(data)
        assertTrue(runCatching {FileIvyRepository.decode(future)}.isFailure)
    }
    @Test fun unknownWallOrAnchorNeverGuessesFromTemporaryUuid() {
        val s=stroke().copy(anchorId=java.util.UUID.randomUUID().toString(),anchorPose=wall.pose)
        assertNull(IvySpatialBinding.bind(s,mapOf("wall" to wall),"new-stage",null,null))
        assertNull(IvySpatialBinding.bind(s,emptyMap(),"stage",null,wall.pose))
    }
    @Test fun realAnchorRelocatesAndRequiresUniqueFiniteSupport() {
        val old=wall.pose;val new=IvyWallPose(SurfacePoint(1f,0f,-3f))
        val s=stroke().copy(anchorId=java.util.UUID.randomUUID().toString(),anchorPose=old)
        val w=wall.copy(pose=new)
        val b=IvySpatialBinding.bind(s,mapOf(w.id to w),"new",null,new)!!
        assertEquals(new,b.wall.pose)
        assertNull(IvySpatialBinding.bind(s,mapOf("a" to w,"b" to w.copy(id="b")),"new",null,new))
    }
    @Test fun savedActualAnchorRotationPreservesRelativeWallFrameAfterRelocalization() {
        fun anchor(angle:Float,p:SurfacePoint)=IvyWallPose(p,com.ivory.magicgardenspatial.domain.model.PotRotation(
            0f,kotlin.math.sin(angle/2),0f,kotlin.math.cos(angle/2)))
        val before=anchor(.4f,SurfacePoint(.5f,.2f,-1f));val after=anchor(1.1f,SurfacePoint(2f,.3f,-3f))
        val s=stroke().copy(anchorId=java.util.UUID.randomUUID().toString(),anchorPose=before)
        val restored=IvySpatialBinding.relocated(s,after)
        for(p in listOf(SurfacePoint(0f,0f,0f),SurfacePoint(1f,0f,0f),SurfacePoint(0f,1f,0f))) {
            val expected=after.toStage(before.toLocal(wall.pose.toStage(p)))
            assertTrue((expected-restored.toStage(p)).length()<.00001f)
        }
    }
    @Test fun interruptedFirstSaveDoesNotPromoteUncommittedTemporaryData()=fixture {f ->
        val repo=FileIvyRepository(f) {if(it.startsWith("before-rename:")) error("interrupted first write")}
        assertTrue(runCatching {repo.save(snapshot(1))}.isFailure)
        assertFalse(f.exists());assertEquals(IvySnapshot(),FileIvyRepository(f).load().snapshot)
        assertTrue(File(f.path+".tmp").exists())
    }
    @Test fun strictEmulatorFingerprintAllowsChangedPlaneUuidButNotChangedRoom() {
        val sig=IvySpatialBinding.scene(listOf(wall))!!;val s=stroke().copy(emulatorScene=sig)
        val changed=wall.copy(id="other",local=mesh.copy(id="other"))
        assertNotNull(IvySpatialBinding.bind(s,mapOf("other" to changed),"new",sig,null))
        assertNull(IvySpatialBinding.bind(s,mapOf("other" to changed.copy(pose=IvyWallPose(SurfacePoint(.1f,0f,-2f)))),"new",sig,null))
        assertNull(IvySpatialBinding.bind(s,mapOf("other" to changed),"new",null,null))
    }
    @Test fun foliageAndStemReconstructionAreExactlyDeterministicAfterRebinding() {
        val s=stroke();val b=IvySpatialBinding.bind(s,mapOf("wall" to wall),"stage",null,null)!!
        val original=IvyStemGeometry.create(s.path,s.wall)!!;val restored=IvyStemGeometry.create(b.path,b.wall)!!
        assertEquals(original.positions,restored.positions);assertEquals(IvyLeafPlan.create(original.source),IvyLeafPlan.create(restored.source))
    }
    @Test fun repeatedRestoreDoesNotDuplicateOrModifyInputLatchAndReservesIds() {
        val drawing=IvyDrawing();drawing.reserveIds(50)
        assertTrue(drawing.restoreCompleted(stroke().path));assertFalse(drawing.restoreCompleted(stroke().path));assertEquals(1,drawing.paths.size)
        drawing.clearCompleted();assertTrue(drawing.paths.isEmpty())
        drawing.enter();drawing.freshPress();drawing.frame(mapOf("wall" to wall),SurfaceRay(SurfacePoint(0f,1f,0f),SurfacePoint(0f,0f,-1f)),true,100,targetPlaneId="wall")
        assertEquals(50L,drawing.active!!.id)
    }
    @Test fun restoredWallFramesRemainErasableWithNativeWallHitAndRespectOcclusion() {
        val s=stroke();val bound=IvySpatialBinding.bind(s,mapOf(wall.id to wall),"stage",null,null)!!
        val ray=SurfaceRay(SurfacePoint(.15f,1f,0f),SurfacePoint(0f,0f,-1f))
        val candidates=listOf(IvyEraseCandidate(bound.path,1f))
        assertEquals(1L,IvyPersistenceErase.pick(ray,mapOf(wall.id to wall,bound.wall.id to bound.wall),candidates)!!.id)
        val blocker=wall.copy(id="front",pose=IvyWallPose(SurfacePoint(0f,0f,-1f)))
        assertNull(IvyPersistenceErase.pick(ray,mapOf(blocker.id to blocker,bound.wall.id to bound.wall),candidates))
    }
    @Test fun lockedAndReducedCapacityParkWithoutDeletingSourceAndUpgradeRestoresOrder() {
        val s=snapshot(1,2,3,4);assertTrue(IvySpatialBinding.eligible(s,0).isEmpty())
        assertEquals(listOf(3L,4L),IvySpatialBinding.eligible(s,2).map {it.path.id})
        assertEquals(listOf(1L,2L,3L,4L),IvySpatialBinding.eligible(s,10).map {it.path.id});assertEquals(4,s.strokes.size)
        val life=IvyStrokeLifecycle(4);listOf(3L,4L,1L,2L).forEach {life.accept(it,true)};assertEquals(listOf(1L,2L,3L,4L),life.ids)
    }
    @Test fun queuedEraseAndFifoPersistAndLateAnchorCannotResurrect()=runBlocking {
        val dir=Files.createTempDirectory("ivy-store").toFile()
        try {
            val store=IvyStrokeStore(FileIvyRepository(File(dir,FileIvyRepository.NAME)));store.initialize()
            store.accept(stroke(1)).await();store.accept(stroke(2)).await()
            store.retire(1,false).await();assertEquals(listOf(1L,2L),store.state.value.snapshot.strokes.map {it.path.id})
            store.remove(1).await();store.accept(stroke(3)).await();store.remove(2).await()
            store.anchor(2,java.util.UUID.randomUUID().toString(),wall.pose).await();store.flush()
            val restored=FileIvyRepository(File(dir,FileIvyRepository.NAME)).load().snapshot
            assertEquals(listOf(3L),restored.strokes.map {it.path.id});assertEquals(4L,restored.nextId)
        } finally {dir.deleteRecursively()}
    }
    @Test fun playerAndTestStoresAndRetiredOwnerAreIsolated()=runBlocking {
        val dir=Files.createTempDirectory("ivy-profiles").toFile()
        try {
            val a=IvyStrokeStore(FileIvyRepository(File(dir,"player/ivy.bin")));val b=IvyStrokeStore(FileIvyRepository(File(dir,"test/ivy.bin")))
            a.initialize();b.initialize();a.accept(stroke(1)).await();b.accept(stroke(2)).await();a.retire()
            assertTrue(runCatching {a.remove(1).await()}.isFailure)
            assertEquals(listOf(1L),a.state.value.snapshot.strokes.map {it.path.id});assertEquals(listOf(2L),b.state.value.snapshot.strokes.map {it.path.id})
        } finally {dir.deleteRecursively()}
    }
    @Test fun developerGenerationCopiesIvyAndResetsNeverOverwritePlayerIvy()=runBlocking {
        val dir=Files.createTempDirectory("ivy-generation").toFile()
        try {
            val owner=com.ivory.magicgardenspatial.platform.DeveloperProfiles(dir,true,
                com.ivory.magicgardenspatial.domain.progression.PlantRewardConfiguration(),activateTimers=false)
            val player=owner.services.value;player.ivy.initialize();player.ivy.accept(stroke()).await()
            val bytes=File(dir,FileIvyRepository.NAME).readBytes()
            owner.perform(com.ivory.magicgardenspatial.domain.developer.DeveloperAction.CreateTest,player.epoch)
            val test=owner.services.value;test.ivy.initialize();assertEquals(listOf(1L),test.ivy.state.value.snapshot.strokes.map {it.path.id})
            test.ivy.remove(1).await()
            owner.perform(com.ivory.magicgardenspatial.domain.developer.DeveloperAction.Rewards,test.epoch)
            val reset=owner.services.value;reset.ivy.initialize();assertTrue(reset.ivy.state.value.snapshot.strokes.isEmpty())
            assertArrayEquals(bytes,File(dir,FileIvyRepository.NAME).readBytes())
            owner.perform(com.ivory.magicgardenspatial.domain.developer.DeveloperAction.ReturnPlayer,reset.epoch)
            owner.services.value.ivy.initialize();assertEquals(listOf(1L),owner.services.value.ivy.state.value.snapshot.strokes.map {it.path.id})
        } finally {dir.deleteRecursively()}
    }
}
