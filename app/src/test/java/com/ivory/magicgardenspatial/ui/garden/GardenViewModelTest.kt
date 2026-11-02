package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.data.repository.LayoutRepository
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.usecase.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GardenViewModelTest {
    private class MemoryRepository(var saved: List<FlowerpotData>?=null): LayoutRepository {
        var failLoad=false; var failSave=false
        override fun load(): List<FlowerpotData>? { if(failLoad) error("corrupt"); return saved }
        override fun save(pots: List<FlowerpotData>) { if(failSave) error("disk full"); saved=pots }
    }
    private fun vm(repo: MemoryRepository)=GardenViewModel(GardenLayoutUseCase(repo),io=Dispatchers.Unconfined,
        main=Dispatchers.Unconfined,testScope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined))
    @Test fun firstLaunchCreatesAndSavesOneStarter() {
        val repo=MemoryRepository(); val vm=vm(repo)
        try { assertEquals(1,vm.state.value.pots.size); assertEquals(vm.state.value.pots,repo.saved) }
        finally { vm.onCleared() }
    }
    @Test fun emptySavedGardenDoesNotRepopulate() {
        val vm=vm(MemoryRepository(emptyList()))
        try { assertTrue(vm.state.value.pots.isEmpty()); assertFalse(vm.state.value.loading) }
        finally { vm.onCleared() }
    }
    @Test fun addSelectMoveAndDeleteOnlySelectedPot() {
        val repo=MemoryRepository(); val vm=vm(repo)
        try {
            val original=vm.state.value.pots.first()
            vm.onEvent(GardenEvent.Add(PotTransform(position=PotVector(0.25f,0f,0f))))
            val added=vm.state.value.selectedId!!
            assertNotEquals(original.id,added)
            val moved=PotTransform(position=PotVector(-0.1f,0.1f,0.2f))
            vm.onEvent(GardenEvent.Move(added,moved))
            assertEquals(original,vm.state.value.pots.first())
            assertEquals(moved,repo.saved!!.last().transform)
            vm.onEvent(GardenEvent.RemoveSelected)
            assertEquals(listOf(original),repo.saved); assertNull(vm.state.value.selectedId)
        } finally { vm.onCleared() }
    }
    @Test fun loadFailureBlocksEditsAndPreservesData() {
        val repo=MemoryRepository().apply { failLoad=true }; val vm=vm(repo)
        try {
            assertTrue(vm.state.value.loadFailed)
            vm.onEvent(GardenEvent.Add(PotTransform())); vm.onEvent(GardenEvent.Save)
            assertNull(repo.saved)
        } finally { vm.onCleared() }
    }
    @Test fun saveFailureKeepsEditsAndCanRetry() {
        val repo=MemoryRepository(emptyList()).apply { failSave=true }; val vm=vm(repo)
        try {
            vm.onEvent(GardenEvent.Add(PotTransform()))
            assertEquals(1,vm.state.value.pots.size); assertTrue(vm.state.value.message.startsWith("Save failed"))
            repo.failSave=false; vm.onEvent(GardenEvent.Save)
            assertEquals(vm.state.value.pots,repo.saved); assertEquals("Layout saved",vm.state.value.message)
        } finally { vm.onCleared() }
    }
    @Test fun noFreeSlotDoesNotAddOrOverwrite() {
        val repo=MemoryRepository(emptyList()); val vm=vm(repo)
        try {
            vm.onEvent(GardenEvent.Add(null))
            assertTrue(vm.state.value.pots.isEmpty()); assertEquals(emptyList<FlowerpotData>(),repo.saved)
        } finally { vm.onCleared() }
    }
}
