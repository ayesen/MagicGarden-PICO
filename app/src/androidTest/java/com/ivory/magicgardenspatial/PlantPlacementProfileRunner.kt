package com.ivory.magicgardenspatial

import android.content.Context
import android.content.pm.ApplicationInfo
import com.ivory.magicgardenspatial.data.developer.*
import java.io.File
import java.security.MessageDigest
import java.util.UUID

private object PlantProfileCopies {
    fun pointer(root:File,id:String) {
        val text="developer-pointer-v1\n$id\n"
        val hash=MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") {"%02x".format(it)}
        File(root,"developer-active-profile-v1.txt").writeText(text+hash+"\n")
    }
    fun root(context:Context):File=File(context.cacheDir,"ui-qa-plant-placement-${UUID.randomUUID()}").apply {
        check(mkdir())
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
            ?.forEach {it.copyTo(File(this,it.name))}
    }
}

class CalibratedPlantSeedRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val root=PlantProfileCopies.root(context)
        val sourceProfiles=DeveloperProfileFiles(context.filesDir)
        val source=sourceProfiles.directory(sourceProfiles.selected())
        val id="g-${UUID.randomUUID()}"
        val generation=File(root,"developer-profiles-v1/$id").apply {check(mkdirs())}
        DeveloperProfileFiles.names.forEach {name ->File(source,name).takeIf {it.isFile}?.copyTo(File(generation,name))}
        File(generation,"ready-v1.txt").writeText("developer-generation-v1\n$id\n")
        PlantProfileCopies.pointer(root,id)
        val result=QaPlantPlacement.recalibrate(root,id,true)
        check(result.applied && QaPlantPlacement.verifyBackup(checkNotNull(result.backup)))
        File(context.cacheDir,"plant-placement-profile.txt").writeText(root.canonicalPath)
        return root
    }
}
class CalibratedPlantResumeRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File=File(File(context.cacheDir,"plant-placement-profile.txt").readText()).canonicalFile.also {
        check(it.isDirectory && it.parentFile==context.cacheDir.canonicalFile && it.name.startsWith("ui-qa-plant-placement-"))
    }
}

/** Explicitly invoked test-APK development command. Only adds the active QA overlay/backup to live files.
 * The Application itself then runs in a separate cache clone, so timers/UI cannot write live Player saves. */
class ApplyActiveQaPlantCalibrationRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val debug=(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE)!=0
        val profiles=DeveloperProfileFiles(context.filesDir);val id=profiles.selected()
        val result=QaPlantPlacement.recalibrate(context.filesDir,id,debug)
        if(result.applied) check(QaPlantPlacement.verifyBackup(checkNotNull(result.backup)))
        android.util.Log.i("MagicGardenQa","QA_PLANTS_RECALIBRATED active=$id applied=${result.applied} directory=${result.directory} backup=${result.backup}")
        val root=PlantProfileCopies.root(context)
        val generation=File(root,"developer-profiles-v1/$id")
        check(profiles.directory(id).copyRecursively(generation,overwrite=false))
        PlantProfileCopies.pointer(root,id)
        File(context.cacheDir,"plant-placement-live-clone.txt").writeText(root.canonicalPath)
        return root
    }
}
