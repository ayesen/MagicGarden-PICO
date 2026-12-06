package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.AudioSettingsFile
import com.ivory.magicgardenspatial.domain.audio.GardenAudio
import com.ivory.magicgardenspatial.platform.SpatialApplication
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** v1.1: the menu's Sound button changes the setting and saves it. Run only with an isolated profile runner. */
@RunWith(AndroidJUnit4::class)
class SoundToggleInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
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
    private fun matches(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label}
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail(message)
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun saved()=AudioSettingsFile(File(app.filesDir,AudioSettingsFile.FILE)).load()

    @Test fun theMenuSoundButtonTogglesAndSaves() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-")) {"Refuse to test against player saves"}
        val before=GardenAudio.player.settings.value
        assertFalse("The cloned profile starts with sound on",before.muted)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not show the Sound button") {nodes().any {matches(it,"Sound: On")}}
        assertTrue(nodes().any {matches(it,"Enter Garden")})
        click("Sound: On")
        await("Button did not change to Off") {nodes().any {matches(it,"Sound: Off")} && nodes().none {matches(it,"Sound: On")}}
        assertTrue(GardenAudio.player.settings.value.muted)
        await("Muted setting was not saved") {saved().let {it is AudioSettingsFile.Loaded.Saved && it.settings.muted}}
        assertEquals(before.volume,saved().settings.volume,0.006f)
        click("Sound: Off")
        await("Button did not change back to On") {nodes().any {matches(it,"Sound: On")}}
        await("Sound-on setting was not saved") {saved().let {it is AudioSettingsFile.Loaded.Saved && !it.settings.muted}}
        assertFalse(File(app.filesDir,AudioSettingsFile.FILE+".tmp").exists())
        android.util.Log.i("MagicGardenAudio","SOUND_TOGGLE_TEST saved=${saved()}")
    }

    /** The packaged files load, the music plays only in the garden and follows the Music button. Output is not heard here. */
    @Test fun gardenMusicPlaysOnlyInTheGardenAndFollowsItsButton() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-")) {"Refuse to test against player saves"}
        val music=GardenAudio.music
        val engine=com.ivory.magicgardenspatial.platform.AssetMusicEngine.current ?: error("The music file is not packaged")
        assertNotSame("Sound files are packaged",com.ivory.magicgardenspatial.domain.audio.SilentAudioEngine,GardenAudio.player.engine)
        assertTrue("Music is on by default",GardenAudio.player.settings.value.music)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not show the Music button") {nodes().any {matches(it,"Music: On")} && nodes().any {matches(it,"Sound: On")}}
        SystemClock.sleep(1_500)
        assertFalse("No music in the Workspace",music.wanted);assertFalse(engine.playing);assertEquals(0,engine.starts)
        click("Enter Garden")
        await("Music did not start in the garden",120_000) {music.wanted && engine.playing}
        assertNull(engine.failed)
        await("Garden menu did not show the Music button") {nodes().any {matches(it,"Music: On")} && nodes().any {matches(it,"Back to Workspace")}}
        click("Music: On")
        await("Music did not stop with its button") {!music.wanted && !engine.playing && nodes().any {matches(it,"Music: Off")}}
        await("Music-off setting was not saved") {saved().let {it is AudioSettingsFile.Loaded.Saved && !it.settings.music && !it.settings.muted}}
        click("Music: Off")
        await("Music did not resume") {music.wanted && engine.playing}
        await("Music-on setting was not saved") {saved().let {it is AudioSettingsFile.Loaded.Saved && it.settings.music}}
        click("Back to Workspace")
        await("Music did not stop on leaving the garden") {!music.wanted && !engine.playing}
        assertNull(engine.failed)
        // Random takes: the engine got a take and a rate for a repeated sound.
        val takes=(1..12).map {GardenAudio.player.play(com.ivory.magicgardenspatial.domain.audio.GardenSound.Release);SystemClock.sleep(120);GardenAudio.player.lastChoice!!}
        for((a,b) in takes.zipWithNext()) assertNotEquals(a.variant,b.variant)
        assertTrue(takes.all {it.rate in 0.95f..1.05f})
        android.util.Log.i("MagicGardenAudio","MUSIC_TEST starts=${engine.starts} takes=${takes.map {it.variant}}")
    }
}
