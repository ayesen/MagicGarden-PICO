package com.ivory.magicgardenspatial.ui.garden

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ivory.magicgardenspatial.data.repository.FileLayoutRepository
import com.ivory.magicgardenspatial.data.repository.FileTomatoClockRepository
import com.ivory.magicgardenspatial.domain.usecase.TomatoClockLayoutUseCase
import com.ivory.magicgardenspatial.domain.usecase.GardenLayoutUseCase
import java.io.File
import com.ivory.magicgardenspatial.data.repository.FileTodoTreeRepository
import com.ivory.magicgardenspatial.domain.usecase.TodoTreeLayoutUseCase

class GardenViewModelFactory(context: Context,val directory:File=(context.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).plantPlacements().directory) : ViewModelProvider.Factory {
    private val application = context.applicationContext
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(GardenViewModel::class.java))
        val repositories=synchronized(Companion) {
            byDirectory.getOrPut(directory.canonicalPath) {Repositories(
                FileLayoutRepository(File(directory,"garden-layout-v1.properties")),
                FileTomatoClockRepository(File(directory,"tomato-clock-v1.properties")),
                FileTodoTreeRepository(File(directory,"todo-tree-v1.properties")))}
        }
        val repository=repositories.pots;val clockRepository=repositories.clock;val treeRepository=repositories.tree
        return GardenViewModel(GardenLayoutUseCase(repository), clocks = TomatoClockLayoutUseCase(clockRepository), trees = TodoTreeLayoutUseCase(treeRepository)) as T
    }
    companion object {
        private data class Repositories(val pots:FileLayoutRepository,val clock:FileTomatoClockRepository,val tree:FileTodoTreeRepository)
        private val byDirectory=mutableMapOf<String,Repositories>()
    }
}
