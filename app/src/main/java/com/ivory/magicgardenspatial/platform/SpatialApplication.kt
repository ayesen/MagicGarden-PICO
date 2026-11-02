package com.ivory.magicgardenspatial.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.ivory.magicgardenspatial.mainApp

class SpatialApplication : Application() {
    val roomGarden = com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenNavigation()
    val roomLayout by lazy {
        com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenLayoutStore(
            com.ivory.magicgardenspatial.data.repository.FileRoomGardenLayoutRepository(filesDir))
    }
    /** Lazily owned for future UI; initialize() performs IO when a consumer opts in. */
    val todoTasks by lazy {
        com.ivory.magicgardenspatial.domain.todo.TodoTaskStore(
            com.ivory.magicgardenspatial.data.repository.FileTodoTaskRepository(
                java.io.File(filesDir, "todo-tasks-v1.txt")))
    }
    lateinit var pomodoro: PomodoroRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        StartupTrace.mark("APPLICATION_CREATE")
        pomodoro = PomodoroRuntime(filesDir)
        launch(::mainApp)
    }
}
