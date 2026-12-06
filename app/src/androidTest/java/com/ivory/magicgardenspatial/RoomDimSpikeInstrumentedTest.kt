package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.developer.RoomDimSpike
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 DEV spike. Run only with [RoomDimSpikeProfileRunner] on emulator-5554. It checks that the garden still
 * opens and loads when its Stage is declared with a brightness; it cannot check what the room looks like.
 */
@RunWith(AndroidJUnit4::class)
class RoomDimSpikeInstrumentedTest {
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
    private fun await(message:String,timeoutMs:Long=120_000,condition:()->Boolean) {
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

    @Test fun gardenOpensWithADimBrightnessStage() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        assertEquals(RoomDimSpike.Choice.Dim,RoomDimSpike.applied)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace did not open") {nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
        click("Enter Garden")
        await("Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
        var scene:RoomGardenScene?=null
        await("Magic Tree did not load in the dim Stage") {inst.runOnMainSync {scene=RoomGardenScene.current};var ok=false
            inst.runOnMainSync {ok=scene?.plant(SpatialObjectType.MAGIC_TREE)!=null};ok}
        android.util.Log.i(RoomDimSpike.TAG,"ROOM_DIM_TEST applied=${RoomDimSpike.applied} space=${context.getSelfSpaceState()}")
        click("Back to Workspace")
        await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        // The marker is in the private clone only; the next choice is computed from it and stored there.
        assertEquals(RoomDimSpike.Choice.Dark,RoomDimSpike.next(app))
        assertEquals(RoomDimSpike.Choice.Off,RoomDimSpike.next(app))
        assertFalse(java.io.File(app.filesDir,RoomDimSpike.FILE).exists())
        assertEquals(RoomDimSpike.Choice.Dim,RoomDimSpike.applied)
    }
}
