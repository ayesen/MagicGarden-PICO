package com.ivory.magicgardenspatial

import android.content.Context
import java.io.File
import java.util.UUID

/** Four separate processes reuse ONLY this new private diagnostic copy; live player bytes are read-only. */
class IvyPersistenceSeedProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val pointer=File(context.cacheDir,"ivy-persistence-probe-profile.txt")
            val directory=File(context.cacheDir,"ui-qa-ivy-persistence-${UUID.randomUUID()}").apply {check(mkdir())}
            context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
                ?.forEach {it.copyTo(File(directory,it.name))}
            pointer.writeText(directory.canonicalPath)
            return directory
    }
}
class IvyPersistenceProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val pointer=File(context.cacheDir,"ivy-persistence-probe-profile.txt")
        val directory=File(pointer.readText()).canonicalFile
        check(directory.isDirectory && directory.name.startsWith("ui-qa-ivy-persistence-"))
        return directory
    }
}

/** Capacity comes from a copy of the selected profile; only this fresh clone omits Ivy. */
class IvyP0SeedRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val dir=File(context.cacheDir,"ui-qa-ivy-persistence-p0-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-") && !it.name.startsWith("ivy-strokes-")}
            ?.forEach {it.copyTo(File(dir,it.name))}
        val profiles=com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles(context.filesDir)
        val active=profiles.directory(profiles.selected())
        com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles.names.filterNot {it.startsWith("ivy-strokes-")}.forEach {name ->
            File(active,name).takeIf {it.isFile}?.copyTo(File(dir,name),overwrite=true)
        }
        File(context.cacheDir,"ivy-persistence-probe-profile.txt").writeText(dir.canonicalPath)
        return dir
    }
}
