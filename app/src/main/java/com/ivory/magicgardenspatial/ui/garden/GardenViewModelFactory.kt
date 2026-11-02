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

class GardenViewModelFactory(context: Context) : ViewModelProvider.Factory {
    private val application = context.applicationContext
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(GardenViewModel::class.java))
        val repository = synchronized(Companion) {
            sharedRepository ?: FileLayoutRepository(File(application.filesDir, "garden-layout-v1.properties"))
                .also { sharedRepository = it }
        }
        val clockRepository = synchronized(Companion) {
            sharedClockRepository ?: FileTomatoClockRepository(File(application.filesDir, "tomato-clock-v1.properties"))
                .also { sharedClockRepository = it }
        }
        val treeRepository = synchronized(Companion) {
            sharedTreeRepository ?: FileTodoTreeRepository(File(application.filesDir, "todo-tree-v1.properties"))
                .also { sharedTreeRepository = it }
        }
        return GardenViewModel(GardenLayoutUseCase(repository), clocks = TomatoClockLayoutUseCase(clockRepository), trees = TodoTreeLayoutUseCase(treeRepository)) as T
    }
    companion object {
        private var sharedTreeRepository: FileTodoTreeRepository? = null
        private var sharedRepository: FileLayoutRepository? = null
        private var sharedClockRepository: FileTomatoClockRepository? = null
    }
}
