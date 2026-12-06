package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.PlayerGardens
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingFlags
import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.todo.TaskResult
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.platform.WelcomeBack
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 1.1.0 "Welcome back" card and "Start over", in two processes on one new profile in the cache (never player saves):
 * the card is decided once at app start. First [aFreshInstallShowsNoCard] (WelcomeBackNewRunner), then
 * [aProfileWithProgressShowsTheCardContinueKeepsEverythingAndStartOverBacksUpEachTime] (WelcomeBackResumeRunner).
 * It does not check how the card looks.
 */
@RunWith(AndroidJUnit4::class)
class WelcomeBackInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val services get()=app.developerProfiles.services.value
    private fun nodes():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(node:SemanticsNode) {result+=node;node.children.forEach(::tree)}
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        };return result
    }
    private fun texts(node:SemanticsNode)=node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.map {it.text}
    private fun shown(label:String)=nodes().any {label in texts(it)}
    private fun described(label:String)=nodes().any {it.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.contains(label)}
    private fun enabled(label:String)=nodes().any {label in texts(it) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail("$message; welcome=${WelcomeBack.state.value} garden=${services.directory.name}")
    }
    /** Presses the enabled button with this accessibility label. */
    private fun press(description:String)=await("Missing enabled button: $description") {
        var clicked=false
        val node=nodes().firstOrNull {it.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.contains(description) &&
            it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun isolated()=check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-welcome-")) {"Refuse to test against player saves"}
    private fun hashes(folder:File):Map<String,String> =folder.listFiles().orEmpty().filter {it.isFile}.associate {it.name to PlayerGardens.sha256(it.readBytes())}
    private fun quiet(folder:File):Map<String,String> {
        var last=hashes(folder);val until=SystemClock.uptimeMillis()+60_000
        while(SystemClock.uptimeMillis()<until) {SystemClock.sleep(2_500);val now=hashes(folder);if(now==last) return now;last=now}
        fail("The profile kept changing");return last
    }
    private fun start() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("The Workspace menu did not appear",120_000) {shown("Enter Garden")}
    }
    private fun log(text:String)=android.util.Log.i("MagicGardenProgression","WELCOME_TEST $text")

    @Test fun aFreshInstallShowsNoCard() {
        isolated()
        assertEquals("decided at app start",WelcomeBack.Stage.Hidden,WelcomeBack.state.value.stage)
        start()
        SystemClock.sleep(3_000)
        assertFalse(described("Welcome back card"));assertFalse(shown("Welcome back"));assertFalse(described("Start over confirmation"))
        assertEquals(WelcomeBack.Stage.Hidden,WelcomeBack.state.value.stage)
        assertEquals("A new profile starts the intro",OnboardingFlags.Fresh,services.onboarding.state.value)
        assertEquals(app.filesDir.canonicalFile,services.directory.canonicalFile)
        assertTrue("The menu is usable at once",enabled("Enter Garden"))
        // Progress for the second process: the intro was started and a task exists.
        runBlocking {
            services.onboarding.update {it.copy(welcomeSeen=true,todoSeedPlanted=true)}
            assertTrue(services.tasks.initialize() is TaskResult.Success)
            assertTrue(services.tasks.create("Keep me") is TaskResult.Success)
        }
        SystemClock.sleep(1_500)
        assertEquals("No card in the run that made the progress",WelcomeBack.Stage.Hidden,WelcomeBack.state.value.stage)
        log("fresh: no card; progress saved in ${app.filesDir.name} files=${hashes(app.filesDir).keys.sorted()}")
    }

    @Test fun aProfileWithProgressShowsTheCardContinueKeepsEverythingAndStartOverBacksUpEachTime() {
        isolated()
        val root=app.filesDir.canonicalFile
        assertEquals("decided at app start",WelcomeBack.Stage.Ask,WelcomeBack.state.value.stage)
        start()
        // ---- The card: title and two buttons, before the menu can be used.
        await("The welcome-back card did not appear") {described("Welcome back card") && shown("Welcome back") && shown("Continue") && shown("Start over")}
        assertFalse("Enter Garden is not usable while the card waits",enabled("Enter Garden"))
        // In Chinese: the card and the confirm step have no English left.
        fun latin()=nodes().flatMap(::texts).filter {t -> Regex("[A-Za-z]{2,}").containsMatchIn(t) && t!="DEV" && !t.endsWith("English")}
        inst.runOnMainSync {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.Chinese)}
        try {
            await("The card is not in Chinese: ${nodes().flatMap(::texts)}") {shown("欢迎回来") && shown("继续") && shown("重新开始")}
            assertEquals("English on the Workspace while the card is shown",emptyList<String>(),latin())
            press("Start over from card")
            await("The confirm step is not in Chinese: ${nodes().flatMap(::texts)}") {described("Start over confirmation") && shown(Str.START_OVER_CONFIRM.text()) && !shown(Str.START_OVER_CONFIRM.en)}
            assertEquals(emptyList<String>(),latin())
            press("Cancel start over")
            await("Cancel did not return to the card") {described("Welcome back card")}
        } finally {inst.runOnMainSync {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.System)}}
        await("The card is not back in English") {shown("Welcome back") && shown("Continue")}
        val first=services;val before=quiet(root)
        assertTrue("todo-tasks-v1.txt" in before && before.keys.any {it.startsWith("onboarding")})
        // ---- Start over from the card asks first; Cancel goes back to the card.
        press("Start over from card")
        await("The confirm step did not appear") {described("Start over confirmation") && shown(Str.START_OVER_CONFIRM.en) && shown("Cancel")}
        assertEquals(before,hashes(root))
        press("Cancel start over")
        await("Cancel did not return to the card") {described("Welcome back card") && WelcomeBack.state.value.stage==WelcomeBack.Stage.Ask}
        // ---- Continue: today's behaviour. Nothing changes.
        press("Continue garden")
        await("The card did not close") {WelcomeBack.state.value.stage==WelcomeBack.Stage.Hidden && !described("Welcome back card") && !shown("Welcome back")}
        await("The menu did not become usable") {enabled("Enter Garden")}
        assertSame(first,services);assertEquals(root,services.directory.canonicalFile)
        assertEquals("Continue keeps every file",before,quiet(root))
        assertEquals(listOf("Keep me"),services.tasks.state.value.tasks.map {it.title})
        assertFalse(File(root,PlayerGardens.BACKUPS).exists());assertFalse(File(root,PlayerGardens.POINTER).exists())
        // ---- Start over from the settings page: the same confirm step; Cancel there closes it.
        press("Open start over")
        await("The confirm step did not appear from the settings page") {described("Start over confirmation")}
        press("Cancel start over")
        await("Cancel did not close the confirm step") {WelcomeBack.state.value.stage==WelcomeBack.Stage.Hidden && !described("Start over confirmation")}
        assertSame(first,services)
        val saved=quiet(root)
        press("Open start over")
        await("The confirm step did not appear again") {described("Start over confirmation")}
        press("Confirm start over")
        await("Start over did not finish",90_000) {services!==first && WelcomeBack.state.value.stage==WelcomeBack.Stage.Hidden}
        val gardens=app.developerProfiles.gardens
        // ---- The backup: one folder, every file of the garden, each identical.
        val backups=gardens.backups.listFiles().orEmpty().filter {it.isDirectory}
        assertEquals("one backup folder",1,backups.size)
        val backup=hashes(backups.single())-PlayerGardens.MANIFEST
        val manifest=File(backups.single(),PlayerGardens.MANIFEST).readLines().drop(1).associate {it.substringAfter("  ") to it.substringBefore("  ")}
        assertEquals("The backup's own list matches its files",manifest,backup)
        assertEquals("The backup holds every file of the garden",saved.keys,backup.keys)
        val now=hashes(root)
        for((name,hash) in backup) assertTrue("$name in the backup is not the garden's file",hash==saved[name] || hash==now[name])
        for(name in backup.keys.filter {it.startsWith("todo-tasks") || it.startsWith("onboarding") || it.startsWith("progression") || it.startsWith("ivy-")})
            assertEquals("$name must be exactly as it was",saved[name],backup[name])
        for(name in saved.keys) assertTrue("$name was removed from the old garden",File(root,name).isFile)
        // ---- The new garden: its own folder, the intro from the beginning, nothing of the old garden.
        val second=services
        assertEquals(gardens.gardens.canonicalFile,second.directory.canonicalFile.parentFile);assertEquals(gardens.current(),second.directory.canonicalFile)
        assertEquals(OnboardingFlags.Fresh,second.onboarding.state.value)
        runBlocking {assertTrue(second.tasks.initialize() is TaskResult.Success)}
        assertTrue("The old task is in the new garden",second.tasks.state.value.tasks.isEmpty())
        assertEquals(0,second.rewards.state.value.bottle?.energy ?: 0)
        assertEquals(second.directory.canonicalFile,app.plantPlacements().directory.canonicalFile)
        await("The intro did not start again: ${nodes().flatMap(::texts)}",60_000) {shown(Str.GUIDE_WELCOME_TITLE.en)}
        assertFalse(shown("Keep me"));assertFalse(described("Welcome back card"))
        await("The menu did not become usable in the new garden") {enabled("Enter Garden")}
        for(name in listOf("ivy-strokes-v1.bin","garden-decorations-v1.properties","room-frame-v1.properties","room-garden-layout-v1.properties","immersive-garden-layout-v1.properties"))
            assertFalse("$name in the new garden",File(second.directory,name).exists())
        log("first start over: backup=${backups.single().name} files=${backup.keys.sorted()} garden=${second.directory.name}")
        // ---- Start over again: a separate backup of the second garden; the first backup is as it was.
        runBlocking {assertTrue(second.tasks.create("Second garden") is TaskResult.Success)}
        val savedSecond=quiet(second.directory)
        press("Open start over")
        await("The confirm step did not appear the second time") {described("Start over confirmation")}
        press("Confirm start over")
        await("The second start over did not finish",90_000) {services!==second && WelcomeBack.state.value.stage==WelcomeBack.Stage.Hidden}
        val after=gardens.backups.listFiles().orEmpty().filter {it.isDirectory}
        assertEquals("two separate backup folders",2,after.size)
        val newer=after.single {it.name!=backups.single().name}
        val newerFiles=hashes(newer)-PlayerGardens.MANIFEST
        assertEquals(savedSecond.keys,newerFiles.keys)
        assertEquals(savedSecond.filterKeys {it.startsWith("todo-tasks")},newerFiles.filterKeys {it.startsWith("todo-tasks")})
        assertEquals("The first backup changed",backup,hashes(backups.single())-PlayerGardens.MANIFEST)
        assertNotEquals(second.directory.canonicalFile,services.directory.canonicalFile)
        assertEquals(OnboardingFlags.Fresh,services.onboarding.state.value)
        for(name in saved.keys) assertTrue("$name was removed from the first garden",File(root,name).isFile)
        assertTrue("The second garden's files stay",File(second.directory,"todo-tasks-v1.txt").isFile)
        log("second start over: backups=${after.map {it.name}} garden=${services.directory.name}")
    }
}
