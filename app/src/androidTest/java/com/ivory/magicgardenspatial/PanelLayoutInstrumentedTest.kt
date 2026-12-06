package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenInputDiagnostics
import com.ivory.magicgardenspatial.content.PanelDragDiagnostics
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.data.repository.PanelOffsetsFile
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.core.ecs.Entity
import com.ivory.magicgardenspatial.content.transform
import com.pico.spatial.core.math.Vector3
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 movable panels: a panel moves only by its bar, the offset is saved per space, the panel stays on its
 * plant, and Reset layout restores panel places without touching a plant or any other save.
 * Drags are fed into the hosts' drag stream; the controller itself is not simulated. Isolated profile runner only.
 */
@RunWith(AndroidJUnit4::class)
class PanelLayoutInstrumentedTest {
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
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}
    private fun saved()=PanelOffsetsFile(File(app.filesDir,PanelOffsetsFile.FILE)).load()
    /** Every file of the isolated profile except the panel and menu positions. */
    private fun otherSaves():Map<String,String> = app.filesDir.walkTopDown().filter {it.isFile}
        .filterNot {it.name.startsWith(PanelOffsetsFile.FILE) || it.name.contains("-ui-layout-") || it.name.startsWith("main-hud-layout") || it.name.startsWith("system-button-")}
        .associate {it.relativeTo(app.filesDir).path to MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") {b -> "%02x".format(b)}}
    /** The one-time surface placement of a fresh garden entry writes plant poses; wait until the profile is quiet. */
    private fun quietSaves():Map<String,String> {
        var last=otherSaves();val until=SystemClock.uptimeMillis()+90_000
        while(SystemClock.uptimeMillis()<until) {SystemClock.sleep(3_000);val now=otherSaves();if(now==last) return now;last=now}
        fail("The profile kept changing");return last
    }
    private fun world(e:Entity):Vector3=e.convertPositionTo(Vector3.ZERO,null)
    private fun near(a:Vector3,b:Vector3,tolerance:Float=0.002f)=abs(a.x-b.x)<tolerance && abs(a.y-b.y)<tolerance && abs(a.z-b.z)<tolerance
    private fun isolated() = check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-")) {"Refuse to test against player saves"}

    /**
     * 1.1.0 last round (owner, after the headset test): in the Workspace a plant panel is not movable either. No drag
     * bar, no drag; an offset saved by an earlier version is ignored and stays in the file, also after Reset layout;
     * through a full turn of each plant in 10 degree steps, at its place and after a move, the panel is clear of the
     * turned model, inside the volume and faces the front. Replaces the test that dragged the Magic Tree's panel by
     * its bar (workspacePanelsMoveByTheirBarStayOnThePlantAndReset).
     */
    @Test fun workspacePlantPanelsAreFixedClearOfTheirPlantInsideTheVolumeAndResetKeepsTheFile() {
        isolated()
        val old=PanelKey.entries.associateWith {PanelOffset(0.06f,0.04f,0.03f)}
        old.forEach {(key,offset) -> app.panelLayout.set(PanelSpace.Shared,key,offset)}
        fun kept()=saved().let {loaded -> loaded is PanelOffsetsFile.Loaded.Saved && old.all {(key,offset) -> loaded.offsets[PanelSpace.Shared,key]==offset}}
        await("The earlier offsets were not saved") {kept()}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not show Reset layout") {nodes().any {matches(it,"Reset layout")} && nodes().any {matches(it,"Enter Garden")} && nodes().any {matches(it,"Sound: On")}}
        val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
        await("The Magic Tree panel did not appear",120_000) {main {scene.shownPanel(PanelKey.Magic)!=null}}
        SystemClock.sleep(1_500)
        val before=quietSaves()
        val types=mapOf(PanelKey.Magic to SpatialObjectType.MAGIC_TREE,PanelKey.Todo to SpatialObjectType.TODO_TREE,PanelKey.Timer to SpatialObjectType.TOMATO_CLOCK)
            .filterValues {main {scene.plantInstance(it)?.root?.enabled==true}}
        assertTrue("The Magic Tree is in the Workspace",PanelKey.Magic in types)
        fun log(text:String)=android.util.Log.i("MagicGardenInput","PANEL_LAYOUT_TEST space=Shared $text")
        var checked=0
        for((key,type) in types) {
            val plant=checkNotNull(main {scene.plantInstance(type)})
            // Open the plant's panel (the tree's is shown at once; the two small plants' with a tap).
            if(main {scene.shownPanel(key)}==null) main {scene.dispatchPlantPress();scene.dispatchPlantTap(plant.root)}
            await("The $type panel did not appear") {main {scene.shownPanel(key)!=null && scene.panelClearance(key)!=null}}
            SystemClock.sleep(500)
            val panel=checkNotNull(main {scene.shownPanel(key)})
            // No bar, no drag, no offset.
            assertNull("$type has a drag bar",main {scene.panelBar(key)})
            assertTrue("The saved offset of $type was applied",main {scene.panelOffset(key).zero})
            val drag=PanelDragDiagnostics.drags["Shared:${key.name}"]
            if(drag!=null) {assertFalse("A press on the panel started a drag",main {drag.start(panel)});assertFalse(main {drag.start(plant.root)});assertFalse(drag.dragging)}
            val at=main {world(panel)}
            main {scene.dragPanel(key,Vector3(0.05f,0.03f,0.01f))}
            SystemClock.sleep(200)
            assertTrue("A drag report moved the $type panel",near(at,main {world(panel)},0.0005f))
            assertTrue("The panel is a child of its plant",main {var node:Entity?=panel;var found=false;while(node!=null) {if(node===plant.root) found=true;node=node.getParent()};found})
            // A full turn in 10 degree steps: clear of the turned model, inside the volume, facing the front.
            val base=main {plant.snapshotObject()}
            fun turnRound(what:String):Pair<Float,Float> {
                var clear=Float.MAX_VALUE;var inside=Float.MAX_VALUE;var steps=0
                for(step in 1..36) {
                    // A turn the volume has no room for changes nothing (the rotate bar's rule): that step is not a new state.
                    if(main {scene.turn(type,base.transform.rotation,step)}==null) continue
                    SystemClock.sleep(40);steps++
                    val shown=checkNotNull(main {scene.shownPanel(key)}) {"$type $what step=$step: the panel is not shown"}
                    val c=checkNotNull(main {scene.panelClearance(key)});val i=checkNotNull(main {scene.panelInside(key)})
                    assertTrue("$type $what step=$step (x10 degrees): the panel meets its plant, clearance=$c",c>=0.004f)
                    assertTrue("$type $what step=$step (x10 degrees): the panel leaves the volume by ${-i} m",i>=0f)
                    val origin=main {world(shown)};val out=main {shown.convertPositionTo(Vector3(0f,0f,1f),null)}
                    val n=Vector3(out.x-origin.x,out.y-origin.y,out.z-origin.z).let {it*(1f/it.length())}
                    val front=main {val o=scene.volumeRoot()!!;val a=o.convertPositionTo(Vector3.ZERO,null);val b=o.convertPositionTo(Vector3(0f,0f,1f),null);Vector3(b.x-a.x,b.y-a.y,b.z-a.z).let {it*(1f/it.length())}}
                    assertTrue("$type $what step=$step: the panel does not face the front of the volume: $n",n.x*front.x+n.y*front.y+n.z*front.z>0.999f)
                    clear=minOf(clear,c);inside=minOf(inside,i)
                }
                assertTrue("$type $what: too few turns had room ($steps)",steps>=18)
                main {scene.turn(type,base.transform.rotation,0)}
                return clear to inside
            }
            val (clear,inside)=turnRound("at its place")
            // Moved (the host moves a plant's root and refreshes the panels, as a drag does): the panel goes with it.
            val root=plant.root;val p0=main {root.transform().position}
            val panelWas=main {world(panel)}
            main {root.transform().setPosition(Vector3(p0.x-0.05f,p0.y,p0.z-0.04f));scene.refreshTimerPanel()}
            SystemClock.sleep(200)
            val panelNow=main {world(checkNotNull(scene.shownPanel(key)))}
            assertTrue("$type panel did not go with its plant: $panelWas -> $panelNow",kotlin.math.hypot(panelNow.x-panelWas.x,panelNow.z-panelWas.z)>0.02f)
            val (clearMoved,insideMoved)=turnRound("moved")
            main {root.transform().setPosition(p0);scene.turn(type,base.transform.rotation,0);scene.refreshTimerPanel()}
            SystemClock.sleep(200)
            log("type=$type worstClearance=$clear worstInside=$inside moved: worstClearance=$clearMoved worstInside=$insideMoved")
            checked++
            if(key!=PanelKey.Magic) {main {scene.dispatchPlantPress();scene.dispatchPlantTap(plant.root)};SystemClock.sleep(400)}
        }
        // Reset layout still works for the rest, and leaves the saved offsets and every other save alone.
        val resets=PanelDragDiagnostics.resetCount.get()
        click("Reset layout")
        await("Reset layout did not run") {PanelDragDiagnostics.resetCount.get()>resets}
        SystemClock.sleep(800)
        assertTrue("Reset layout changed the saved offsets of an earlier version",kept())
        assertEquals("Reset layout or the checks changed a save",before,quietSaves())
        assertTrue(nodes().any {matches(it,"Enter Garden")} && nodes().any {matches(it,"Sound: On")})
        log("done checked=$checked types=${types.values}")
    }

    /**
     * v1.1.0 (2026-12-06): in the garden a plant panel is not movable. It has no drag bar and no drag; an offset
     * saved by an earlier version is ignored and stays in the file, also after Reset layout; a placement that meets
     * a value that is not a number keeps the panel where it was. Reset layout still resets the Ivy toolbar.
     * Replaces the two tests that dragged garden plant panels (saved per space; out of reach or not a number).
     */
    @Test fun gardenPlantPanelsAreFixedIgnoreSavedOffsetsAndResetKeepsTheFile() {
        isolated()
        val old=PanelKey.entries.associateWith {PanelOffset(0.2f,0.1f,0.05f)}
        old.forEach {(key,offset) -> app.panelLayout.set(PanelSpace.Full,key,offset)}
        fun kept()=saved().let {loaded -> loaded is PanelOffsetsFile.Loaded.Saved && old.all {(key,offset) -> loaded.offsets[PanelSpace.Full,key]==offset}}
        await("The earlier offsets were not saved") {kept()}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not appear") {nodes().any {matches(it,"Enter Garden")}}
        click("Enter Garden")
        await("Garden menu did not show Reset layout",120_000) {nodes().any {matches(it,"Back to Workspace")} && nodes().any {matches(it,"Reset layout")} && nodes().any {matches(it,"Music: On")}}
        await("The garden scene did not appear") {RoomGardenScene.current!=null}
        val scene=checkNotNull(RoomGardenScene.current)
        await("The Magic Tree panel did not appear",180_000) {main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)!=null}}
        val before=quietSaves()
        val types=main {listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).filter {scene.shownPanel(it)!=null}}
        assertTrue(SpatialObjectType.MAGIC_TREE in types)
        val plants=main {types.associateWith {world(checkNotNull(scene.plant(it)).root)}}
        fun finite(v:Vector3)=v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
        for(type in types) {
            val key=checkNotNull(PanelKey.of(type))
            val plant=checkNotNull(main {scene.plant(type)});val panel=checkNotNull(main {scene.shownPanel(type)})
            assertNull("$type has a drag bar",main {scene.panelBar(type)})
            assertNull("$type has a panel drag",PanelDragDiagnostics.drags["Full:${key.name}"])
            assertTrue("The saved offset of $type was applied",main {scene.panelOffset(type).zero})
            val tether=main {scene.panelTether(type)}
            assertTrue("$type panel is $tether m from its plant",tether!=null && tether<=PanelTether.LIMIT_M+0.03f)
            assertTrue("The panel is a child of its plant",main {var node:Entity?=panel;var found=false;while(node!=null) {if(node===plant.root) found=true;node=node.getParent()};found})
            val at=main {world(panel)}
            main {scene.dragPanel(type,Vector3(0.1f,0.05f,0f));scene.panelDragEnded(type)}
            SystemClock.sleep(300)
            assertTrue("A drag report moved the $type panel",near(at,main {world(panel)},0.0005f))
            // A placement that meets a value that is not a number: the panel keeps its place.
            val recovered=PanelDragDiagnostics.recoveries.get()
            main {scene.faultOnce=type;scene.turn(plant.id,plant.snapshotObject().transform.rotation,0)}
            assertNull("The fault was not met",main {scene.faultOnce})
            assertTrue(PanelDragDiagnostics.recoveries.get()>recovered)
            await("$type panel left its place after a value that is not a number") {main {finite(world(panel)) && near(at,world(panel),0.004f)}}
        }
        val bars=main {val found=mutableListOf<String>()
            fun visit(e:Entity) {if(e.getName().let {it.startsWith("Room") && it.endsWith("PanelBar")}) found+=e.getName();e.getChildren().forEach(::visit)}
            checkNotNull(scene.plant(SpatialObjectType.MAGIC_TREE)).root.getParent()?.let(::visit);found}
        assertTrue("Plant panel bars in the scene: $bars",bars.isEmpty())
        // Ivy toolbar: moved by its bar, remembered for this app run only.
        val toolbar=checkNotNull(PanelDragDiagnostics.drags["Full:Toolbar"])
        val toolbarBar=main {scene.let {_ -> var found:Entity?=null
            fun visit(e:Entity) {if(e.getName()=="RoomIvyToolbarBar") found=e;e.getChildren().forEach(::visit)}
            checkNotNull(scene.plant(SpatialObjectType.MAGIC_TREE)).root.getParent()?.let(::visit);found}}
        if(toolbarBar!=null && main {toolbarBar.enabled}) {
            val at=main {world(toolbarBar)}
            assertTrue(main {toolbar.start(toolbarBar)})
            main {toolbar.drag(Vector3(0.3f,0.1f,0.2f));toolbar.release()}
            assertTrue(near(Vector3(at.x+0.3f,at.y+0.1f,at.z+0.2f),main {world(toolbarBar)},0.004f))
            assertNotNull("The toolbar place is kept for this run",app.panelLayout.toolbar)
            assertFalse("The toolbar place is not written to the offsets file",File(app.filesDir,PanelOffsetsFile.FILE).readText().contains("toolbar"))
        } else android.util.Log.w("MagicGardenInput","PANEL_LAYOUT_TEST toolbar bar not shown; toolbar drag not exercised")
        assertEquals("No other save changed",before,otherSaves())
        val resets=PanelDragDiagnostics.resetCount.get()
        click("Reset layout")
        await("Reset layout did not run") {PanelDragDiagnostics.resetCount.get()>resets}
        await("Reset layout did not reset the Ivy toolbar") {app.panelLayout.toolbar==null}
        SystemClock.sleep(1_000)
        assertTrue("Reset layout changed the offsets saved by an earlier version",kept() && old.all {(key,offset) -> app.panelLayout.state.value[PanelSpace.Full,key]==offset})
        for(type in types) assertTrue("Reset layout must not move $type",near(plants.getValue(type),main {world(checkNotNull(scene.plant(type)).root)},0.0005f))
        assertEquals("Reset layout must not touch progress or any other save",before,otherSaves())
        android.util.Log.i("MagicGardenInput","PANEL_LAYOUT_TEST space=Full fixed types=$types toolbar=${toolbarBar!=null} files=${before.size}")
        click("Back to Workspace")
        await("Workspace did not return",120_000) {nodes().any {matches(it,"Enter Garden")}}
    }
}
