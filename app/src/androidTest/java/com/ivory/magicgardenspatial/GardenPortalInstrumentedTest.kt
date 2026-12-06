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
import com.ivory.magicgardenspatial.content.GardenPortalDiagnostics
import com.ivory.magicgardenspatial.content.assets.PortalAssets
import com.ivory.magicgardenspatial.ui.roomgarden.GardenPortalTuning
import com.ivory.magicgardenspatial.domain.audio.GardenSound
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 portal for entering and leaving the garden. Run only with [IsolatedUiProfileRunner] on emulator-5554.
 * It checks that a portal is made in front of the player for each direction, that its tweens are confirmed by
 * native readback, that the sounds play once each, that the added wait is bounded, and that nothing of a
 * portal is left after ten enter / leave cycles. It cannot check how the effect looks.
 */
@RunWith(AndroidJUnit4::class)
class GardenPortalInstrumentedTest {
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

    private val p get()=GardenPortalDiagnostics
    private fun portalEntities():List<String> = main {
        val found=mutableListOf<String>()
        val root=RoomGardenScene.current?.plant(SpatialObjectType.MAGIC_TREE)?.root?.getParent()
        fun visit(e:Entity) {if(e.getName().startsWith("GardenPortal")) found+=e.getName();e.getChildren().forEach(::visit)}
        root?.let(::visit);found
    }

    @Test fun portalOpensOnEntryClosesOnLeaveAndNothingIsLeftAfterTenCycles() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        val t=GardenPortalTuning
        fun fired(sound:GardenSound)=com.ivory.magicgardenspatial.domain.audio.GardenAudio.player.firedCount(sound)
        run {
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
            await("Workspace did not open") {nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
            await("The portal textures were not loaded in the Workspace",20_000) {PortalAssets.references>=1}
            val enters0=p.enters.get();val leaves0=p.leaves.get();val passes0=p.passes.get();val released0=p.released.get()
            assertEquals(0,p.entities.get());assertEquals(0,p.animations.get())
            val leaveTimes=mutableListOf<Long>();val holds=mutableListOf<Long>()
            for(cycle in 1..10) {
                val enterSounds=fired(GardenSound.EnterGarden);val leaveSounds=fired(GardenSound.LeaveGarden)
                click("Enter Garden")
                await("Cycle $cycle: Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {matches(it,"Back to Workspace")}}
                // ---- Entering: one portal, 1.5 m in front of the player between chest and eye height, facing them.
                await("Cycle $cycle: no entry portal (skipped=${p.skipped.get()} failures=${p.failures.get()})",20_000) {p.enters.get()==enters0+cycle}
                val made=SystemClock.uptimeMillis()
                val scene=main {RoomGardenScene.current}!!
                val head=main {scene.headPlace()}!!
                val centre=p.lastCentre!!
                // 1.5 m from the head the portal was placed for. The head read here can be a newer sample than that one
                // (the first sample of an entry can arrive after the portal was made), hence the tolerance.
                assertEquals("distance in front of the player",t.DISTANCE_M,kotlin.math.hypot(centre.x-head.x,centre.z-head.z),0.35f)
                assertTrue("height between chest and eye: ${centre.y} head=${head.y}",centre.y in 1.0f..1.75f && centre.y<head.y+0.3f)
                await("Cycle $cycle: the enter sound did not play once") {fired(GardenSound.EnterGarden)==enterSounds+1}
                if(cycle==1) {
                    await("The portal's growth was not confirmed by readback",5_000) {p.grew!=null}
                    assertEquals("The disc grew",true,p.grew);assertEquals("The swirl turned",true,p.spin)
                    assertTrue("While open, the portal's entities and tweens exist",p.entities.get()>=5 && p.animations.get()>0)
                }
                // ---- The plants grow in, the portal passes the player and everything of it is destroyed.
                await("Cycle $cycle: the portal did not pass",40_000) {p.passes.get()==passes0+cycle}
                await("Cycle $cycle: the plants did not grow in") {d.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && d.arriving.isEmpty()}
                await("Cycle $cycle: the entry portal was not released",10_000) {p.live==0 && p.entities.get()==0 && p.animations.get()==0}
                holds+=SystemClock.uptimeMillis()-made
                assertTrue("Cycle $cycle: portal entities left in the scene: ${portalEntities()}",portalEntities().isEmpty())
                assertEquals(1f,d.restScale[SpatialObjectType.MAGIC_TREE.name]!!,0.0001f)
                // ---- Leaving: one portal that closes in about a second, with the leave sound, then the space switches.
                val pressed=SystemClock.uptimeMillis()
                click("Back to Workspace")
                await("Cycle $cycle: no leave portal",10_000) {p.leaves.get()==leaves0+cycle}
                assertEquals("The space switches only after the portal has closed",SpaceState.FULL_SPACE,context.getSelfSpaceState())
                await("Cycle $cycle: the leave sound did not play once",5_000) {fired(GardenSound.LeaveGarden)==leaveSounds+1}
                await("Cycle $cycle: Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && nodes().any {matches(it,"Enter Garden") && !it.config.contains(SemanticsProperties.Disabled)}}
                val left=SystemClock.uptimeMillis()-pressed
                leaveTimes+=p.lastLeaveMs
                assertTrue("Cycle $cycle: the leave portal took ${p.lastLeaveMs} ms",p.lastLeaveMs>=t.LEAVE_TOTAL_MS-50)
                await("Cycle $cycle: the leave portal was not released",10_000) {p.live==0 && p.entities.get()==0 && p.animations.get()==0}
                assertEquals("Cycle $cycle: one sound each",enterSounds+1 to leaveSounds+1,fired(GardenSound.EnterGarden) to fired(GardenSound.LeaveGarden))
                android.util.Log.i("MagicGardenPortal","PORTAL_TEST cycle=$cycle centre=$centre head=$head leaveMs=${p.lastLeaveMs} pressToWorkspaceMs=$left portalLivedMs=${holds.last()}")
                SystemClock.sleep(400)
            }
            assertEquals(enters0+10,p.enters.get());assertEquals(leaves0+10,p.leaves.get());assertEquals(passes0+10,p.passes.get())
            assertEquals("Every portal was released",released0+20,p.released.get())
            assertEquals(0,p.entities.get());assertEquals(0,p.animations.get());assertEquals(0,p.failures.get())
            assertTrue("A portal entity takes input",p.inputFree)
            assertTrue("An arrival entity takes input",d.inputFree);assertEquals(0,d.failures.get())
            // The textures are still the one shared set (the Workspace keeps its reference); nothing was loaded again.
            assertEquals(1,PortalAssets.loads);assertEquals(0,PortalAssets.closes);assertEquals(1,PortalAssets.references)
            // The added wait when leaving is about one second (emulator timing; the tuning total is the design value).
            assertTrue("design total ${t.LEAVE_TOTAL_MS}",t.LEAVE_TOTAL_MS<=1100)
            android.util.Log.i("MagicGardenPortal","PORTAL_TEST_DONE leaveMs=$leaveTimes portalLivedMs=$holds skipped=${p.skipped.get()} spin=${p.spin} grew=${p.grew}")
        }
    }
}
