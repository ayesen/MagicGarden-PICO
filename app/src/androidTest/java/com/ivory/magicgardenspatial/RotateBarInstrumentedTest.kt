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
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.content.rotateBarPlace
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import java.security.MessageDigest
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 rotate bar of the core plants: shown with the expanded panel, 10 degree steps by an end tap or a pull of
 * the handle, the plant's place and its panel's direction unchanged, the turn saved in the pose record of the
 * space it was made in and nowhere else. Steps are fed into the hosts' turn functions; the controller ray, the
 * tap-or-drag threshold on real input and how the bar looks are not checked. Isolated profile runner only.
 */
@RunWith(AndroidJUnit4::class)
class RotateBarInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val d get()=GardenDecorDiagnostics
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
    private fun saves():Map<String,String> = app.filesDir.walkTopDown().filter {it.isFile}
        .associate {it.relativeTo(app.filesDir).path.replace('\\','/') to MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") {b -> "%02x".format(b)}}
    private fun quietSaves():Map<String,String> {
        var last=saves();val until=SystemClock.uptimeMillis()+90_000
        while(SystemClock.uptimeMillis()<until) {SystemClock.sleep(3_000);val now=saves();if(now==last) return now;last=now}
        fail("The profile kept changing");return last
    }
    private fun changed(before:Map<String,String>,after:Map<String,String>)=(before.keys+after.keys).filter {before[it]!=after[it]}.toSet()
    private fun world(e:Entity):Vector3=e.convertPositionTo(Vector3.ZERO,null)
    /** The direction of an entity's own X axis in the world. */
    private fun right(e:Entity):Vector3=e.convertPositionTo(Vector3(1f,0f,0f),null)-e.convertPositionTo(Vector3.ZERO,null)
    private fun near(a:Vector3,b:Vector3,tolerance:Float=0.002f)=abs(a.x-b.x)<tolerance && abs(a.y-b.y)<tolerance && abs(a.z-b.z)<tolerance
    private fun yawDeg(root:Entity)=Math.toDegrees(PlantYaw.yaw(root.snapshotRotation()).toDouble())
    private fun Entity.snapshotRotation()=transform().quaternion.let {PotRotation(it.x,it.y,it.z,it.w)}
    private fun Entity.transform()=components[com.pico.spatial.core.ecs.TransformComponent::class.java]!!
    /** The difference of two angles in degrees, in -180..180. */
    private fun turn(from:Double,to:Double):Double {var x=(to-from)%360.0;if(x>180) x-=360.0;if(x<-180) x+=360.0;return x}
    private fun isolated() = check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-")) {"Refuse to test against player saves"}

    @Test fun corePlantsTurnInTenDegreeStepsPerSpaceAndTheirPanelsKeepFacing() {
        isolated()
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not appear",120_000) {nodes().any {matches(it,"Enter Garden")}}
        val shared=checkNotNull(GardenInputDiagnostics.scene?.get())
        await("The Magic Tree panel did not appear",120_000) {main {shared.shownPanel(PanelKey.Magic)!=null}}
        SystemClock.sleep(2_000) // The Workspace grow-in ends.
        val sharedBar=checkNotNull(d.rotateBars["Shared:"+SpatialObjectType.MAGIC_TREE.name])
        val tree=checkNotNull(main {shared.magicTree()})
        fun tapTree()=main {shared.dispatchPlantPress();shared.dispatchPlantTap(tree.root)}

        // ---- Workspace: the bar exists only while the panel is expanded.
        if(main {sharedBar.shown}) { tapTree();await("The rotate bar did not hide with the panel") {!main {sharedBar.shown}} }
        assertFalse(main {sharedBar.shown})
        tapTree()
        await("The rotate bar did not appear with the expanded panel") {main {sharedBar.shown}}
        assertNull("The rotate bar is not a plant target",main {shared.resolve(sharedBar.entity())})
        val before=quietSaves()
        // 1.1.0 last round: no panel bar in the Workspace; the panel itself is read.
        val panelBar=checkNotNull(main {shared.shownPanel(PanelKey.Magic)})
        val yaw0=main {yawDeg(tree.root)};val at0=main {world(tree.root)}
        val panelRight=main {right(panelBar)};val treeRight=main {right(tree.root)}
        // One end tap = one step of 10 degrees; the other end turns back.
        main {d.sharedTurnTap!!.invoke(SpatialObjectType.MAGIC_TREE,1)}
        assertEquals(10.0,turn(yaw0,main {yawDeg(tree.root)}),0.05)
        assertFalse("The tree did not turn",near(treeRight,main {right(tree.root)},0.01f))
        await("The panel did not keep its direction") {near(panelRight,main {right(panelBar)},0.003f)}
        SystemClock.sleep(RotateBarTiming.AFTER_TAP_MS)
        main {d.sharedTurnTap!!.invoke(SpatialObjectType.MAGIC_TREE,-1)}
        assertEquals(0.0,turn(yaw0,main {yawDeg(tree.root)}),0.05)
        // A pull of the handle by three notches = 30 degrees; the knob springs back.
        main {d.sharedTurnPull!!.invoke(SpatialObjectType.MAGIC_TREE,3)}
        val sharedTurn=turn(yaw0,main {yawDeg(tree.root)})
        assertEquals(30.0,sharedTurn,0.05)
        assertFalse(main {sharedBar.dragging})
        assertTrue("The plant stays inside the volume near its place",near(at0,main {world(tree.root)},0.08f))
        await("The panel did not keep its direction after the pull") {near(panelRight,main {right(panelBar)},0.003f)}
        assertTrue(main {sharedBar.shown})
        // Saved in the Workspace record of the Magic Tree only.
        await("The Workspace turn was not saved") {changed(before,saves()).isNotEmpty()}
        SystemClock.sleep(1_500)
        val afterShared=saves()
        assertTrue("Only the Workspace Magic Tree pose is written: ${changed(before,afterShared)}",
            changed(before,afterShared).all {it.substringAfterLast('/').startsWith("magic-tree-shared-v1.properties")})
        tapTree()
        await("The rotate bar did not hide with the collapsed panel") {!main {sharedBar.shown}}

        // ---- Garden: its own turn; the Workspace turn is not carried over.
        click("Enter Garden")
        await("Garden did not open",120_000) {nodes().any {matches(it,"Back to Workspace")} && RoomGardenScene.current!=null}
        val scene=checkNotNull(RoomGardenScene.current)
        await("The Magic Tree did not arrive",180_000) {main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)!=null}}
        val beforeFull=quietSaves()
        val fullBar=checkNotNull(d.rotateBars[SpatialObjectType.MAGIC_TREE.name])
        val fullTree=checkNotNull(main {scene.plant(SpatialObjectType.MAGIC_TREE)})
        if(!main {fullBar.shown}) main {d.tapPlant!!.invoke(SpatialObjectType.MAGIC_TREE)}
        await("The garden rotate bar did not appear with the expanded panel") {main {fullBar.shown}}
        assertNull(main {scene.resolve(fullBar.entity())})
        val fullYaw0=main {yawDeg(fullTree.root)};val fullAt=main {world(fullTree.root)}
        val panel=checkNotNull(main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)})
        val fullPanelRight=main {right(panel)};val fullPanelAt=main {world(panel)}
        main {d.turnPull!!.invoke(fullTree.id,-2)}
        assertEquals(-20.0,turn(fullYaw0,main {yawDeg(fullTree.root)}),0.05)
        assertTrue("Turning does not move the plant",near(fullAt,main {world(fullTree.root)},0.0005f))
        val keptPanel={main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)}?.let {near(fullPanelRight,main {right(it)},0.003f)}==true &&
            // Newer rule (2026-12-04 evening, kept by the owner in round 8): the panel keeps its direction; it may move
            // clear of the turned tree, and stays within the limit of its plant.
            main {scene.panelTether(SpatialObjectType.MAGIC_TREE)}?.let {it<=com.ivory.magicgardenspatial.domain.model.PanelTether.LIMIT_M+0.03f}==true}
        val deadline=SystemClock.uptimeMillis()+15_000
        while(!keptPanel() && SystemClock.uptimeMillis()<deadline) SystemClock.sleep(100)
        assertTrue("The garden panel did not keep its direction or left its plant: right $fullPanelRight -> ${main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)?.let {right(it)}}} at $fullPanelAt -> ${main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)?.let {world(it)}}} head=${main {scene.headPlace()}}",keptPanel())
        SystemClock.sleep(RotateBarTiming.AFTER_TAP_MS)
        main {d.turnTap!!.invoke(fullTree.id,1)}
        assertEquals(-10.0,turn(fullYaw0,main {yawDeg(fullTree.root)}),0.05)
        await("The garden turn was not saved") {changed(beforeFull,saves()).isNotEmpty()}
        SystemClock.sleep(1_500)
        assertTrue("Only the garden Magic Tree pose is written: ${changed(beforeFull,saves())}",
            changed(beforeFull,saves()).all {it.substringAfterLast('/').startsWith("magic-tree-full-v1.properties")})
        main {d.tapPlant!!.invoke(SpatialObjectType.MAGIC_TREE)}
        await("The garden rotate bar did not hide with the collapsed panel") {!main {fullBar.shown}}

        // ---- Back in the Workspace the tree still has the Workspace turn.
        click("Back to Workspace")
        await("Workspace did not return",120_000) {nodes().any {matches(it,"Enter Garden")}}
        await("The Workspace turn was lost") {main {GardenInputDiagnostics.scene?.get()?.magicTree()?.root?.let {abs(turn(yaw0+sharedTurn,yawDeg(it)))<0.05}}==true}
        android.util.Log.i("MagicGardenInput","ROTATE_BAR_TEST sharedYaw0=$yaw0 sharedTurn=$sharedTurn fullYaw0=$fullYaw0")
    }

    /**
     * Headset round 2026-12-03 (the Magic Tree's bar was hidden by the trunk): the rotate bar of every core plant
     * is outside the plant's footprint (its visual bounds, as the plant is turned), by the margin, in the Workspace
     * and in the garden, also after the plant is turned; in the garden it is on the side that faces the player.
     * In the Workspace a bar that would leave the volume is kept inside it; such a case is logged, not failed.
     */
    @Test fun everyCorePlantsRotateBarIsOutsideItsFootprintInBothSpaces() {
        isolated()
        val types=listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)
        /** How far [at] (the plant root's own coordinates) is outside the footprint rectangle [b]; negative = inside. */
        fun outside(at:Vector3,b:com.pico.spatial.core.ecs.BoundingBox)=maxOf(at.x-b.max.x,b.min.x-at.x,at.z-b.max.z,b.min.z-at.z)
        fun log(text:String)=android.util.Log.i("MagicGardenInput","ROTATE_BAR_PLACE_TEST $text")
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Menu did not appear",120_000) {nodes().any {matches(it,"Enter Garden")}}
        val shared=checkNotNull(GardenInputDiagnostics.scene?.get())
        await("The Magic Tree panel did not appear",120_000) {main {shared.shownPanel(PanelKey.Magic)!=null}}
        SystemClock.sleep(2_000) // The Workspace grow-in ends.

        // ---- Workspace: the front (+z) edge of the footprint, plus the margin, unless the volume ends before it.
        val sharedTypes=main {types.filter {shared.plantInstance(it)?.root?.enabled==true}}
        assertTrue("The Magic Tree is in the Workspace",SpatialObjectType.MAGIC_TREE in sharedTypes)
        var sharedChecked=0;var sharedKeptInside=0
        for(type in sharedTypes) {
            val bar=checkNotNull(d.rotateBars["Shared:"+type.name])
            val plant=checkNotNull(main {shared.plantInstance(type)})
            if(!main {bar.shown}) main {shared.dispatchPlantPress();shared.dispatchPlantTap(plant.root)}
            await("$type: the Workspace rotate bar did not appear") {main {bar.shown}}
            for(turned in listOf(false,true)) {
                if(turned) { main {d.sharedTurnTap!!.invoke(type,3)};SystemClock.sleep(RotateBarTiming.AFTER_TAP_MS+400) }
                val owner=checkNotNull(main {bar.entity()?.getParent()})
                val wanted=checkNotNull(main {plant.rotateBarPlace(null,0.012f,RotateBarPlace.SHARED_MARGIN_M)}).position
                await("$type: the Workspace bar was not placed again (turned=$turned)") {main {
                    val expected=shared.rotateBarAt(type,bar.width/2+0.03f);val now=bar.position
                    expected!=null && now!=null && near(expected,now,0.0005f)}}
                val at=checkNotNull(main {bar.position})
                val local=main {owner.convertPositionTo(at,plant.root)}
                val bounds=main {plant.visualBounds(plant.root)}
                val scale=main {plant.root.transform().scaleVector.x}
                val gap=outside(local,bounds)*scale
                val keptInside=abs(at.z-wanted.z)>0.001f || abs(at.x-wanted.x)>0.001f
                log("space=Shared type=$type turned=$turned bar=$at wanted=$wanted gapM=$gap keptInsideVolume=$keptInside bounds=$bounds")
                // Also when the volume ends before the front place: the bar is then beside the plant, never inside it.
                assertTrue("$type (turned=$turned): the Workspace bar is inside the footprint: gap=$gap",gap>=RotateBarPlace.SHARED_MARGIN_M-0.003f)
                if(keptInside) sharedKeptInside++ else sharedChecked++
                assertTrue("$type: the bar is at the plant's base",main {plant.visualBounds(owner)}.let {at.y<(it.min.y+it.max.y)/2})
            }
            main {shared.dispatchPlantPress();shared.dispatchPlantTap(plant.root)}
            await("$type: the Workspace rotate bar did not hide") {!main {bar.shown}}
        }
        assertTrue("No Workspace bar could be checked outside the volume clamp",sharedChecked>0)

        // ---- Garden: the edge of the footprint on the side that faces the player, plus the margin.
        click("Enter Garden")
        await("Garden did not open",120_000) {nodes().any {matches(it,"Back to Workspace")} && RoomGardenScene.current!=null}
        val scene=checkNotNull(RoomGardenScene.current)
        await("The Magic Tree did not arrive",180_000) {main {scene.shownPanel(SpatialObjectType.MAGIC_TREE)!=null}}
        SystemClock.sleep(2_500) // The plants have grown in: full size and bounds.
        val fullTypes=main {types.filter {scene.plant(it)?.root?.enabled==true}}
        assertTrue(SpatialObjectType.MAGIC_TREE in fullTypes)
        val head=checkNotNull(main {scene.headPlace()})
        var fullChecked=0
        for(type in fullTypes) {
            val bar=checkNotNull(d.rotateBars[type.name])
            val plant=checkNotNull(main {scene.plant(type)})
            if(!main {bar.shown}) main {d.tapPlant!!.invoke(type)}
            await("$type: the garden rotate bar did not appear",30_000) {main {bar.shown}}
            for(turned in listOf(false,true)) {
                if(turned) { main {d.turnTap!!.invoke(plant.id,3)};SystemClock.sleep(RotateBarTiming.AFTER_TAP_MS+600) }
                val owner=checkNotNull(main {plant.root.getParent()})
                val at=checkNotNull(main {bar.position})
                val root=main {plant.root.transform().position}
                val local=main {owner.convertPositionTo(at,plant.root)}
                val bounds=main {plant.visualBounds(plant.root)}
                val scale=main {plant.root.transform().scaleVector.x}
                val gap=outside(local,bounds)*scale
                val toHead=(head.x-root.x)*(at.x-root.x)+(head.z-root.z)*(at.z-root.z)
                log("space=Full type=$type turned=$turned bar=$at root=$root head=$head gapM=$gap towardHead=$toHead bounds=$bounds")
                assertTrue("$type (turned=$turned): the garden bar is inside the footprint: gap=$gap",gap>=RotateBarPlace.FULL_MARGIN_M*0.5f)
                assertTrue("$type (turned=$turned): the garden bar is not on the player's side",toHead>0f)
                assertTrue("$type: the bar is at the plant's base",main {plant.visualBounds(owner)}.let {at.y<(it.min.y+it.max.y)/2})
                fullChecked++
            }
            main {d.tapPlant!!.invoke(type)}
            await("$type: the garden rotate bar did not hide") {!main {bar.shown}}
        }
        log("done sharedTypes=$sharedTypes sharedChecked=$sharedChecked sharedKeptInsideVolume=$sharedKeptInside fullTypes=$fullTypes fullChecked=$fullChecked")
        assertEquals(fullTypes.size*2,fullChecked)
        click("Back to Workspace")
        await("Workspace did not return",120_000) {nodes().any {matches(it,"Enter Garden")}}
    }
}

private object RotateBarTiming { const val AFTER_TAP_MS=com.ivory.magicgardenspatial.content.RotateBar.TAP_DEBOUNCE_MS+100 }
