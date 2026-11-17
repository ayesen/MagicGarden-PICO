package com.ivory.magicgardenspatial

import android.content.Context
import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import java.io.File
import java.util.UUID

class SpaceTransitionSeedRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-space-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
            ?.forEach {it.copyTo(File(directory,it.name))}
        val profiles=DeveloperProfileFiles(context.filesDir);val source=profiles.directory(profiles.selected())
        DeveloperProfileFiles.names.forEach {name ->File(source,name).takeIf {it.isFile}?.copyTo(File(directory,name),overwrite=true)}
        File(context.cacheDir,"space-transition-profile.txt").writeText(directory.canonicalPath)
        return directory
    }
}
class SpaceTransitionResumeRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val dir=File(File(context.cacheDir,"space-transition-profile.txt").readText()).canonicalFile
        check(dir.isDirectory && dir.parentFile==context.cacheDir.canonicalFile && dir.name.startsWith("ui-qa-space-"))
        return dir
    }
}
