package com.ivory.magicgardenspatial

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.test.runner.AndroidJUnitRunner
import java.io.File
import java.util.UUID

/** Benchmarks the unlocked protected-player copy; never switches/resets the live profile or cache. */
class PlantLoadingProfileRunner : AndroidJUnitRunner() {
    override fun newApplication(cl:ClassLoader,className:String,context:Context):Application {
        val directory=File(context.cacheDir,"ui-qa-plant-loading-${UUID.randomUUID()}")
        check(directory.mkdir())
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
            ?.forEach {it.copyTo(File(directory,it.name),overwrite=false)}
        val modelCache=File(context.cacheDir,"plant-loading-cold-${UUID.randomUUID()}").apply {check(mkdir())}
        val isolated=object:ContextWrapper(context) {
            override fun getFilesDir():File=directory
            override fun getCacheDir():File=modelCache
        }
        android.util.Log.i("MagicGardenBenchmark","PROFILE files=$directory modelCache=$modelCache liveFilesReadOnly=true")
        com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.pinOpen=true // v1.1: tests written for the always-open menu.
        com.ivory.magicgardenspatial.platform.WelcomeBack.skipCard=true // 1.1.0: these tests are not about the welcome-back card.
        return super.newApplication(cl,className,isolated)
    }
}
