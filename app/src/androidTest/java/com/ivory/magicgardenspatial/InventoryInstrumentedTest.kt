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
import com.ivory.magicgardenspatial.content.GrassPatchDiagnostics
import com.ivory.magicgardenspatial.content.assets.MeadowAssets
import com.ivory.magicgardenspatial.domain.decor.GrassPatches
import com.ivory.magicgardenspatial.content.MushroomClusterPlaceholder
import com.ivory.magicgardenspatial.content.PanelDragDiagnostics
import com.ivory.magicgardenspatial.domain.model.PlantYaw
import com.pico.spatial.core.math.Vector3
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.data.repository.FileDecorRepository
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.decor.DecorRules
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
import com.pico.spatial.core.container.*
import com.pico.spatial.ui.geometry.Offset3D
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 Inventory and the Mushroom Cluster. Run only with [NewPlayerUiProfileRunner] on emulator-5554; it works on
 * a new empty profile in the cache, never on player saves. It checks the tray (moved by its bar), a slot tap that places an item,
 * edit mode (HUD, move, turn, Confirm, Cancel, Take back, one at a time), the save file, re-entry and Draw / Erase.
 * It presses controls through their semantics actions and calls the host's take-back and drag directly; it does
 * not check a controller ray, and it cannot check how anything looks.
 */
@RunWith(AndroidJUnit4::class)
class InventoryInstrumentedTest {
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
    private fun disabled(label:String)=nodes().any {matches(it,label) && it.config.contains(SemanticsProperties.Disabled)}
    private fun records()=services.decor.state.value.snapshot.records
    private fun state()="mode=${d.mode} inventoryOpen=${d.inventoryOpen} barShown=${d.barShown} records=${records().map {it.id.take(8)}} " +
        "scene=${RoomGardenScene.current?.decorIds()?.map {it.take(8)}}"
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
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
    private fun log(text:String)=android.util.Log.i("MagicGardenDecor","INVENTORY_TEST $text")
    private fun scene()=RoomGardenScene.current!!
    private fun pose(id:String)=main {scene().get(id)!!.snapshotObject().transform}
    private fun described(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.contains(label)
    private fun select(slot:String) {
        await("Missing slot $slot") {
            var clicked=false
            val node=nodes().firstOrNull {described(it,"Inventory slot: $slot") && it.config.contains(SemanticsActions.OnClick)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
        await("Slot $slot was not selected") {shown(slot)}
    }
    /** The Inventory is an entry of the system menu (kept open for this test by the runner); a slot is then selected. */
    private fun openInventory(slot:String="Magic Ivy") {
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true && nodes().any {described(it,"Inventory slot: Magic Ivy")}}
        select(slot)
    }
    private fun enterGarden() {
        await("Workspace did not open",120_000) {enabled("Enter Garden")}
        click("Enter Garden")
        await("Full Space navigation",120_000) {context.getSelfSpaceState()==SpaceState.FULL_SPACE && shown("Back to Workspace")}
        val arrival=GardenArrivalDiagnostics
        await("Plants did not arrive",150_000) {arrival.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && arrival.arriving.isEmpty()}
    }

    @Test fun inventoryPlacesMovesAndTakesBackTheMushroomCluster() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        assertNull("The test profile must be writable",services.rewards.storageError.value)
        // The new profile earns every stage of the shipped table through the real ledger (no popup is involved).
        val rewards=services.rewards
        var n=0
        while(!rewards.state.value.completed) {
            val stage=rewards.state.value.currentStage!!
            while(rewards.state.value.bottle!!.energy<stage.requiredEnergy) assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted("inventory-test-${n++}")))
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
        assertEquals(2,rewards.state.value.seedQuantities[PlantTypes.MushroomCluster])
        val ledger=rewards.state.value
        val store=services.decor
        runBlocking {store.initialize();for(r in store.state.value.snapshot.records) assertTrue(store.takeBack(r.id))}
        assertTrue(store.state.value.editable);assertTrue(records().isEmpty())
        val file=File(services.directory,FileDecorRepository.NAME)

        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        enterGarden()
        await("The bar did not appear") {d.barShown && enabled("Inventory")}
        assertFalse("At rest there is no tool bar",d.toolsShown || shown("Plant Ivy") || shown("Erase Ivy") || shown("Take back"))
        assertTrue(scene().decorIds().isEmpty())
        fun selected()=d.mode as? DecorMode.Selected
        fun yawDeg(id:String)=Math.toDegrees(PlantYaw.yaw(pose(id).rotation).toDouble())
        fun move(id:String) {
            val drag=checkNotNull(d.drag)
            main {
                val root=scene().get(id)!!.root
                drag.start(root);assertEquals(id,drag.activeId)
                drag.drag(Offset3D(40f,0f,0f),root)
                drag.release("INVENTORY_TEST_RELEASE")
            }
        }
        val itemBar=checkNotNull(d.rotateBars["Item"])

        // ---- The Inventory: Magic Ivy and the Mushroom Cluster.
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
        // The tray: one slot per item with a count badge; the first slot is selected.
        await("Slots") {listOf("Magic Ivy","Mushroom Cluster").all {slot -> nodes().any {described(it,"Inventory slot: $slot")}}}
        assertTrue(nodes().any {described(it,"Mushroom Cluster badge: 2/2")})
        assertTrue(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Ivy badge: ")}})
        await("Magic Ivy slot") {shown("Magic Ivy") && enabled("Draw")}
        val strokes=services.ivy.state.value.snapshot.strokes.size
        assertTrue("Erase is offered as before",enabled("Erase"))
        assertFalse("The old tray buttons are gone",shown("Place") || shown("Take back") || shown("Place here"))
        assertTrue("Opening the tray places nothing",d.mode==DecorMode.Idle && records().isEmpty() && !file.exists())

        // ---- The tray is moved by its bar and keeps that place until the app closes.
        val tray=checkNotNull(d.panel)
        val trayDrag=checkNotNull(PanelDragDiagnostics.drags["Full:Inventory"])
        val opened=checkNotNull(main {tray.currentPlace()})
        main {
            assertTrue(trayDrag.start(tray.bar.entity()))
            trayDrag.drag(Vector3(0.12f,0.05f,0f));trayDrag.release()
        }
        val movedTray=checkNotNull(main {tray.currentPlace()})
        assertEquals(opened.x+0.12f,movedTray.x,1e-3f);assertEquals(opened.y+0.05f,movedTray.y,1e-3f)
        assertEquals(movedTray,app.panelLayout.inventory)
        click("Close")
        await("Inventory did not close") {!d.inventoryOpen && main {d.panel?.shown}==false}
        openInventory()
        await("The tray did not reopen where it was left") {main {tray.currentPlace()}==movedTray}

        // ---- A tap on the slot places the item directly, saved; there is no edit step and no controls. The tray stays open.
        fun saved(id:String)=records().first {it.id==id}.transform
        fun savedYaw(id:String)=Math.toDegrees(PlantYaw.yaw(FileDecorRepository(file).load()!!.records.first {it.id==id}.transform.rotation).toDouble())
        select("Mushroom Cluster")
        await("No new item") {d.mode==DecorMode.Idle && scene().decorIds().size==1 && records().size==1}
        val first=records().single().id
        assertTrue("The tray stays open",d.inventoryOpen)
        val spawn=pose(first)
        log("spawn id=$first position=${spawn.position} strokes=$strokes")
        assertTrue(listOf(spawn.position.x,spawn.position.y,spawn.position.z).all {it.isFinite()})
        assertEquals(SpatialObjectType.MUSHROOM_CLUSTER,main {scene().get(first)!!.type})
        assertEquals(spawn,saved(first))
        assertEquals(records(),FileDecorRepository(file).load()!!.records)
        await("Badge after one") {nodes().any {described(it,"Mushroom Cluster badge: 1/2")}}
        SystemClock.sleep(400)
        assertFalse("A placed item shows no controls until it is tapped",d.toolsShown || main {itemBar.shown} || shown("Take back") || shown("Confirm") || shown("Cancel"))
        assertFalse("The edit HUD is gone",nodes().any {described(it,"Item edit controls")})

        // ---- Moved directly, like a core plant: the release is saved. No mode.
        move(first)
        val moved=pose(first)
        assertNotEquals(spawn,moved)
        await("A direct move was not saved") {saved(first)==moved && FileDecorRepository(file).load()!!.records==records()}
        assertEquals(DecorMode.Idle,d.mode);assertFalse(d.toolsShown)

        // ---- A tap shows the rotate bar and exactly one button, Take back, above the item.
        main {d.tapItem!!.invoke(first)}
        await("Tap did not show the controls") {selected()?.id==first && d.toolsShown && nodes().any {described(it,"Item controls")} && enabled("Take back")}
        assertFalse(shown("Confirm") || shown("Cancel") || shown("Place here") || shown("Done") || shown("Plant Ivy"))
        await("The button was not placed above the item") {d.hudAt?.let {h -> val top=main {scene().topOf(first)}!!
            kotlin.math.abs(h.x-top.x)<1e-3f && kotlin.math.abs(h.z-top.z)<1e-3f && h.y-top.y in 0.06f..0.10f}==true}
        await("Rotate bar of the item") {main {itemBar.shown}}
        val barAt=main {itemBar.position}!!
        val foot=main {scene().footprint(first)}!!
        assertTrue("The rotate bar sits at the base, outside the item: bar=$barAt item=${moved.position} footprint=${foot.size}",barAt.y<main {scene().topOf(first)}!!.y &&
            kotlin.math.hypot(barAt.x-moved.position.x,barAt.z-moved.position.z)>=minOf(foot.size.x,foot.size.z)/2)

        // ---- A turn is saved at once; a move while selected is saved and the controls follow.
        main {d.turnTap!!.invoke(first,1)}
        assertEquals(10.0,yawDeg(first),0.01)
        await("A turn was not saved") {kotlin.math.abs(savedYaw(first)-10.0)<0.01}
        move(first)
        await("A move while selected was not saved") {saved(first)==pose(first) && saved(first).position!=moved.position}
        await("The button and bar follow the item") {d.hudAt?.let {h -> kotlin.math.abs(h.x-main {scene().topOf(first)}!!.x)<1e-3f}==true &&
            main {itemBar.position}!!.x!=barAt.x}
        assertEquals("A move does not hide the controls",first,selected()?.id)
        main {d.turnPull!!.invoke(first,1)}
        assertEquals(20.0,yawDeg(first),0.01)
        await("A pulled turn was not saved") {kotlin.math.abs(savedYaw(first)-20.0)<0.01}
        val edited=pose(first)

        // ---- A tap on it again hides the controls. Nothing is undone.
        main {d.tapItem!!.invoke(first)}
        await("A second tap did not hide the controls") {d.mode==DecorMode.Idle && !d.toolsShown && !main {itemBar.shown}}
        assertEquals(edited,pose(first));assertEquals(edited,saved(first))
        assertEquals(setOf(first),scene().decorIds())

        // ---- The second item stands clear of the first.
        select("Mushroom Cluster")
        await("No second item") {d.mode==DecorMode.Idle && scene().decorIds().size==2 && records().size==2}
        val second=records().first {it.id!=first}.id
        val secondSpawn=pose(second)
        val a=pose(first).position;val b=secondSpawn.position
        log("first=$a second=$b")
        assertTrue("The second item was put inside the first",kotlin.math.abs(a.x-b.x)>=MushroomClusterPlaceholder.WIDTH*0.9f ||
            kotlin.math.abs(a.z-b.z)>=MushroomClusterPlaceholder.WIDTH*0.9f || kotlin.math.abs(a.y-b.y)>0.05f)
        assertEquals(listOf(first,second),records().map {it.id})
        await("Count after two") {shown("All 2 placed") && nodes().any {described(it,"Mushroom Cluster badge: 0/2")}}
        assertEquals(0,DecorRules.available(rewards.state.value.seedQuantities,records(),DecorType.MushroomCluster))
        // With no seed left a tap on the slot places nothing.
        select("Mushroom Cluster")
        SystemClock.sleep(400)
        assertTrue(records().size==2 && scene().decorIds().size==2)

        // ---- One item at a time: a tap on another item moves the controls to it.
        main {d.tapItem!!.invoke(second)}
        await("Controls of the second item") {selected()?.id==second}
        main {d.tapItem!!.invoke(first)}
        await("The other item did not take over the controls") {selected()?.id==first}
        assertEquals(secondSpawn,pose(second))

        // ---- A tap elsewhere, and A / X, hide the controls; what was done stays.
        main {d.turnTap!!.invoke(first,-1)}
        assertEquals(10.0,yawDeg(first),0.01)
        await("The turn back was not saved") {kotlin.math.abs(savedYaw(first)-10.0)<0.01}
        val turned=pose(first)
        main {d.tapElsewhere!!.invoke()}
        await("A tap elsewhere did not hide the controls") {d.mode==DecorMode.Idle && !d.toolsShown}
        assertEquals(turned,pose(first));assertEquals(turned,saved(first))
        main {d.tapItem!!.invoke(second)}
        await("Controls of the second item again") {selected()?.id==second}
        move(second)
        val secondMoved=pose(second)
        assertNotEquals(secondSpawn,secondMoved)
        main {d.shortcut!!.invoke()}
        await("The shortcut did not hide the controls") {d.mode==DecorMode.Idle && !d.toolsShown}
        assertEquals(secondMoved,pose(second))
        await("The move before the shortcut was not saved") {saved(second)==secondMoved}
        // The core plants are still there and still ray targets.
        assertEquals(true to true,main {scene().plantRayTargets()}[SpatialObjectType.MAGIC_TREE])

        // ---- No item controls during Ivy painting, and the other way round.
        main {d.tapItem!!.invoke(first)}
        await("Controls before Ivy") {selected()?.id==first}
        select("Magic Ivy");click("Draw")
        await("Draw did not enter planting") {RoomIvySession.current?.drawing?.planting==true}
        await("Planting did not hide the controls") {d.mode==DecorMode.Idle && !main {itemBar.shown}}
        assertEquals(turned,pose(first))
        main {d.tapItem!!.invoke(first)}
        SystemClock.sleep(300)
        assertEquals("No item controls while painting",DecorMode.Idle,d.mode)
        assertTrue("While painting the canvas is the Ivy tool bar",shown("Exit Planting") && !shown("Take back"))
        click("Exit Planting")
        await("Planting did not end") {RoomIvySession.current?.editing==false && enabled("Inventory")}

        // ---- Take back: the record is deleted, the seed returns.
        main {d.tapItem!!.invoke(first)}
        await("Controls before take back") {selected()?.id==first && enabled("Take back")}
        click("Take back")
        await("Item was not taken back") {d.mode==DecorMode.Idle && records().map {it.id}==listOf(second) && scene().decorIds()==setOf(second)}
        assertEquals(records(),FileDecorRepository(file).load()!!.records)
        openInventory()
        await("Seed returned") {nodes().any {described(it,"Mushroom Cluster badge: 1/2")}}
        // "Reset layout" forgets the tray's place; it never touches an item.
        main {PanelDragDiagnostics.resets["Full"]!!.invoke()}
        assertNull(app.panelLayout.inventory)
        await("The tray did not go back in front of the player") {main {tray.currentPlace()}.let {it!=null && it!=movedTray}}
        assertEquals(secondMoved,pose(second))
        click("Close")

        // ---- Re-entry: the saved item is restored where it was left.
        val saved=records().single()
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        enterGarden()
        await("Saved item was not restored") {main {RoomGardenScene.current?.decorIds()}==setOf(second)}
        assertEquals(saved.transform,pose(second))
        assertEquals(listOf(saved),records())

        // ---- Draw and Erase start the same Ivy modes as before.
        await("Bar after re-entry") {d.barShown && enabled("Inventory")}
        openInventory("Magic Ivy");click("Draw")
        await("Draw did not enter planting") {RoomIvySession.current?.drawing?.planting==true}
        await("Inventory did not close for Draw",5_000) {!d.inventoryOpen}
        click("Exit Planting")
        await("Planting did not end") {RoomIvySession.current?.editing==false && enabled("Inventory")}
        openInventory("Magic Ivy");click("Erase")
        await("Erase did not enter erasing") {RoomIvySession.current?.erasing==true}
        click("Exit Erasing")
        await("Erasing did not end") {RoomIvySession.current?.editing==false}
        // The ledger was never written by the Inventory.
        assertEquals(ledger,rewards.state.value)
        assertEquals(listOf(saved),records())
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        log("done ${state()}")
    }

    /**
     * v1.1 Flower Patch (in place of the automatic meadow ring). A new empty profile claims every stage, so it owns
     * ten patches (two per meadow stage), none placed. Checks the slot, a slot tap that places a patch, its native
     * make-up, edit mode (move, turn, Confirm, Cancel, Take back), placing every patch, the save file, the shared
     * ground texture across leaving and re-entering the garden, and that the ledger is never written.
     * The cap of 12 placed patches cannot be reached with ten owned; it is covered by the JVM tests.
     */
    @Test fun grassPatchesArePlacedEditedTakenBackAndRestored() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        assertNull("The test profile must be writable",services.rewards.storageError.value)
        val rewards=services.rewards
        var n=0
        while(!rewards.state.value.completed) {
            val stage=rewards.state.value.currentStage!!
            while(rewards.state.value.bottle!!.energy<stage.requiredEnergy) assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted("grass-test-${n++}")))
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
        val ledger=rewards.state.value
        assertNull("The ledger holds no grass",ledger.seedQuantities[PlantTypes.GrassPatch])
        val owned=GrassPatches.granted(true,ledger.claimedStageIds.size)
        assertEquals(10,owned)
        val seeds=GrassPatches.seeds(ledger.seedQuantities,owned)
        val store=services.decor
        runBlocking {store.initialize();for(r in store.state.value.snapshot.records) assertTrue(store.takeBack(r.id))}
        assertTrue(store.state.value.editable);assertTrue(records().isEmpty())
        val file=File(services.directory,FileDecorRepository.NAME)
        val g=GrassPatchDiagnostics
        val grass=DecorType.GrassPatch
        val kitsBefore=g.kits.get();val madeBefore=g.created.get();val loadsBefore=MeadowAssets.loads;val closesBefore=MeadowAssets.closes

        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        enterGarden()
        await("The bar did not appear") {d.barShown && enabled("Inventory")}
        await("The grass art was not loaded") {main {scene().grassReady}}
        assertEquals(kitsBefore+1,g.kits.get());await("The grass kit holds the grass texture and the Magic Meadow its own (final look, 2026-12-06): refs=${MeadowAssets.references} magic=${MeadowAssets.magicLive}") {MeadowAssets.references==1 && MeadowAssets.magicLive==1};assertEquals(loadsBefore+1,MeadowAssets.loads)
        assertTrue(scene().decorIds().isEmpty())
        fun selected()=d.mode as? DecorMode.Selected
        fun yawDeg(id:String)=Math.toDegrees(PlantYaw.yaw(pose(id).rotation).toDouble())
        fun move(id:String) {
            val drag=checkNotNull(d.drag)
            main {
                val root=scene().get(id)!!.root
                drag.start(root);assertEquals(id,drag.activeId)
                drag.drag(Offset3D(40f,0f,0f),root)
                drag.release("GRASS_TEST_RELEASE")
            }
        }
        fun badge(text:String)=nodes().any {described(it,"Flower Patch badge: $text")}
        val itemBar=checkNotNull(d.rotateBars["Item"])

        // ---- Red dot: a decoration of which the profile owns more keeps its dot until its slot is opened.
        // A display-only notice: the ledger is not written by it.
        val delivery=services.delivery
        delivery.finish(com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted("grass-dot-test",listOf(com.ivory.magicgardenspatial.domain.progression.PlantReward.UnlockPlant(com.ivory.magicgardenspatial.domain.progression.PlantTypes.MushroomCluster))),0)
        delivery.confirm(delivery.state.value.notices.last().id)
        assertEquals(setOf(DecorType.MushroomCluster),delivery.state.value.newDecor);assertTrue(delivery.state.value.dot)
        assertSame(ledger,services.rewards.state.value)

        // ---- The slot: ten patches, none placed. Opening the tray places nothing.
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
        await("Slots") {listOf("Magic Ivy","Mushroom Cluster","Flower Patch").all {slot -> nodes().any {described(it,"Inventory slot: $slot")}}}
        // Opening the Inventory is not opening the slot: the dot stays. The new slot is the selected one.
        assertTrue(delivery.state.value.dot);await("The new slot was not selected") {shown("Mushroom Cluster")}
        await("Badge of ten") {badge("10/10")}
        assertTrue(nodes().any {described(it,"Mushroom Cluster badge: 2/2")})
        assertTrue(d.mode==DecorMode.Idle && records().isEmpty() && !file.exists())

        // ---- A tap on the slot: one patch, saved first, then in edit mode.
        select("Flower Patch")
        await("Leaving the new slot did not clear its dot") {delivery.state.value.newDecor.isEmpty() && !delivery.state.value.dot}
        await("No new patch") {d.mode==DecorMode.Idle && scene().decorIds().size==1 && records().size==1}
        val first=records().single().id
        assertTrue("The tray stays open",d.inventoryOpen)
        val spawn=pose(first)
        assertTrue(listOf(spawn.position.x,spawn.position.y,spawn.position.z).all {it.isFinite()})
        assertEquals(SpatialObjectType.GRASS_PATCH,main {scene().get(first)!!.type})
        assertEquals(grass,records().single().type)
        assertEquals(spawn,records().single().transform)
        assertEquals(records(),FileDecorRepository(file).load()!!.records)
        assertTrue(file.readText().contains("|grass_patch|"))
        await("Badge after one") {badge("9/10")}
        // Its native make-up: the painted ground and the first tuft ring only, and only the root takes a ray.
        assertEquals(madeBefore+1,g.created.get());assertEquals(0,g.groundOnly.get());assertEquals(0,g.failures.get())
        assertEquals(1,g.lastRings);assertTrue("models=${g.lastModels}",g.lastModels>=2);assertTrue(g.lastInputOnRootOnly)
        // Flower Patch look: this patch's own colour set (from its ID), its flowers and its fireflies, which move.
        val fp=com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan
        val kit=com.ivory.magicgardenspatial.domain.decor.KitFlowers
        // Round 8: the flowers are the Stylized Nature MegaKit's models, this variant's planting.
        assertEquals("kit flower models loaded",kit.files.toSet(),g.kitFlowerFiles)
        assertEquals(fp.variant(first),g.lastVariant);assertEquals(kit.stands(first).size,g.lastKitFlowers);assertEquals(kit.stands(first).size,g.lastFlowers);assertEquals(fp.FIREFLIES,g.lastFireflies)
        log("flower patch kit stands=${kit.stands(first)} triangles=${kit.triangles(first)} cutouts=${com.ivory.magicgardenspatial.content.CutoutMaterials.found.toSortedMap()}")
        assertEquals("flowers failed",0,g.flowerFailures.get())
        assertTrue("models=${g.lastModels}",g.lastModels>=2+kit.stands(first).size+2*fp.FIREFLIES)
        await("The fireflies did not start to drift: starts=${g.sparkStarts.get()} moved=${g.sparkMoved}",15_000) {g.sparkStarts.get()>=1 && g.sparkMoved==true}
        assertTrue("two tweens a firefly: ${g.sparkAnimations.get()}",g.sparkAnimations.get()>=2*fp.FIREFLIES)
        log("flower patch variant=${g.lastVariant} flowers=${g.lastFlowers} fireflies=${g.lastFireflies} tweens=${g.sparkAnimations.get()}")
        val size=main {scene().footprint(first)!!.size}
        log("grass spawn id=$first position=${spawn.position} size=$size models=${g.lastModels}")
        // v1.1 irregular edge (2026-12-04): the ground follows the patch's own outline, which reaches up to 1.3 times
        // the old 45 cm quad's half-size at a lobe; the mean size is what it was.
        assertTrue("A patch is 30 to 40 cm of grass on a ground of 45 cm, up to 30 % more at a lobe, with flowers and fireflies up to 30 cm high: $size",size.x in 0.28f..0.59f && size.z in 0.28f..0.59f && size.y in 0.02f..0.30f)
        com.ivory.magicgardenspatial.content.GrassPatchDiagnostics.rims.getValue(first).let {rim ->
            assertEquals("the visible patch is 36 cm across on average",0.36f,2*rim.average().toFloat(),0.01f)
            assertTrue("irregular: ${rim.min()}..${rim.max()}",rim.max()-rim.min()>0.02f)
        }
        // A patch is upright on a level surface: its rotation is a turn about the vertical axis only.
        assertEquals(0f,spawn.rotation.x,1e-6f);assertEquals(0f,spawn.rotation.z,1e-6f)

        // ---- Like the mushrooms: no controls until it is tapped; moved directly and saved on release.
        SystemClock.sleep(300)
        assertFalse(d.toolsShown || main {itemBar.shown} || shown("Take back"))
        move(first)
        assertNotEquals(spawn,pose(first))
        await("A direct move was not saved") {records().single().transform==pose(first)}

        // ---- A tap shows the one Take back button and the rotate bar; a turn is saved at once (10 degree steps).
        main {d.tapItem!!.invoke(first)}
        await("Tap did not show the controls") {selected()?.id==first && d.toolsShown && nodes().any {described(it,"Item controls")} && enabled("Take back")}
        await("The button was not placed above the patch") {d.hudAt?.let {h -> val top=main {scene().topOf(first)}!!
            kotlin.math.abs(h.x-top.x)<1e-3f && kotlin.math.abs(h.z-top.z)<1e-3f && h.y-top.y in 0.06f..0.10f}==true}
        await("Rotate bar of the patch") {main {itemBar.shown}}
        main {d.turnPull!!.invoke(first,3)}
        assertEquals(30.0,yawDeg(first),0.01)
        val edited=pose(first)
        await("The turn was not saved") {records().single().transform==edited &&
            kotlin.math.abs(Math.toDegrees(PlantYaw.yaw(FileDecorRepository(file).load()!!.records.single().transform.rotation).toDouble())-30.0)<0.01}
        assertEquals(0f,edited.rotation.x,1e-6f);assertEquals(0f,edited.rotation.z,1e-6f)
        main {d.tapItem!!.invoke(first)}
        await("A second tap did not hide the controls") {d.mode==DecorMode.Idle && !d.toolsShown && !main {itemBar.shown}}
        assertEquals(edited,pose(first))

        // ---- Every patch can be placed; each is its own record and its own entity. One texture serves them all.
        for(i in 2..owned) {
            select("Flower Patch")
            await("No patch $i") {d.mode==DecorMode.Idle && scene().decorIds().size==i && records().size==i}
        }
        assertEquals(owned,records().count {it.type==grass});assertEquals(owned,records().map {it.id}.toSet().size)
        assertEquals(madeBefore+owned,g.created.get());assertEquals(0,g.groundOnly.get());assertEquals(0,g.failures.get())
        await("The grass kit holds the grass texture and the Magic Meadow its own (final look, 2026-12-06): refs=${MeadowAssets.references} magic=${MeadowAssets.magicLive}") {MeadowAssets.references==1 && MeadowAssets.magicLive==1};assertEquals(loadsBefore+1,MeadowAssets.loads)
        await("Count after ten") {shown("All 10 placed") && badge("0/10")}
        assertEquals(0,DecorRules.available(seeds,records(),grass))
        assertFalse("Ten placed is below the cap of twelve",DecorRules.full(records(),grass))
        // With none left a tap on the slot places nothing.
        select("Flower Patch")
        SystemClock.sleep(400)
        assertTrue(d.mode==DecorMode.Idle && records().size==owned && scene().decorIds().size==owned)
        // The mushrooms are untouched by the grass.
        assertTrue(nodes().any {described(it,"Mushroom Cluster badge: 2/2")})
        assertEquals(true to true,main {scene().plantRayTargets()}[SpatialObjectType.MAGIC_TREE])

        // ---- Take back: the record is deleted and the patch returns; the others are as they were, and a new one can be made.
        val second=records()[1].id
        val others=records().filter {it.id!=second}
        main {d.tapItem!!.invoke(second)}
        await("Controls before take back") {selected()?.id==second && enabled("Take back")}
        click("Take back")
        await("Patch was not taken back") {d.mode==DecorMode.Idle && records()==others && scene().decorIds()==others.map {it.id}.toSet()}
        assertEquals(records(),FileDecorRepository(file).load()!!.records)
        await("Patch returned") {badge("1/10")}
        for(r in others) assertEquals(r.transform,pose(r.id))
        select("Flower Patch")
        await("No patch after a take back") {d.mode==DecorMode.Idle && scene().decorIds().size==owned && records().size==owned}
        val last=records().first {r -> others.none {it.id==r.id}}.id
        assertEquals(0,g.groundOnly.get());assertEquals(0,g.failures.get())
        click("Close")

        // ---- Leaving the garden destroys the patches, then releases the texture; re-entry restores every patch.
        val saved=records()
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        await("The ground texture was not released with the garden") {MeadowAssets.references==0 && MeadowAssets.magicLive==0 && MeadowAssets.closes==closesBefore+1}
        enterGarden()
        await("The grass art was not loaded again") {main {RoomGardenScene.current?.grassReady}==true}
        await("Saved patches were not restored") {main {RoomGardenScene.current?.decorIds()}==saved.map {it.id}.toSet()}
        for(r in saved) assertEquals(r.transform,pose(r.id))
        assertEquals(edited,pose(first));assertTrue(saved.any {it.id==last})
        assertEquals(saved,records())
        await("The grass kit holds the grass texture and the Magic Meadow its own (final look, 2026-12-06): refs=${MeadowAssets.references} magic=${MeadowAssets.magicLive}") {MeadowAssets.references==1 && MeadowAssets.magicLive==1};assertEquals(0,g.groundOnly.get());assertEquals(0,g.failures.get())
        // The ledger was never written: the count of patches is worked out from it.
        assertEquals(ledger,rewards.state.value)
        assertNull(rewards.state.value.seedQuantities[PlantTypes.GrassPatch])
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        log("grass done ${state()}")
    }
}
