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
        // Only files are copied. The "active developer profile" pointer would name a generation directory the clone
        // does not have, which makes the whole clone read-only (seen when the live profile is a DEV test profile).
        // Without the pointer the clone is the protected player, writable, as these tests expect.
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}?.forEach {it.copyTo(File(directory,it.name))}
        return directory
    }
    override fun newApplication(cl:ClassLoader,className:String,context:Context):Application {
        val directory=profile(context).canonicalFile
        check(directory.toPath().startsWith(context.cacheDir.canonicalFile.toPath()))
        check(directory.name.startsWith("ui-qa-"))
        val isolated=object:ContextWrapper(context) {override fun getFilesDir():File=directory}
        android.util.Log.i("MagicGardenQa","ISOLATED_PROFILE runner=${javaClass.simpleName} files=$directory")
        // v1.1: tests written for the always-open menu keep its entries on screen; SystemMenuInstrumentedTest turns this off.
        com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.pinOpen=true
        // 1.1.0: a cloned profile has progress; only the welcome-back tests start with the card.
        com.ivory.magicgardenspatial.platform.WelcomeBack.skipCard=!welcomeCard
        return super.newApplication(cl,className,isolated)
    }
    protected open val welcomeCard=false
}

/** 1.1.0 welcome-back tests, first process: a new empty profile, kept for the second process. The card is not suppressed. */
class WelcomeBackNewRunner:IsolatedUiProfileRunner() {
    override val welcomeCard=true
    override fun profile(context:Context):File {
        val directory=File(context.cacheDir,"ui-qa-welcome-${UUID.randomUUID()}").apply {check(mkdir())}
        File(context.cacheDir,"ui-qa-welcome-profile.txt").writeText(directory.canonicalPath)
        return directory
    }
}

/** Second process: the profile the first one left. */
class WelcomeBackResumeRunner:IsolatedUiProfileRunner() {
    override val welcomeCard=true
    override fun profile(context:Context):File {
        val directory=File(File(context.cacheDir,"ui-qa-welcome-profile.txt").readText()).canonicalFile
        check(directory.isDirectory && directory.name.startsWith("ui-qa-welcome-"))
        return directory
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
        // v2: the first clone copied the live "active developer profile" pointer without the generation it names
        // (only files are copied), so every DEV operation in it failed. The clone is the protected player only.
        val directory=File(context.cacheDir,"ui-qa-developer-reset-v2")
        if(!directory.exists()) {
            check(directory.mkdir())
            context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}?.forEach {it.copyTo(File(directory,it.name))}
        }
        return directory
    }
}

/** v1.1 DEV spike: a private clone whose garden Stage is declared with the "Dim" brightness. Never the live files. */
class RoomDimSpikeProfileRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File=super.profile(context).also {
        File(it,com.ivory.magicgardenspatial.ui.developer.RoomDimSpike.FILE).writeText("Dim")
    }
}
