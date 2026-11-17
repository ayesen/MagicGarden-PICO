package com.ivory.magicgardenspatial

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import androidx.test.runner.AndroidJUnitRunner
import java.io.File
import java.util.UUID

/** Test APK only: all app-owned repositories use Application.filesDir, redirected before onCreate. */
open class IsolatedUiProfileRunner : AndroidJUnitRunner() {
    protected open fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-clone-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile}?.forEach {it.copyTo(File(directory,it.name))}
        return directory
    }
    override fun newApplication(cl:ClassLoader,className:String,context:Context):Application {
        val directory=profile(context).canonicalFile
        check(directory.toPath().startsWith(context.cacheDir.canonicalFile.toPath()))
        check(directory.name.startsWith("ui-qa-"))
        val isolated=object:ContextWrapper(context) {override fun getFilesDir():File=directory}
        android.util.Log.i("MagicGardenQa","ISOLATED_PROFILE runner=${javaClass.simpleName} files=$directory")
        return super.newApplication(cl,className,isolated)
    }
}

class NewPlayerUiProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-new-${UUID.randomUUID()}").apply {check(mkdir())}
        File(context.cacheDir,"ui-qa-new-profile.txt").writeText(directory.canonicalPath)
        return directory
    }
}

class ResumeNewPlayerUiProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val directory=File(File(context.cacheDir,"ui-qa-new-profile.txt").readText()).canonicalFile
        check(directory.isDirectory && directory.name.startsWith("ui-qa-new-"))
        return directory
    }
}

/** Reuses a private clone across separate instrumentation processes, never the live files. */
class P0PersistentUiProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-p0-lifecycle")
        if(!directory.exists()) {
            check(directory.mkdir())
            context.filesDir.listFiles()?.filter {it.isFile}?.forEach {it.copyTo(File(directory,it.name))}
        }
        return directory
    }
}

/** Dedicated persistent clone for reset/restart probes. Original files are read only. */
class DeveloperResetProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-developer-reset")
        if(!directory.exists()) {
            check(directory.mkdir())
            context.filesDir.listFiles()?.filter {it.isFile}?.forEach {it.copyTo(File(directory,it.name))}
        }
        return directory
    }
}
