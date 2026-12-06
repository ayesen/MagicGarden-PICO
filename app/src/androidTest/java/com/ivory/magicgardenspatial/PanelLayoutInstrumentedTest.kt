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
import com.ivory.magicgardenspatial.data.repository.PanelOffsetsFile
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.core.ecs.Entity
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

    @Test fun workspacePanelsMoveByTheirBarStayOnThePlantAndReset() {
        isolated()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not show Reset layout") {nodes().any {matches(it,"Reset layout")} && nodes().any {matches(it,"Enter Garden")} && nodes().any {matches(it,"Sound: On")}}
        val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
        await("The Magic Tree panel bar did not appear",120_000) {main {scene.panelBar(PanelKey.Magic)?.shown==true}}
        SystemClock.sleep(1_500)
        val drag=checkNotNull(PanelDragDiagnostics.drags["Shared:Magic"])
        val tree=checkNotNull(main {scene.magicTree()})
        val bar=checkNotNull(main {scene.panelBar(PanelKey.Magic)?.entity()})
        val before=otherSaves()
        val plantAt=main {world(tree.root)};val barAt=main {world(bar)}
        // Only the bar starts a drag: the plant, and a press that is not on the bar, do not.
        assertFalse(main {drag.start(tree.root)});assertFalse(main {drag.start(null)});assertFalse(drag.dragging)
        assertNull("The bar is not a plant target",main {scene.resolve(bar)})
        assertTrue(main {drag.start(bar)})
        main {drag.drag(Vector3(-0.03f,0.02f,0.01f))}
        val movedBar=main {world(bar)}
        assertFalse("The panel bar did not move",near(barAt,movedBar))
        assertTrue("The plant must not move",near(plantAt,main {world(tree.root)},0.0005f))
        // A long drag stays inside the volume.
        main {drag.drag(Vector3(5f,5f,5f))}
        val offset=main {scene.panelOffset(PanelKey.Magic)}
        assertTrue("A panel dragged far stays near: $offset",abs(offset.x)<1f && abs(offset.y)<1f && abs(offset.z)<1f)
        main {drag.drag(Vector3(-5f,-5f,-5f));drag.drag(Vector3(0.04f,0.03f,0.02f));drag.release()}
        val kept=main {scene.panelOffset(PanelKey.Magic)}
        assertFalse(kept.zero)
        await("The Workspace offset was not saved") {saved().let {it is PanelOffsetsFile.Loaded.Saved && it.offsets[PanelSpace.Shared,PanelKey.Magic]!=PanelOffset.Zero}}
        assertEquals("Only the Workspace entry is written",PanelOffset.Zero,saved().offsets[PanelSpace.Full,PanelKey.Magic])
        // The panel is still a child of its plant, so it follows the plant.
        assertTrue(main {var node:Entity?=bar;var found=false;while(node!=null) {if(node===tree.root) found=true;node=node.getParent()};found})
        SystemClock.sleep(600)
        assertEquals("The offset survives a refresh",kept,main {scene.refreshTimerPanel();scene.panelOffset(PanelKey.Magic)})
        assertEquals("No other save changed by dragging",before,otherSaves())
        val resets=PanelDragDiagnostics.resetCount.get()
        click("Reset layout")
        await("Reset layout did not run") {PanelDragDiagnostics.resetCount.get()>resets}
        await("Reset layout did not clear the Workspace offsets") {app.panelLayout.state.value.reset(PanelSpace.Full)==PanelOffsets() && main {scene.panelOffset(PanelKey.Magic).zero}}
        await("The reset was not saved") {saved().let {it is PanelOffsetsFile.Loaded.Saved && it.offsets[PanelSpace.Shared,PanelKey.Magic].zero}}
        await("The bar did not return") {near(barAt,main {world(bar)},0.003f)}
        assertTrue("Reset layout must not move a plant",near(plantAt,main {world(tree.root)},0.0005f))
        assertEquals("Reset layout must not touch progress or any other save",before,otherSaves())
        assertTrue(nodes().any {matches(it,"Enter Garden")} && nodes().any {matches(it,"Sound: On")})
        android.util.Log.i("MagicGardenInput","PANEL_LAYOUT_TEST space=Shared kept=$kept bar=$barAt moved=$movedBar files=${before.size}")
    }

    @Test fun gardenPanelsMoveByTheirBarAreSavedPerSpaceAndReset() {
        isolated()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not appear") {nodes().any {matches(it,"Enter Garden")}}
        click("Enter Garden")
        await("Garden menu did not show Reset layout",120_000) {nodes().any {matches(it,"Back to Workspace")} && nodes().any {matches(it,"Reset layout")} && nodes().any {matches(it,"Music: On")}}
        await("The garden scene did not appear") {RoomGardenScene.current!=null}
        val scene=checkNotNull(RoomGardenScene.current)
        await("The Magic Tree panel bar did not appear",180_000) {main {scene.panelBar(SpatialObjectType.MAGIC_TREE)?.shown==true}}
        val before=quietSaves()
        val types=main {listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).filter {scene.panelBar(it)?.shown==true}}
        assertTrue(SpatialObjectType.MAGIC_TREE in types)
        val plants=main {types.associateWith {world(checkNotNull(scene.plant(it)).root)}}
        val bars=main {types.associateWith {world(checkNotNull(scene.panelBar(it)?.entity()))}}
        for((index,type) in types.withIndex()) {
            val key=checkNotNull(PanelKey.of(type))
            val drag=checkNotNull(PanelDragDiagnostics.drags["Full:${key.name}"])
            val plant=checkNotNull(main {scene.plant(type)});val bar=checkNotNull(main {scene.panelBar(type)?.entity()})
            val panel=checkNotNull(main {scene.shownPanel(type)})
            val panelAt=main {world(panel)}
            assertNull("The bar is not a plant target",main {scene.resolve(bar)})
            assertFalse("A plant does not start a panel drag",main {drag.start(plant.root)})
            assertFalse("The panel canvas does not start a panel drag",main {drag.start(panel)})
            assertTrue(main {drag.start(bar)})
            // Final (2026-12-06): a panel stays within 0.3 m of its plant, so the drags are small enough to be free.
            val delta=Vector3(0.08f+0.02f*index,0.05f,0.05f)
            main {drag.drag(delta);drag.release()}
            val now=main {world(panel)}
            assertTrue("$type panel moved by ${Vector3(now.x-panelAt.x,now.y-panelAt.y,now.z-panelAt.z)}",near(Vector3(panelAt.x+delta.x,panelAt.y+delta.y,panelAt.z+delta.z),now,0.004f))
            // The bar is fixed under its panel and turned with it. A moved panel turns to the head again (panel
            // facing), so the bar swings a little with it: it keeps its distance to the panel and moves by about the drag.
            val barNow=main {world(bar)};val barWas=bars.getValue(type)
            fun gap(a:Vector3,b:Vector3)=kotlin.math.sqrt((a.x-b.x)*(a.x-b.x)+(a.y-b.y)*(a.y-b.y)+(a.z-b.z)*(a.z-b.z))
            val what="$type bar was $barWas is $barNow delta=$delta panel was $panelAt is $now"
            assertEquals("The bar stays fixed to its panel: $what",gap(barWas,panelAt),gap(barNow,now),0.002f)
            assertTrue("The bar stays under its panel: $what",barNow.y<now.y)
            assertTrue("The bar moves with its panel: $what",near(Vector3(barWas.x+delta.x,barWas.y+delta.y,barWas.z+delta.z),barNow,0.03f))
            assertTrue("The plant must not move",near(plants.getValue(type),main {world(plant.root)},0.0005f))
            await("The $type offset was not saved") {saved().let {it is PanelOffsetsFile.Loaded.Saved && abs(it.offsets[PanelSpace.Full,key].x-delta.x)<0.002f && abs(it.offsets[PanelSpace.Full,key].z-delta.z)<0.002f}}
            assertEquals("The Workspace entry is not written",PanelOffset.Zero,saved().offsets[PanelSpace.Shared,key])
            assertTrue("The panel is a child of its plant",main {var node:Entity?=panel;var found=false;while(node!=null) {if(node===plant.root) found=true;node=node.getParent()};found})
        }
        // The saved offset is what the next bind uses (the scene update runs after the save).
        SystemClock.sleep(800)
        assertTrue(main {abs(scene.panelOffset(SpatialObjectType.MAGIC_TREE).x-0.08f)<0.002f})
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
        assertEquals("No other save changed by dragging",before,otherSaves())
        val resets=PanelDragDiagnostics.resetCount.get()
        click("Reset layout")
        await("Reset layout did not run") {PanelDragDiagnostics.resetCount.get()>resets}
        await("Reset layout did not clear the garden offsets") {main {types.all {scene.panelOffset(it).zero}} && app.panelLayout.toolbar==null}
        await("The reset was not saved") {saved().let {loaded -> loaded is PanelOffsetsFile.Loaded.Saved && PanelKey.entries.all {loaded.offsets[PanelSpace.Full,it].zero}}}
        await("The bars did not return") {main {types.all {near(bars.getValue(it),world(checkNotNull(scene.panelBar(it)?.entity())),0.004f)}}}
        for(type in types) assertTrue("Reset layout must not move $type",near(plants.getValue(type),main {world(checkNotNull(scene.plant(type)).root)},0.0005f))
        assertEquals("Reset layout must not touch progress or any other save",before,otherSaves())
        android.util.Log.i("MagicGardenInput","PANEL_LAYOUT_TEST space=Full types=$types toolbar=${toolbarBar!=null} files=${before.size}")
        click("Back to Workspace")
        await("Workspace did not return",120_000) {nodes().any {matches(it,"Enter Garden")}}
    }
    /**
     * Headset round 2026-12-03: a garden panel that is out of the player's reach, or whose place is not a number,
     * goes back to its default place on its plant; a drag cannot carry it out of reach; Reset layout brings every
     * panel back. The far and not-a-number places are forced (no drag and no save file can produce them).
     */
    @Test fun gardenPanelsOutOfReachOrNotANumberGoBackToTheirPlantAndResetRestoresAll() {
        isolated()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not appear") {nodes().any {matches(it,"Enter Garden")}}
        click("Enter Garden")
        await("Garden menu did not show Reset layout",120_000) {nodes().any {matches(it,"Back to Workspace")} && nodes().any {matches(it,"Reset layout")}}
        await("The garden scene did not appear") {RoomGardenScene.current!=null}
        val scene=checkNotNull(RoomGardenScene.current)
        await("The Magic Tree panel bar did not appear",180_000) {main {scene.panelBar(SpatialObjectType.MAGIC_TREE)?.shown==true}}
        SystemClock.sleep(1500)
        val before=quietSaves()
        val types=main {listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).filter {scene.panelBar(it)?.shown==true}}
        assertTrue(SpatialObjectType.MAGIC_TREE in types)
        val owner=checkNotNull(main {checkNotNull(scene.plant(SpatialObjectType.MAGIC_TREE)).root.getParent()})
        fun at(e:Entity):Vector3=e.convertPositionTo(Vector3.ZERO,owner)
        fun finite(v:Vector3)=v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
        fun pot(v:Vector3)=PotVector(v.x,v.y,v.z)
        val head=checkNotNull(main {scene.headPlace()})
        val plants=main {types.associateWith {at(checkNotNull(scene.plant(it)).root)}}
        val defaults=main {types.associateWith {at(checkNotNull(scene.shownPanel(it)))}}
        for(type in types) assertTrue("$type starts at its default place",main {scene.panelOffset(type).zero})
        fun back(type:SpatialObjectType,what:String) {
            await("$type panel did not go back to its plant after $what") {main {
                val panel=scene.shownPanel(type)
                panel!=null && finite(at(panel)) && near(defaults.getValue(type),at(panel),0.004f) && scene.panelOffset(type).zero &&
                    scene.panelBar(type)?.entity()?.let {finite(at(it))}==true}}
            await("The recovery of $type after $what was not saved") {saved().let {it is PanelOffsetsFile.Loaded.Saved && it.offsets[PanelSpace.Full,checkNotNull(PanelKey.of(type))].zero} ||
                !File(app.filesDir,PanelOffsetsFile.FILE).exists()}
        }
        for(type in types) {
            val key=checkNotNull(PanelKey.of(type))
            // ---- 1. Forced 30 m away.
            var recovered=PanelDragDiagnostics.recoveries.get()
            main {scene.forcePanelOffset(type,Vector3(0f,0f,-30f))}
            back(type,"a forced far place")
            assertTrue("The far place of $type was not reported as recovered",PanelDragDiagnostics.recoveries.get()>recovered)
            // ---- 2. Forced to a place that is not a number.
            recovered=PanelDragDiagnostics.recoveries.get()
            // The SDK's vector cannot hold such a value (it throws), so the placement itself is made to meet one.
            main {scene.faultOnce=type;scene.forcePanelOffset(type,Vector3(0.25f,0.1f,0f))}
            assertNull("The fault was not met",main {scene.faultOnce})
            back(type,"a place that is not a number")
            assertTrue(PanelDragDiagnostics.recoveries.get()>recovered)
            // ---- 3. A saved place at the limit of the file (1.5 m on every axis) that is out of reach when it is applied.
            val corner=PanelOffset(1.5f,-1.5f,-1.5f)
            val place=defaults.getValue(type).let {PotVector(it.x+corner.x,it.y+corner.y,it.z+corner.z)}
            if(PanelReach.lost(place,head,pot(defaults.getValue(type)))) {
                recovered=PanelDragDiagnostics.recoveries.get()
                app.panelLayout.set(PanelSpace.Full,key,corner)
                back(type,"a saved place out of reach")
                assertTrue(PanelDragDiagnostics.recoveries.get()>recovered)
            } else android.util.Log.w("MagicGardenInput","PANEL_REACH_TEST type=$type corner within reach; saved-place case not exercised")
            // ---- 4. A drag away from the player stops at the edge of the reach and stays there (it is not sent back).
            val drag=checkNotNull(PanelDragDiagnostics.drags["Full:${key.name}"])
            val bar=checkNotNull(main {scene.panelBar(type)?.entity()})
            val panel=checkNotNull(main {scene.shownPanel(type)})
            val away=defaults.getValue(type).let {d -> val x=d.x-head.x;val z=d.z-head.z;val n=kotlin.math.hypot(x,z).coerceAtLeast(1e-3f);Vector3(x/n*0.4f,0f,z/n*0.4f)}
            val clamps=PanelDragDiagnostics.clamps.get()
            assertTrue(main {drag.start(bar)})
            main {repeat(6) {drag.drag(away)};drag.release()}
            val dragged=main {at(panel)}
            val allowed=PanelReach.far(head,pot(defaults.getValue(type)))
            val distance=PanelReach.distance(pot(dragged),head)
            android.util.Log.i("MagicGardenInput","PANEL_REACH_TEST type=$type default=${defaults.getValue(type)} dragged=$dragged distance=$distance allowed=$allowed head=$head")
            assertTrue("$type panel was dragged out of reach: $distance > $allowed",distance<=allowed+0.02f)
            assertTrue("The drag was not pulled back",PanelDragDiagnostics.clamps.get()>clamps)
            assertFalse("A drag to the edge of the reach is kept",main {scene.panelOffset(type).zero})
            SystemClock.sleep(500)
            assertFalse("A panel at the edge of the reach is not sent back",main {scene.panelOffset(type).zero})
            assertTrue("The plant must not move",near(plants.getValue(type),main {at(checkNotNull(scene.plant(type)).root)},0.0005f))
        }
        // ---- 5. Reset layout brings every panel back, also one whose place the scene holds but the file does not.
        main {scene.forcePanelOffset(types.first(),Vector3(0.2f,0.1f,0f))}
        val resets=PanelDragDiagnostics.resetCount.get()
        click("Reset layout")
        await("Reset layout did not run") {PanelDragDiagnostics.resetCount.get()>resets}
        for(type in types) back(type,"Reset layout")
        for(type in types) assertTrue("Nothing here may move $type",near(plants.getValue(type),main {at(checkNotNull(scene.plant(type)).root)},0.0005f))
        assertEquals("No other save changed",before,otherSaves())
        android.util.Log.i("MagicGardenInput","PANEL_REACH_TEST_DONE types=$types recoveries=${PanelDragDiagnostics.recoveries.get()} clamps=${PanelDragDiagnostics.clamps.get()}")
        click("Back to Workspace")
        await("Workspace did not return",120_000) {nodes().any {matches(it,"Enter Garden")}}
    }
}
