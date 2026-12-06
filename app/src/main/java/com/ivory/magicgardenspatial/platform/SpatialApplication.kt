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
    /** v1.1 Inventory: every plant the packaged reward table can unlock (an item with no stage has no card). */
    val rewardTablePlants:Set<com.ivory.magicgardenspatial.domain.progression.PlantTypeId> by lazy {
        rewardConfiguration.getOrNull()?.stages.orEmpty().flatMap { it.rewards }
            .filterIsInstance<com.ivory.magicgardenspatial.domain.progression.PlantReward.UnlockPlant>().map { it.type }.toSet()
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
    /** v1.1: where the player dragged the plant panels and the Ivy toolbar. Panel positions only. */
    val panelLayout by lazy { PanelLayoutStore(filesDir) }
    val roomMenuPlacement by lazy { uiPlacement("room-menu-ui-layout-v1.properties") }
    val roomTreePlacement by lazy { uiPlacement("room-tree-ui-layout-v1.properties") }
    /** v1.1: where the player put the system button, one new file per space. The old menu position files are left as they are. */
    val systemButtonShared by lazy { uiPlacement("system-button-shared-v1.properties") }
    val systemButtonFull by lazy { uiPlacement("system-button-full-v1.properties") }
    private fun uiPlacement(name:String)=com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore(
        com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(java.io.File(filesDir,name)))
    private val placementDirectories=mutableMapOf<String,java.io.File>()
    private val placementStores=mutableMapOf<String,PlantPlacementStores>()
    @Synchronized fun plantPlacements(services:GardenDataServices=developerProfiles.services.value):PlantPlacementStores {
        val directory=placementDirectories.getOrPut(services.epoch) {
            // 1.1.0 "Start over": the player's plant poses are in the folder of the garden in use (filesDir until the first Start over).
            if(services.id=="player") services.directory
            else com.ivory.magicgardenspatial.data.developer.QaPlantPlacement.directory(filesDir,services.id,developerProfiles.debugBuild)
        }
        return placementStores.getOrPut(directory.canonicalPath) {PlantPlacementStores(directory)}
    }
    val magicTreeShared get()=plantPlacements().sharedMagic
    val magicTreeFull get()=plantPlacements().fullMagic
    val roomLayout get()=plantPlacements().room
    val roomGarden = com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenNavigation()
    override fun onConfigurationChanged(newConfig:android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.systemChanged()
    }
    override fun onCreate() {
        super.onCreate()
        StartupTrace.mark("APPLICATION_CREATE")
        // v1.1 localization: the language is chosen before any panel is drawn.
        AppLanguage.install(this)
        RoomMeadow.install(this)
        // Restore before either space or productivity service can submit events. File IO stays on IO.
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) { productivityRewards;WelcomeBack.install(developerProfiles.services.value) }
        android.util.Log.i("MagicGardenProgression", "PROGRESSION_READY stage=${productivityRewards.state.value.bottle?.rewardStage} energy=${productivityRewards.state.value.bottle?.energy} error=${productivityRewards.storageError.value}")
        // v1.1 Magic Door: its supplied model, when the packaged manifest lists one (a few hundred bytes of text).
        runCatching {
            val models=com.ivory.magicgardenspatial.domain.ivy.CourtyardModels
            val listed=assets.open(models.MANIFEST).bufferedReader().use { models.manifest(it.readText()) }[models.MAGIC_DOOR]
            com.ivory.magicgardenspatial.content.MagicDoor.asset=listed?.let {
                com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition(it.id,"${models.FOLDER}/${it.file}",it.sha256,it.bytes,1f,com.ivory.magicgardenspatial.content.MagicDoor.HEIGHT) }
        }
        // v1.1 audio: silent unless sound files are packaged in assets/audio.
        AssetSoundEngine.install(this)
        AssetMusicEngine.install(this)
        AudioSettingsPersistence.install(this)
        com.ivory.magicgardenspatial.ui.developer.RoomDimSpike.start(this) // DEV spike; Off unless chosen in a debug build.
        launch(::mainApp)
    }
}
