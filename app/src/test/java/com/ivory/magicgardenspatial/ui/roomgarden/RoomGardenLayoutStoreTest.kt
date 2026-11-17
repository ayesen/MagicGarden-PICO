package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RoomGardenLayoutStoreTest {
    @get:Rule val temporary=TemporaryFolder()
    private fun snapshot(layout:RoomGardenLayout,x:Float) = SpatialObjectSnapshot(layout.clock.id,
        SpatialObjectType.TOMATO_CLOCK,layout.clock.transform.copy(position=PotVector(x,1.1f,-1.8f)))

    @Test fun initialLayoutHasExactlyTwoStableSeparatedIdentities() {
        val first=RoomGardenLayout.initial()
        assertEquals(first,RoomGardenLayout.initial())
        assertEquals(2,first.records().map { it.id }.toSet().size)
        assertTrue(first.tree.transform.position.x-first.clock.transform.position.x>0.5f)
        assertEquals(-1.65f,first.tree.transform.position.z,0f)
        assertEquals(0f,first.clock.transform.position.y-.14f,.00001f)
        assertEquals(0f,first.tree.transform.position.y-.15f,.00001f)
    }
    @Test fun roomRestartRestoresPosesWithoutTouchingOtherSaves() = runBlocking {
        val directory=temporary.newFolder()
        val oldFiles=listOf("garden-layout-v1.properties","tomato-clock-v1.properties","todo-tree-v1.properties",
            "pomodoro-timer-v1.txt","todo-tasks-v1.txt","todo-tasks-v1.txt.bak").associateWith { "untouched-$it" }
        oldFiles.forEach { (name,text) -> File(directory,name).writeText(text) }
        val store=RoomGardenLayoutStore(FileRoomGardenLayoutRepository(directory))
        store.initialize()
        val initial=store.state.value.layout!!
        store.move(snapshot(initial,-0.9f))
        store.move(SpatialObjectSnapshot(initial.tree.id,SpatialObjectType.TODO_TREE,
            initial.tree.transform.copy(position=PotVector(0.8f,1.2f,-2f))))
        val restarted=RoomGardenLayoutStore(FileRoomGardenLayoutRepository(directory))
        restarted.initialize()
        assertEquals(store.state.value.layout,restarted.state.value.layout)
        oldFiles.forEach { (name,text) -> assertEquals(text,File(directory,name).readText()) }
    }
    @Test fun queuedReleaseAndExitFlushSaveLatestPose() = runBlocking {
        val repository=FileRoomGardenLayoutRepository(temporary.newFolder())
        val store=RoomGardenLayoutStore(repository)
        store.initialize()
        val initial=store.state.value.layout!!
        repeat(8) { store.enqueue(snapshot(initial,-it/10f)) }
        store.flush()
        assertEquals(-0.7f,repository.load()!!.clock.transform.position.x,0f)
        assertEquals(initial.tree,repository.load()!!.tree)
    }
    @Test fun corruptSaveIsPreservedAndNeverReplacedWithDefaults() = runBlocking {
        val directory=temporary.newFolder()
        val file=File(directory,FileRoomGardenLayoutRepository.FileName)
        file.writeText("damaged room layout")
        val bytes=file.readBytes()
        val store=RoomGardenLayoutStore(FileRoomGardenLayoutRepository(directory))
        store.initialize(); store.initialize()
        store.move(snapshot(RoomGardenLayout.initial(),0f))
        assertNull(store.state.value.layout); assertNotNull(store.state.value.error)
        assertArrayEquals(bytes,file.readBytes())
    }
    @Test fun duplicateOrWrongRoleRecordsAreRejected() {
        val directory=temporary.newFolder()
        val file=File(directory,FileRoomGardenLayoutRepository.FileName)
        FileLayoutRepository(file).save(listOf(RoomGardenLayout.initial().records().first()))
        try { FileRoomGardenLayoutRepository(directory).load(); fail("Missing tree accepted") }
        catch(expected:IllegalArgumentException) { }
    }
    @Test fun unknownIdentityAndInvalidTransformCannotOverwriteDurableLayout() = runBlocking {
        val repository=FileRoomGardenLayoutRepository(temporary.newFolder())
        val store=RoomGardenLayoutStore(repository)
        store.initialize()
        val initial=store.state.value.layout!!
        store.move(snapshot(initial,Float.NaN))
        assertEquals(initial,repository.load()); assertNotNull(store.state.value.error)
        store.move(snapshot(initial,0f).copy(id="foreign-shared-object"))
        assertEquals(initial,repository.load())
        store.move(snapshot(initial,-0.8f))
        assertNull(store.state.value.error)
    }
    @Test fun saveFailureRetainsDurableStateAndCanRetry() = runBlocking {
        var durable:RoomGardenLayout?=null
        var failWrites=false
        val repository=object:RoomGardenLayoutRepository {
            override fun load()=durable
            override fun save(layout:RoomGardenLayout) {
                if(failWrites) error("disk unavailable")
                durable=layout
            }
        }
        val store=RoomGardenLayoutStore(repository)
        store.initialize(); val initial=durable!!
        failWrites=true; store.move(snapshot(initial,-0.6f))
        assertEquals(initial,store.state.value.layout); assertEquals(initial,durable)
        failWrites=false; store.move(snapshot(initial,-0.6f))
        assertEquals(-0.6f,durable!!.clock.transform.position.x,0f)
    }
    @Test fun concurrentInitializationCreatesOnlyOneLayout() = runBlocking {
        var writes=0
        val repository=object:RoomGardenLayoutRepository {
            override fun load():RoomGardenLayout?=null
            override fun save(layout:RoomGardenLayout) { writes++ }
        }
        val store=RoomGardenLayoutStore(repository)
        coroutineScope { repeat(5) { launch { store.initialize() } } }
        assertEquals(1,writes)
    }
}
