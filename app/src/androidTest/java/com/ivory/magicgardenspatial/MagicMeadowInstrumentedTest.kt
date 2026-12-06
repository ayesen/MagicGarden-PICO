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
import com.ivory.magicgardenspatial.content.MagicMeadowDiagnostics
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowPlan
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowPreview
import com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowTuning
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 Magic Meadow. Run only with [IsolatedUiProfileRunner] on emulator-5554. It checks that the meadow is
 * created after the plants, lies on the detected floor under the Magic Tree at the size of the claimed stages,
 * grows and shrinks by native tweens to exact end values, takes no input and is released. It cannot check how
 * the meadow looks.
 */
@RunWith(AndroidJUnit4::class)
class MagicMeadowInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val d get()=MagicMeadowDiagnostics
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
    private fun state()="created=${d.created} released=${d.released} grows=${d.grows} confirmed=${d.confirmed} hides=${d.hides} " +
        "failures=${d.failures} radius=${d.radius} rings=${d.rings} growing=${d.growing} centre=${d.centre}"
    private fun await(message:String,timeoutMs:Long=120_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail("$message; ${state()}")
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}
    private fun log(text:String)=android.util.Log.i("MagicGardenMeadow","MEADOW_TEST $text")
    private fun settled(radius:Float)=!d.growing && kotlin.math.abs(d.radius-radius)<1e-4f

    @Test fun meadowGrowsOnTheFloorAroundTheMagicTree() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        val created=d.created.get();val released=d.released.get()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace did not open") {nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
        assertEquals("No meadow in the Workspace",created,d.created.get())
        val pressed=SystemClock.uptimeMillis()
        click("Enter Garden")
        await("Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
        val arrival=GardenArrivalDiagnostics
        await("Plants did not arrive") {arrival.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && arrival.arriving.isEmpty()}
        val arrived=SystemClock.uptimeMillis()
        assertEquals("The meadow is not created before the plants have arrived",created,d.created.get())
        await("Meadow was not created",60_000) {d.created.get()==created+1}
        log("readyAfterArrivalMs=${SystemClock.uptimeMillis()-arrived} enterToArrivedMs=${arrived-pressed} textureMs=${d.textureMs} modelMs=${d.modelMs} " +
            "buildMs=${d.buildMs} entities=${d.entities} ringNodes=${d.ringNodes}")
        assertTrue("A meadow entity takes input",d.inputFree)
        assertEquals(MagicMeadowTuning.RING_OUTER_M.size,d.ringNodes)
        // Final look (2026-12-06): its own ground picture, flower models and built flowers, one group per ring.
        val look=com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowLook
        log("look magicGround=${d.magicGround} kitFlowers=${d.kitFlowers} builtFlowers=${d.builtFlowers} flowerRings=${d.flowerRings} failures=${d.failures.get()}")
        assertTrue("its own ground picture",d.magicGround)
        assertEquals(look.KIT_PER_RING.sum(),d.kitFlowers);assertEquals(look.BUILT_PER_RING.sum(),d.builtFlowers);assertEquals(look.RING_HEIGHT.size,d.flowerRings)
        assertTrue("nothing in the meadow takes a ray",d.inputFree)

        val claimed=app.developerProfiles.services.value.rewards.state.value.claimedStageIds.size
        // The delivered first gift (To-Do Tree) is one growth step, each claimed stage one more.
        val gift=!app.developerProfiles.services.value.delivery.giftPendingNow()
        val steps=MagicMeadowPlan.steps(gift,claimed)
        val actual=MagicMeadowPlan.radius(steps)
        await("Meadow did not grow to the claimed size $actual (claimed=$claimed gift=$gift)",40_000) {settled(actual)}
        val scene=main {RoomGardenScene.current}!!
        // The tree's root is at the middle of the model; its base is the Tree_Base_Center anchor.
        val tree=main {scene.magicTree()!!.let {it.anchors["Tree_Base_Center"]!!.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,it.root.getParent())}}
        val centre=d.centre!!
        log("claimed=$claimed gift=$gift steps=$steps radius=${d.radius} rings=${d.rings} groundSize=${d.groundSize} ringScales=${d.ringScales} centre=$centre tree=$tree")
        assertEquals(tree.x,centre.x,0.011f);assertEquals(tree.z,centre.z,0.011f)
        assertTrue("The meadow is not at the tree's base height",kotlin.math.abs(tree.y-centre.y)<=MagicMeadowTuning.TREE_ON_FLOOR_M)
        assertEquals(MagicMeadowPlan.groundSize(actual),d.groundSize,1e-4f)
        assertEquals(MagicMeadowPlan.rings(actual),d.rings)
        assertTrue("First growth was not confirmed by readback",d.confirmed.get()>=1)

        // DEV preview: every size, up and down. Each step ends at exact values.
        val max=MagicMeadowTuning.FULL_AT_STEPS
        for(step in (0..max).toList()+(max-1 downTo 0)) {
            val radius=MagicMeadowPlan.radius(step)
            val grows=d.grows.get();val confirmed=d.confirmed.get()
            val wasAt=d.radius
            main {MagicMeadowPreview.steps.value=step}
            await("Preview step $step did not settle at $radius",15_000) {settled(radius)}
            assertEquals(MagicMeadowPlan.groundSize(radius),d.groundSize,1e-4f)
            val rings=MagicMeadowPlan.rings(radius)
            assertEquals(List(d.ringScales.size) {if(it<rings) 1f else d.ringScales[it]},d.ringScales)
            assertTrue("Hidden rings are small",d.ringScales.drop(rings).all {it<0.05f})
            // Final look (2026-12-06): shown rings are tall near the tree and short at the edge; each ring's flowers are shown with it.
            val look=com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowLook
            assertEquals(look.RING_HEIGHT.take(rings),d.ringHeights)
            assertEquals(List(look.RING_HEIGHT.size) {if(it<rings) 1f else d.flowerScales[it]},d.flowerScales)
            assertTrue("Hidden flowers are small",d.flowerScales.drop(rings).all {it<0.05f})
            if(kotlin.math.abs(wasAt-radius)>0.01f) {
                assertEquals(grows+1,d.grows.get())
                assertEquals("Step $step growth confirmed by readback",confirmed+1,d.confirmed.get())
            }
            log("previewStep=$step radius=${d.radius} rings=${d.rings} groundSize=${d.groundSize}")
        }
        main {MagicMeadowPreview.clear()}
        await("Meadow did not return to the claimed size",15_000) {settled(actual)}

        // "Room meadow: Off" (settings): the meadow goes from the room garden at once and the choice is saved; On brings
        // it back at the size it has grown to (its growth was not touched).
        val meadowFile=java.io.File(app.filesDir,com.ivory.magicgardenspatial.data.repository.RoomMeadowSettingFile.FILE)
        val rewardsBefore=app.developerProfiles.services.value.rewards.state.value
        try {
            assertTrue("On by default",com.ivory.magicgardenspatial.platform.RoomMeadow.on)
            assertTrue(main {com.ivory.magicgardenspatial.platform.RoomMeadow.set(false)})
            await("Off did not hide the meadow: radius=${d.radius} settingOn=${d.settingOn}",15_000) {!d.settingOn && d.radius==0f && !d.growing}
            assertEquals(false,com.ivory.magicgardenspatial.data.repository.RoomMeadowSettingFile.decode(meadowFile.readText()))
            assertTrue("The Immersive Garden always shows it",com.ivory.magicgardenspatial.platform.RoomMeadow.shownIn(true))
            assertEquals("growth untouched",rewardsBefore,app.developerProfiles.services.value.rewards.state.value)
            log("room meadow off: radius=${d.radius} hides=${d.hides.get()}")
        } finally { main {com.ivory.magicgardenspatial.platform.RoomMeadow.set(true)} }
        await("On did not bring the meadow back at its size",30_000) {d.settingOn && settled(actual)}
        assertEquals(true,com.ivory.magicgardenspatial.data.repository.RoomMeadowSettingFile.decode(meadowFile.readText()))

        // At rest nothing is written: the diagnostics do not change.
        val before=state();SystemClock.sleep(1_500);assertEquals(before,state())
        // The plants keep their ray targets with the meadow around them.
        val targets=main {scene.plantRayTargets()}
        assertEquals(true to true,targets[SpatialObjectType.MAGIC_TREE])
        assertEquals(0,d.failures.get())
        assertEquals("No reward or save was touched: claimed stages",claimed,app.developerProfiles.services.value.rewards.state.value.claimedStageIds.size)

        click("Back to Workspace")
        await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        await("Meadow was not released",20_000) {d.released.get()==released+1}
        log("released ${state()}")
    }
}
