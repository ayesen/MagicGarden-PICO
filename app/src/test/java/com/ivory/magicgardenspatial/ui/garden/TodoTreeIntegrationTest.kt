package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.usecase.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class TodoTreeIntegrationTest {
    @Test fun permanentTreeSurvivesRemovalMovementAndViewModelRestart() {
        val directory=Files.createTempDirectory("todo-integration").toFile()
        val trees=TodoTreeLayoutUseCase(FileTodoTreeRepository(directory.resolve("tree")))
        fun create()=GardenViewModel(GardenLayoutUseCase(FileLayoutRepository(directory.resolve("pots"))),
            io=Dispatchers.Unconfined, main=Dispatchers.Unconfined,
            testScope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined), trees=trees)
        val first=create()
        try {
            val tree=first.state.value.todoTree!!
            val pots=first.state.value.pots
            first.onEvent(GardenEvent.Select(tree.id))
            first.onEvent(GardenEvent.RemoveSelected)
            assertEquals(tree,first.state.value.todoTree)
            assertEquals(pots,first.state.value.pots)
            val moved=PotTransform(position=PotVector(-0.2f,0.1f,0.15f))
            first.onEvent(GardenEvent.MoveTodoTree(tree.id,moved))
            first.onEvent(GardenEvent.MoveTodoTree("unknown",PotTransform()))
            val second=create()
            try {
                assertEquals(tree.copy(transform=moved),second.state.value.todoTree)
                assertFalse(second.state.value.treeNeedsPlacement)
                assertEquals(pots,second.state.value.pots)
            } finally { second.onCleared() }
        } finally { first.onCleared(); directory.deleteRecursively() }
    }

    @Test fun corruptTreeIsPreservedAndDoesNotDisablePots() {
        val directory=Files.createTempDirectory("todo-corrupt").toFile()
        val file=directory.resolve("tree").apply { writeText("corrupt") }
        val before=file.readBytes()
        val vm=GardenViewModel(GardenLayoutUseCase(FileLayoutRepository(directory.resolve("pots"))),
            io=Dispatchers.Unconfined, main=Dispatchers.Unconfined,
            testScope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined),
            trees=TodoTreeLayoutUseCase(FileTodoTreeRepository(file)))
        try {
            assertNull(vm.state.value.todoTree)
            assertFalse(vm.state.value.loadFailed)
            vm.onEvent(GardenEvent.Add(PotTransform()))
            assertEquals(2,vm.state.value.pots.size)
            assertArrayEquals(before,file.readBytes())
        } finally { vm.onCleared(); directory.deleteRecursively() }
    }
}
