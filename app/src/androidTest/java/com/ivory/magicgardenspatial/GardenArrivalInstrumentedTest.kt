package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenArrivalDiagnostics
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.MagicTreeModel
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.roomgarden.GardenArrivalTuning
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 enter-garden transition. Run only with [IsolatedUiProfileRunner] on emulator-5554. It checks that the
 * effect starts, is confirmed by native readback, and always leaves every plant at full size with its ray
 * target; it cannot check how the effect looks.
 */
@RunWith(AndroidJUnit4::class)
class GardenArrivalInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val d get()=GardenArrivalDiagnostics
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
        fail(message+" diagnostics: prepared=${d.prepared} confirmed=${d.confirmed} finished=${d.finished} arriving=${d.arriving} failures=${d.failures.get()}")
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}

    @Test fun plantsGrowInAndAreLeftAtFullSize() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace did not open") {nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
        // The Magic Tree must be in the Workspace for the send-off stars.
        await("Shared Magic Tree did not load") {main {com.ivory.magicgardenspatial.content.RuneVfxDiagnostics.live.get()>0}}
        assertEquals(0,d.sendOffs.get())
        val pd=com.ivory.magicgardenspatial.content.GardenPortalDiagnostics
        val portals=pd.enters.get();val passes=pd.passes.get()

        val pressed=SystemClock.uptimeMillis()
        click("Enter Garden")
        await("No send-off",5_000) {d.sendOffs.get()==1}
        await("Menu did not show the opening label",2_000) {nodes().any {matches(it,GardenArrivalTuning.SEND_OFF_LABEL)}}
        await("Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
        val opened=SystemClock.uptimeMillis()-pressed
        assertTrue("The garden was requested before the hold ended ($opened ms)",opened>=GardenArrivalTuning.SEND_OFF_HOLD_MS)

        // The wait: the entry portal is open in front of the player until the first plant starts to grow.
        await("No entry portal",20_000) {pd.enters.get()>portals}
        await("Magic Tree was not prepared for growth") {d.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name)}
        assertEquals("The Magic Tree is admitted first",SpatialObjectType.MAGIC_TREE.name,d.order.first {":" !in it}) // "Shared:" entries are the Workspace grow-in
        await("The portal did not pass and was not released",15_000) {pd.passes.get()>passes && pd.live==0}
        android.util.Log.i("MagicGardenArrival","ARRIVAL_TEST portalSpin=${pd.spin} portalGrew=${pd.grew} hints=${d.hints.get()} order=${d.order}")
        await("Growth did not end") {d.arriving.isEmpty() && d.finished.keys.containsAll(d.prepared.keys)}
        val grown=d.prepared.keys.filter {":" !in it}.toSet() // garden entries only; "Shared:" keys are the Workspace grow-in
        android.util.Log.i("MagicGardenArrival","ARRIVAL_TEST grown=$grown finished=${d.finished} confirmed=${d.confirmed} rest=${d.restScale} openedMs=$opened")
        for(type in grown) {
            assertEquals("$type ended as",  "done",d.finished[type])
            assertEquals("$type growth confirmed by readback",1,d.confirmed[type]?.get())
            assertEquals("$type rest scale",1f,d.restScale[type]!!,0.0001f)
        }
        assertTrue("A star or pivot entity takes input",d.inputFree)
        assertEquals(0,d.failures.get())

        // Every plant has its full size and is a ray target again.
        val scene=main {RoomGardenScene.current}!!
        val tree=main {scene.plant(SpatialObjectType.MAGIC_TREE)!!.let {it.visualBounds(it.root).size.y}}
        assertEquals(MagicTreeModel.FullHeight,tree,0.002f)
        SystemClock.sleep(600) // Physics registration follows the frame.
        val targets=main {scene.plantRayTargets()}
        for(type in grown) assertEquals("$type ray target",true to true,targets[SpatialObjectType.valueOf(type)])

        // The stars are released when they have ended.
        await("Stars were not released",8_000) {d.bursts.get()==d.burstsClosed.get()}

        // Back and in again: the button returns, and the transition plays again.
        click("Back to Workspace")
        await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
        assertFalse(nodes().any {matches(it,GardenArrivalTuning.SEND_OFF_LABEL)})
        click("Enter Garden")
        await("No second send-off",5_000) {d.sendOffs.get()==2}
        await("Second Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
        await("Second growth did not run") {d.prepared[SpatialObjectType.MAGIC_TREE.name]?.get()==2 && d.arriving.isEmpty()}
        for(type in grown) assertEquals("$type second rest scale",1f,d.restScale[type]!!,0.0001f)
        await("Second portal was not shown and released",15_000) {pd.enters.get()==portals+2 && pd.passes.get()==passes+2 && pd.live==0}
        await("Stars were not released after the second entry",8_000) {d.bursts.get()==d.burstsClosed.get()}
        assertEquals(0,d.failures.get())
        click("Back to Workspace")
        await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
    }
}
