package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class TodoPanelControllerTest {
    private class Memory : TodoTaskRepository {
        var tasks=emptyList<TodoTask>(); var writes=0; var fail=false
        override fun load()=TaskLoad(tasks)
        override fun restoreBackup()=load()
        override fun save(tasks: List<TodoTask>) { if(fail) error("disk full"); this.tasks=tasks; writes++ }
    }
    private suspend fun fixture(repo: Memory=Memory()): TodoPanelController {
        val store=TodoTaskStore(repo,Dispatchers.Unconfined); store.initialize()
        return TodoPanelController(store)
    }
    @Test fun addEditToggleDeleteUseDurableTaskSystem() = runBlocking {
        val ui=fixture(); ui.draft(" One "); ui.submit()
        val one=ui.store.state.value.tasks.single()
        assertEquals("One",one.title); assertEquals("",ui.editor.value.draft)
        ui.edit(one); ui.draft("Edited"); ui.submit(); ui.toggle(one.id)
        assertEquals(one.copy(title="Edited",completed=true),ui.store.state.value.tasks.single())
        assertEquals(0,ui.store.state.value.incompleteCount)
        ui.delete(one.id); assertTrue(ui.store.state.value.tasks.isEmpty())
    }
    @Test fun validationAndSaveFailureKeepDraftForRetry() = runBlocking {
        val repo=Memory(); val ui=fixture(repo)
        ui.draft(" "); ui.submit(); assertNotNull(ui.editor.value.error); assertEquals(0,repo.writes)
        ui.draft("Keep me"); repo.fail=true; ui.submit()
        assertEquals("Keep me",ui.editor.value.draft); assertNotNull(ui.editor.value.error)
        assertFalse(ui.editor.value.busy); assertTrue(ui.store.state.value.tasks.isEmpty())
        repo.fail=false; ui.submit(); assertEquals(1,ui.store.state.value.totalCount)
    }
    @Test fun cancelAndStaleEditNeverCreateReplacement() = runBlocking {
        val ui=fixture(); ui.draft("one"); ui.submit(); val one=ui.store.state.value.tasks.single()
        ui.edit(one); ui.draft("draft"); ui.cancel()
        assertEquals("one",ui.store.state.value.tasks.single().title)
        ui.edit(one); ui.store.delete(one.id); ui.submit()
        assertNotNull(ui.editor.value.error); assertEquals(one.id,ui.editor.value.editingId)
        assertEquals(0,ui.store.state.value.totalCount)
    }
    @Test fun selectionAndDraftChangesDoNotWriteAndEditingDeleteClearsDraft() = runBlocking {
        val repo=Memory(); val ui=fixture(repo); ui.draft("one"); ui.submit()
        val one=ui.store.state.value.tasks.single(); val writes=repo.writes
        ui.edit(one); ui.draft("unsaved"); assertEquals(writes,repo.writes)
        ui.delete(one.id); assertNull(ui.editor.value.editingId); assertEquals("",ui.editor.value.draft)
    }
    @Test fun fixedAttachmentIdsAreDistinctFromEachOtherAndPomodoro() {
        val ids=listOf(TodoProjection.Expanded.attachmentId,TodoProjection.Compact.attachmentId,
            GardenProjection.Expanded.attachmentId,GardenProjection.Compact.attachmentId)
        assertEquals(4,ids.toSet().size)
        assertEquals(760,TodoProjection.Expanded.widthDp); assertEquals(640,TodoProjection.Expanded.heightDp)
        assertEquals(360,TodoProjection.Compact.widthDp); assertEquals(112,TodoProjection.Compact.heightDp)
    }
    @Test fun provenPressGateRejectsReleaseAfterDragOrCancellation() {
        val gate=TomatoTapGate()
        gate.begin(); gate.dragRecognized(); assertFalse(gate.acceptTap())
        gate.begin(); gate.cancel(); assertFalse(gate.acceptTap())
        gate.begin(); assertTrue(gate.acceptTap()); assertFalse(gate.acceptTap())
    }
}
