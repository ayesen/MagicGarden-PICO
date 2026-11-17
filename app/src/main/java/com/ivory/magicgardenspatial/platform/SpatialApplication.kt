package com.ivory.magicgardenspatial.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.ivory.magicgardenspatial.mainApp

class SpatialApplication : Application() {
    private val rewardConfiguration by lazy {
        runCatching {assets.open("config/magic-tree-rewards.json").use {stream ->
            com.ivory.magicgardenspatial.data.repository.RewardTableCodec().decode(
                stream.readNBytes(com.ivory.magicgardenspatial.data.repository.RewardTableCodec.MAX_BYTES+1))
        }}
    }
    val developerProfiles by lazy {
        DeveloperProfiles(filesDir,(applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0,
            rewardConfiguration.getOrElse {com.ivory.magicgardenspatial.domain.progression.PlantRewardConfiguration.fromRewardTable(emptyList())},
            rewardConfiguration.exceptionOrNull()?.message,dataChanged={
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                    com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.current?.developerDataChanged()
                }
            })
    }
    val developerPanel by lazy {com.ivory.magicgardenspatial.ui.developer.DeveloperPanelController(developerProfiles,
        trace={android.util.Log.i("MagicGardenDeveloper",it)}) {com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.current?.editing!=true}}
    val productivityRewards get()=developerProfiles.services.value.rewards
    val todoTasks get()=developerProfiles.services.value.tasks
    val pomodoro get()=developerProfiles.services.value.timer
    val mainHud by lazy {
        com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore(
            com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(java.io.File(filesDir, "main-hud-layout-v1.properties")))
    }
    val treePanelPlacement by lazy {
        com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore(
            com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(java.io.File(filesDir,"tree-ui-layout-v1.properties")))
    }
    val roomMenuPlacement by lazy { uiPlacement("room-menu-ui-layout-v1.properties") }
    val roomTreePlacement by lazy { uiPlacement("room-tree-ui-layout-v1.properties") }
    private fun uiPlacement(name:String)=com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore(
        com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(java.io.File(filesDir,name)))
    private val placementDirectories=mutableMapOf<String,java.io.File>()
    private val placementStores=mutableMapOf<String,PlantPlacementStores>()
    @Synchronized fun plantPlacements(services:GardenDataServices=developerProfiles.services.value):PlantPlacementStores {
        val directory=placementDirectories.getOrPut(services.epoch) {
            com.ivory.magicgardenspatial.data.developer.QaPlantPlacement.directory(filesDir,services.id,developerProfiles.debugBuild)
        }
        return placementStores.getOrPut(directory.canonicalPath) {PlantPlacementStores(directory)}
    }
    val magicTreeShared get()=plantPlacements().sharedMagic
    val magicTreeFull get()=plantPlacements().fullMagic
    val roomLayout get()=plantPlacements().room
    val roomGarden = com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenNavigation()
    override fun onCreate() {
        super.onCreate()
        StartupTrace.mark("APPLICATION_CREATE")
        // Restore before either space or productivity service can submit events. File IO stays on IO.
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { productivityRewards }
        android.util.Log.i("MagicGardenProgression", "PROGRESSION_READY stage=${productivityRewards.state.value.bottle?.rewardStage} energy=${productivityRewards.state.value.bottle?.energy} error=${productivityRewards.storageError.value}")
        launch(::mainApp)
    }
}
