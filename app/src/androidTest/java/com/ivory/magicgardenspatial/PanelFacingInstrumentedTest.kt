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
import com.ivory.magicgardenspatial.content.PanelDragDiagnostics
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.content.roomgarden.FullEyeHeight
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
import com.pico.spatial.core.container.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 panel facing. Run only with [NewPlayerUiProfileRunner] on emulator-5554 (a new empty profile in the cache,
 * never player saves). A movable garden panel's direction is never taken from a kept or saved place: it looks at
 * the player's head when it opens, when it is restored at a kept place, and while and after it is dragged.
 *
 * It reads the panels' real entity transforms in world space and compares them with a head position the test
 * samples itself. Drags are fed into the host's drag stream; the controller is not simulated, and the emulator's
 * head stays where it is. It cannot check how anything looks.
 */
@RunWith(AndroidJUnit4::class)
class PanelFacingInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val d get()=GardenDecorDiagnostics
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
    private fun matches(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label}
    private fun shown(label:String)=nodes().any {matches(it,label)}
    private fun enabled(label:String)=nodes().any {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
    private fun described(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.contains(label)
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail("$message; mode=${d.mode} inventoryOpen=${d.inventoryOpen}")
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}
    private fun log(text:String)=android.util.Log.i("MagicGardenDecor","PANEL_FACING_TEST $text")
    private fun scene()=RoomGardenScene.current!!

    /** What a panel entity really does, in world space: how far its face is off the head, and how far it is rolled. */
    private class Facing(val yawOffDeg:Double,val pitchOffDeg:Double,val rollDeg:Double,val wantedPitchDeg:Double,val at:Vector3) {
        override fun toString()="yawOff=%.2f pitchOff=%.2f roll=%.2f wantedPitch=%.2f at=%s".format(yawOffDeg,pitchOffDeg,rollDeg,wantedPitchDeg,at)
    }
    private fun deg(radians:Float)=Math.toDegrees(radians.toDouble())
    private fun wrap(degrees:Double):Double {var v=degrees%360.0;if(v>180) v-=360.0;if(v<-180) v+=360.0;return v}
    /** Main thread. [head] in world space. The panel's face is its +z axis, its right edge its +x axis. */
    private fun facing(panel:Entity,head:Vector3):Facing {
        val at=panel.convertPositionTo(Vector3.ZERO,null)
        val forward=panel.convertPositionTo(Vector3(0f,0f,1f),null)-at
        val right=panel.convertPositionTo(Vector3(1f,0f,0f),null)-at
        val to=head-at
        fun flat(v:Vector3)=sqrt(v.x*v.x+v.z*v.z)
        val yawOff=wrap(deg(atan2(forward.x,forward.z))-deg(atan2(to.x,to.z)))
        val wanted=deg(atan2(to.y,flat(to)));val actual=deg(atan2(forward.y,flat(forward)))
        return Facing(yawOff,actual-wanted,deg(atan2(right.y,flat(right))),wanted,at)
    }
    /** The rule: toward the head within 5 degrees about the vertical axis, no roll, and leaned toward the eyes (at most 30 degrees). */
    private fun assertFaces(name:String,f:Facing) {
        log("$name $f")
        assertTrue("$name is turned away from the head: $f",abs(f.yawOffDeg)<5.0)
        assertTrue("$name is rolled: $f",abs(f.rollDeg)<0.5)
        if(abs(f.wantedPitchDeg)<=29.5) assertTrue("$name does not lean toward the eyes: $f",abs(f.pitchOffDeg)<5.0)
        else assertTrue("$name leans the wrong way or too far: $f",(f.pitchOffDeg+f.wantedPitchDeg)*f.wantedPitchDeg>0 && abs(f.pitchOffDeg+f.wantedPitchDeg)<=30.5)
    }
    private fun enterGarden() {
        await("Workspace did not open",120_000) {enabled("Enter Garden")}
        click("Enter Garden")
        await("Full Space navigation",120_000) {context.getSelfSpaceState()==SpaceState.FULL_SPACE && shown("Back to Workspace")}
        val arrival=GardenArrivalDiagnostics
        await("Plants did not arrive",150_000) {arrival.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && arrival.arriving.isEmpty()}
    }

    @Test fun movablePanelsFaceTheHeadWhenOpenedRestoredAndDragged() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        assertNull("The test profile must be writable",services.rewards.storageError.value)
        // The new profile earns every stage of the shipped table through the real ledger, so the Inventory is unlocked.
        val rewards=services.rewards
        var n=0
        while(!rewards.state.value.completed) {
            val stage=rewards.state.value.currentStage!!
            while(rewards.state.value.bottle!!.energy<stage.requiredEnergy) assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted("facing-test-${n++}")))
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
        runBlocking {services.decor.initialize();for(r in services.decor.state.value.snapshot.records) assertTrue(services.decor.takeBack(r.id))}
        // A kept tray place well to the player's right (Stage metres). The old code reopened the tray here with the
        // turn it had in front of the player, so it looked past the player.
        val side=PotVector(0.90f,1.00f,-0.80f)
        app.panelLayout.inventory=side

        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        enterGarden()
        await("The Inventory entry did not appear") {d.barShown && enabled("Inventory")}
        val sampled=runBlocking {FullEyeHeight.samplePose(3_000)}
        val head=checkNotNull(sampled) {"The emulator gave no head position"}.first
        log("head=$head")

        // ---- 1. The tray opens at the kept place and looks at the head.
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
        val tray=checkNotNull(d.panel)
        val trayPanel=checkNotNull(main {tray.entity})
        // 1.1.0 (2026-12-06): no visible range any more. A kept or dragged place less than 60 degrees from the tray's
        // home direction is where the tray stays, exactly (the old checks waited for it to glide into the range).
        val Follow=com.ivory.magicgardenspatial.domain.model.ViewFollow
        fun trayOffset():com.ivory.magicgardenspatial.domain.model.ViewFollow.Offset {
            val view=main {com.ivory.magicgardenspatial.content.roomgarden.FullHead.viewIn(scene().sessionRoot())}!!
            return Follow.offset(view.first,view.second,main {tray.currentPlace()}!!)
        }
        fun inView(what:String) {
            val at=main {tray.currentPlace()}!!
            SystemClock.sleep(1_500)
            assertFalse("$what: the tray is following",d.following)
            assertEquals("$what: the tray did not stay where it was put (offset ${trayOffset()})",at,main {tray.currentPlace()}!!)
        }
        inView("opened at a kept place to the side")
        assertEquals("The tray opens exactly at the kept place",side,main {tray.currentPlace()}!!)
        assertTrue("The tray did not come in on the side it was kept at: ${trayOffset()}",trayOffset().right>0.1f)
        val opened=main {facing(trayPanel,head)}
        assertFaces("tray restored to the side",opened)
        assertTrue("The test place must be to the side of the player (else a tray facing straight ahead would pass)",
            abs(deg(atan2(head.x-opened.at.x,head.z-opened.at.z)))>8.0)
        // Its bar is under it and turned with it.
        val trayBar=checkNotNull(main {tray.bar.entity()})
        assertFaces("tray bar",main {facing(trayBar,head)}.let {Facing(it.yawOffDeg,0.0,it.rollDeg,0.0,it.at)})
        assertTrue("The bar is under the tray",main {trayBar.convertPositionTo(Vector3.ZERO,null).y}<opened.at.y)

        // ---- 2. A drag to the other side: it keeps looking at the head while it moves, and after the release.
        val trayDrag=checkNotNull(PanelDragDiagnostics.drags["Full:Inventory"])
        val from=checkNotNull(main {tray.currentPlace()})
        // The drag itself is not held back (round 8, decision 3): the tray is pulled into view after the release.
        val left=main {
            assertTrue(trayDrag.start(tray.bar.entity()))
            for(step in 1..7) {
                trayDrag.drag(Vector3(-0.20f,0.03f,-0.02f))
                assertFaces("tray during the drag, step $step",facing(trayPanel,head))
            }
            trayDrag.release()
            checkNotNull(tray.currentPlace())
        }
        assertEquals(from.x-1.40f,left.x,1e-3f);assertEquals(from.y+0.21f,left.y,1e-3f)
        val kept=checkNotNull(app.panelLayout.inventory)
        assertEquals("The kept place is the place the drag left",left,kept)
        inView("after a drag out of view")
        val dragged=main {facing(trayPanel,head)}
        assertFaces("tray after the drag",dragged)
        assertTrue("The drag did not take the tray to the other side: ${trayOffset()}",trayOffset().right<-0.1f && dragged.at.x<opened.at.x-0.25f)

        // ---- 3. Closed and opened again: from the kept place into view on that side, looking at the head.
        click("Close")
        await("Inventory did not close") {!d.inventoryOpen && main {d.panel?.shown}==false}
        click("Inventory")
        await("Inventory did not reopen") {d.inventoryOpen && main {d.panel?.shown}==true && main {tray.currentPlace()}!=null}
        inView("reopened")
        assertTrue("The tray did not reopen on the side it was left at: ${trayOffset()}",trayOffset().right<-0.1f)
        assertFaces("tray reopened at the dragged place",main {facing(checkNotNull(tray.entity),head)})

        // ---- 4. The Magic Tree panel: on its plant, looking at the head. v1.1.0: it has no drag bar (the part that
        // dragged the bar is removed); instead the tree is moved and the panel goes with it, still looking at the head.
        await("The Magic Tree panel did not appear",120_000) {main {scene().shownPanel(SpatialObjectType.MAGIC_TREE)!=null}}
        val magic=checkNotNull(main {scene().shownPanel(SpatialObjectType.MAGIC_TREE)})
        assertFaces("Magic Tree panel",main {facing(magic,head)})
        assertNull("A plant panel has no drag bar",main {scene().panelBar(SpatialObjectType.MAGIC_TREE)})
        assertNull("A plant panel has no drag",PanelDragDiagnostics.drags["Full:Magic"])
        val treeWas=main {scene().plant(SpatialObjectType.MAGIC_TREE)!!.snapshotObject()}
        val magicWas=main {magic.convertPositionTo(Vector3.ZERO,null)}
        val treeMoved=treeWas.copy(transform=treeWas.transform.copy(position=treeWas.transform.position.let {com.ivory.magicgardenspatial.domain.model.PotVector(it.x+0.3f,it.y,it.z+0.2f)}))
        // The host places a released plant and binds its panels again; the turn by no step is that second bind.
        main {scene().place(treeMoved);scene().turn(treeMoved.id,treeMoved.transform.rotation,0)}
        SystemClock.sleep(400)
        val magicNow=main {checkNotNull(scene().shownPanel(SpatialObjectType.MAGIC_TREE)).convertPositionTo(Vector3.ZERO,null)}
        assertTrue("The panel did not go with its tree: $magicWas -> $magicNow",kotlin.math.hypot(magicNow.x-magicWas.x,magicNow.z-magicWas.z)>0.15f)
        assertFaces("Magic Tree panel after its tree was moved",main {facing(checkNotNull(scene().shownPanel(SpatialObjectType.MAGIC_TREE)),head)})
        main {scene().place(treeWas);scene().turn(treeWas.id,treeWas.transform.rotation,0)}
        SystemClock.sleep(400)

        // ---- 5. The Take back button above a tapped item: looks at the head, also after the item is moved.
        await("Missing slot") {
            var clicked=false
            val node=nodes().firstOrNull {described(it,"Inventory slot: Mushroom Cluster") && it.config.contains(SemanticsActions.OnClick)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
        await("No item placed") {d.mode==DecorMode.Idle && services.decor.state.value.snapshot.records.size==1}
        val id=services.decor.state.value.snapshot.records.single().id
        main {d.tapItem!!.invoke(id)}
        await("The item's button was not shown") {(d.mode as? DecorMode.Selected)?.busy==false && d.hudAt!=null && d.toolsShown && enabled("Take back")}
        val hud=checkNotNull(main {d.tools})
        await("The HUD was not turned") {main {abs(facing(hud,head).yawOffDeg)<5.0}}
        val hudBefore=main {facing(hud,head)}
        assertFaces("edit HUD",hudBefore)
        val drag=checkNotNull(d.drag)
        main {
            val root=scene().get(id)!!.root
            drag.start(root);assertEquals(id,drag.activeId)
            drag.drag(com.pico.spatial.ui.geometry.Offset3D(300f,0f,0f),root)
            drag.release("PANEL_FACING_TEST_RELEASE")
        }
        await("The HUD did not follow the item") {main {abs(facing(hud,head).at.x-hudBefore.at.x)>0.002f}}
        await("The HUD did not turn to the head again") {main {abs(facing(hud,head).yawOffDeg)<5.0}}
        assertFaces("edit HUD after the item moved",main {facing(hud,head)})
        click("Take back")
        await("Item was not taken back") {d.mode==DecorMode.Idle && services.decor.state.value.snapshot.records.isEmpty()}

        // ---- 6. Reset layout forgets the kept place; the tray is in front of the player again and looks at the head.
        main {PanelDragDiagnostics.resets["Full"]!!.invoke()}
        assertNull(app.panelLayout.inventory)
        await("The tray did not go back in front of the player") {main {tray.currentPlace()}.let {it!=null && it!=kept}}
        await("The tray did not turn after the reset") {main {abs(facing(checkNotNull(tray.entity),head).yawOffDeg)<5.0}}
        assertFaces("tray after Reset layout",main {facing(checkNotNull(tray.entity),head)})
        assertFaces("Magic Tree panel after Reset layout",main {facing(checkNotNull(scene().shownPanel(SpatialObjectType.MAGIC_TREE)),head)})
        click("Close")
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        log("done")
    }
}
