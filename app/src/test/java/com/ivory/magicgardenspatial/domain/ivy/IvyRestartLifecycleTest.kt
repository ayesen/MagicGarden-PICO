package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.data.repository.FileIvyRepository
import com.ivory.magicgardenspatial.domain.surface.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class IvyRestartLifecycleTest {
    private val wall=IvyWall("wall",DetectedSurface("wall",listOf(SurfacePoint(-2f,0f,0f),SurfacePoint(2f,0f,0f),SurfacePoint(2f,3f,0f),SurfacePoint(-2f,3f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private fun saved(id:Long)=IvySavedStroke(IvyPath(id,wall.id,(0..50).map {SurfacePoint(it*.006f,1f,0f)},outwardNormal=wall.normal),id,wall,"old-stage",IvySpatialBinding.scene(listOf(wall)))
    @Test fun restartTwoAtCapacityThenFifoAndEraseUseMatureReverseClocks()=runBlocking {
        val dir=Files.createTempDirectory("ivy-restart").toFile()
        try {
            val file=File(dir,FileIvyRepository.NAME)
            val before=IvyStrokeStore(FileIvyRepository(file));before.initialize()
            before.accept(saved(1)).await();before.accept(saved(2)).await();before.flush();before.retire()
            val after=IvyStrokeStore(FileIvyRepository(file));after.initialize()
            val life=IvyStrokeLifecycle(2)
            val clocks=after.state.value.snapshot.strokes.associate {it.path.id to IvyStrokeAnimation(5000).apply {restoreMature()}}
            for(s in after.state.value.snapshot.strokes) {
                assertNotNull(IvySpatialBinding.bind(s,mapOf(wall.id to wall),"new-process",s.emulatorScene,null))
                life.accept(s.path.id,true)
            }
            assertEquals(listOf(1L,2L),life.ids)
            val oldest=life.evictionCandidate!!;assertEquals(1L,oldest)
            assertTrue(clocks.getValue(oldest).retract(1f,0,true));life.release(oldest);after.remove(oldest).await()
            assertTrue(life.accept(3).accepted);after.accept(saved(3)).await()
            val mid=clocks.getValue(oldest).advance(600,true)
            assertTrue(mid in .01f.. .99f);assertEquals(IvyStrokePhase.RETRACTING,clocks.getValue(oldest).phase)
            clocks.getValue(oldest).advance(1200,true);assertTrue(clocks.getValue(oldest).finished)
            assertTrue(clocks.getValue(2).retract(1f,1300,true));life.release(2);after.remove(2).await()
            clocks.getValue(2).advance(2500,true);assertTrue(clocks.getValue(2).finished)
            after.flush();assertEquals(listOf(3L),FileIvyRepository(file).load().snapshot.strokes.map {it.path.id})
        } finally {dir.deleteRecursively()}
    }
    @Test fun asynchronousResolutionKeepsCreationOrderAndRepeatedEntryDoesNotDuplicate() {
        val drawing=IvyDrawing();val life=IvyStrokeLifecycle(2)
        for(id in listOf(2L,1L,2L,1L)) if(drawing.restoreCompleted(saved(id).path)) life.accept(id,true)
        assertEquals(listOf(1L,2L),drawing.paths.map {it.id});assertEquals(listOf(1L,2L),life.ids)
        drawing.clearCompleted();listOf(1L,2L).forEach {drawing.restoreCompleted(saved(it).path)}
        assertEquals(listOf(1L,2L),drawing.paths.map {it.id})
    }
    @Test fun lateResolutionAtCapacityCannotEvictOrReplaceAnActiveStroke() {
        val life=IvyStrokeLifecycle(2)
        life.accept(2,true);life.accept(3)
        assertFalse(life.canRestore(1));assertFalse(life.canRestore(2))
        assertEquals(listOf(2L,3L),life.ids)
        life.release(2);assertTrue(life.canRestore(1));life.accept(1,true)
        assertEquals(listOf(1L,3L),life.ids)
    }
    @Test fun unknownAndParkedSourcesSurviveRestartAndNewAdmissionWithoutPartialSnapshot()=runBlocking {
        val dir=Files.createTempDirectory("ivy-unresolved").toFile()
        try {
            val file=File(dir,FileIvyRepository.NAME)
            val unknown=saved(2).copy(emulatorScene=null)
            FileIvyRepository(file).save(IvySnapshot(4,listOf(saved(1),unknown,saved(3))))
            val store=IvyStrokeStore(FileIvyRepository(file));store.initialize()
            assertEquals(listOf(2L,3L),IvySpatialBinding.eligible(store.state.value.snapshot,2).map {it.path.id})
            assertNull(IvySpatialBinding.bind(unknown,mapOf(wall.id to wall),"restart",null,null))
            store.accept(saved(4)).await();store.flush()
            val restarted=FileIvyRepository(file).load().snapshot
            assertEquals(listOf(1L,2L,3L,4L),restarted.strokes.map {it.path.id})
            assertEquals(listOf(3L,4L),IvySpatialBinding.eligible(restarted,2).map {it.path.id})
        } finally {dir.deleteRecursively()}
    }
    @Test fun retainedReverseFrameStillRequiresUniqueCurrentFiniteSupport() {
        val s=saved(1);val bound=IvySpatialBinding.bind(s,mapOf(wall.id to wall),"new",s.emulatorScene,null)!!
        assertTrue(IvySpatialBinding.supported(bound.path,bound.wall,mapOf(wall.id to wall)))
        assertFalse(IvySpatialBinding.supported(bound.path,bound.wall,emptyMap()))
        assertFalse(IvySpatialBinding.supported(bound.path,bound.wall,mapOf("a" to wall,"b" to wall.copy(id="b"))))
        assertFalse(IvySpatialBinding.supported(bound.path,bound.wall,mapOf(wall.id to wall.copy(pose=IvyWallPose(SurfacePoint(0f,0f,-3f))))))
    }
}
