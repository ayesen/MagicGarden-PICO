package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.audio.GardenAudio
import com.ivory.magicgardenspatial.domain.audio.GardenSound
import com.ivory.magicgardenspatial.domain.audio.SilentAudioEngine
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 audio layer: the enter/leave garden hooks, which cannot run on the JVM. Run only with
 * [IsolatedUiProfileRunner] on emulator-5554. No sound is expected: no audio file is packaged.
 */
@RunWith(AndroidJUnit4::class)
class AudioHooksInstrumentedTest {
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
    private fun await(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+120_000
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(100)}
        fail(message)
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun fired(sound:GardenSound)=GardenAudio.player.firedCount(sound)

    @Test fun enteringAndLeavingTheGardenEachFireOnce() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace did not open") {nodes().any {matches(it,"Enter Garden")}}
        // v1.1: sound files are packaged now, so the real engine is installed; the event counts below are unchanged.
        assertNotSame("Sound files are packaged",SilentAudioEngine,GardenAudio.player.engine)
        assertEquals(0,fired(GardenSound.EnterGarden));assertEquals(0,fired(GardenSound.LeaveGarden))
        click("Enter Garden")
        await("Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
        await("No enter sound event") {fired(GardenSound.EnterGarden)==1}
        SystemClock.sleep(3000)
        assertEquals(1,fired(GardenSound.EnterGarden));assertEquals(0,fired(GardenSound.LeaveGarden))
        click("Back to Workspace")
        await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        await("No leave sound event") {fired(GardenSound.LeaveGarden)==1}
        SystemClock.sleep(3000)
        assertEquals(1,fired(GardenSound.EnterGarden));assertEquals(1,fired(GardenSound.LeaveGarden))
        // Nothing else sounded: no plant was moved, nothing was claimed, no task or session ended.
        for(sound in GardenSound.entries-setOf(GardenSound.EnterGarden,GardenSound.LeaveGarden)) assertEquals(sound.name,0,fired(sound))
    }
}
