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
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.pico.spatial.core.math.Vector3
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.data.repository.FileDecorRepository
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.decor.DecorRules
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.content.DecorModels
import com.ivory.magicgardenspatial.domain.model.DecorModelFit
import org.junit.Assert.assertNotNull
import com.ivory.magicgardenspatial.content.DecorModelDiagnostics
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.content.roomgarden.WallAnchorDiagnostics
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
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
 * v1.1 wall decorations and the Moonbell Lantern. Run only with [NewPlayerUiProfileRunner] on emulator-5554; it
 * works on a new empty profile in the cache, never on player saves. It checks the hint when no wall is known,
 * hanging from the Inventory (flush, upright, facing out, about eye height, saved), the Take back button without a
 * rotate bar, sliding along the frozen wall with the wall overlay, the ray target while painting, re-entry, and
 * the hook for supplied models. It calls the host's grab and drag directly; it does not check a controller ray,
 * the world anchor across sessions, or how anything looks.
 */
@RunWith(AndroidJUnit4::class)
class WallDecorInstrumentedTest {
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

    private fun earnEverything() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        assertNull("The test profile must be writable",services.rewards.storageError.value)
        val rewards=services.rewards
        var n=0
        // 2026-12-05 curve: up to the first lantern stage, so that this test still has exactly one lantern.
        while("gift_moonbell_lantern" !in rewards.state.value.claimedStageIds) {
            val stage=rewards.state.value.currentStage!!
            while(rewards.state.value.bottle!!.energy<stage.requiredEnergy) assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted("wall-test-${n++}")))
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
        assertEquals("gift_moonbell_lantern",rewards.state.value.claimedStageIds.last())
        assertEquals(1,rewards.state.value.seedQuantities[PlantTypes.MoonbellLantern])
        runBlocking {services.decor.initialize();for(r in services.decor.state.value.snapshot.records) assertTrue(services.decor.takeBack(r.id))}
    }
    private fun point(id:String)=pose(id).position.let {SurfacePoint(it.x,it.y,it.z)}
    private fun walls()=main {d.walls!!.invoke()}
    private fun nodesOf(id:String):List<Entity> = main {
        val all=mutableListOf<Entity>()
        fun walk(e:Entity) {all+=e;e.getChildren().forEach(::walk)}
        walk(scene().get(id)!!.root);all
    }
    /** Flush on a detected wall, upright, facing out of it. */
    private fun assertHangs(id:String) {
        val at=point(id);val q=pose(id).rotation
        val face=checkNotNull(WallMount.seat(walls(),at)) {"The lantern is not on a wall: $at walls=${walls().map {it.id}}"}
        assertEquals("flush",WallMount.LIFT_M,WallMount.distance(face,at),2e-3f)
        assertEquals("upright",0f,WallMount.tilt(q),1e-4f)
        val out=SurfacePoint(2f*(q.x*q.z+q.w*q.y),2f*(q.y*q.z-q.w*q.x),1f-2f*(q.x*q.x+q.y*q.y))
        assertEquals("faces out",1f,out.dot(face.normal),1e-3f)
    }

    /** A pose with -0.0 written as 0.0: the two are the same pose but not equal as data. */
    private fun plain(t:PotTransform)=PotTransform(PotVector(t.position.x+0f,t.position.y+0f,t.position.z+0f),
        PotRotation(t.rotation.x+0f,t.rotation.y+0f,t.rotation.z+0f,t.rotation.w+0f),PotVector(t.scale.x+0f,t.scale.y+0f,t.scale.z+0f))

    @Test fun moonbellLanternHangsSlidesAlongItsWallAndIsTakenBack() {
        earnEverything()
        val file=File(services.directory,FileDecorRepository.NAME)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        enterGarden()
        await("The bar did not appear") {d.barShown && enabled("Inventory")}
        await("The emulator room has no wall for this test",90_000) {d.walls!=null && walls().isNotEmpty()}
        log("walls=${walls().map {it.id.take(8)+"@"+it.normal}} head=${main {scene().headPlace()}}")
        fun selected()=d.mode as? DecorMode.Selected
        val itemBar=checkNotNull(d.rotateBars["Item"])
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
        await("Lantern slot") {nodes().any {described(it,"Inventory slot: Moonbell Lantern")} && nodes().any {described(it,"Moonbell Lantern badge: 1/1")}}

        // ---- No wall known: a short hint, nothing placed, nothing saved.
        d.hideWalls=true
        select("Moonbell Lantern")
        await("No hint without a wall") {d.hint==InventoryCopy.NO_WALL && shown(InventoryCopy.NO_WALL)}
        assertTrue(records().isEmpty() && scene().decorIds().isEmpty() && !file.exists() && d.mode==DecorMode.Idle)
        d.hideWalls=false

        // ---- A tap on the slot hangs it on the nearest wall in front, about eye height, saved; no edit step.
        select("Moonbell Lantern")
        await("The lantern was not hung") {d.mode==DecorMode.Idle && scene().decorIds().size==1 && records().size==1}
        val id=records().single().id
        assertEquals(DecorType.MoonbellLantern,records().single().type)
        assertEquals(SpatialObjectType.MOONBELL_LANTERN,main {scene().get(id)!!.type})
        assertHangs(id)
        val hung=pose(id)
        val head=main {scene().headPlace()}!!
        val face=WallMount.seat(walls(),point(id))!!
        log("hung id=$id position=${hung.position} wall=${face.id} y=${face.minY}..${face.maxY} head=$head")
        val wanted=(head.y-WallMount.EYE_DROP_M).let {y -> if(face.minY+WallMount.EDGE_M<=face.maxY-WallMount.EDGE_M) y.coerceIn(face.minY+WallMount.EDGE_M,face.maxY-WallMount.EDGE_M) else (face.minY+face.maxY)/2}
        assertEquals("about eye height",wanted,hung.position.y,0.02f)
        assertEquals(plain(hung),plain(records().single().transform));assertEquals(records(),FileDecorRepository(file).load()!!.records)
        await("Badge after one") {nodes().any {described(it,"Moonbell Lantern badge: 0/1")}}
        // The supplied model with its glow, and one ray target, on the root.
        val parts=nodesOf(id)
        assertTrue(main {listOf("MoonbellModel","MoonbellGlow","MoonbellHalo").all {name -> parts.any {it.getName()==name}}})
        assertFalse("The placeholder is not used",main {parts.any {it.getName()=="Bell"}})
        assertTrue("The glow is on",main {parts.first {it.getName()=="MoonbellGlow"}.enabled && parts.first {it.getName()=="MoonbellHalo"}.enabled})
        assertTrue(main {parts.all {e -> val c=e.components[CollisionComponent::class.java]!=null;val i=e.components[InteractableComponent::class.java]!=null
            if(e===parts.first()) c && i else !c && !i}})
        // A world anchor is asked for at the released pose; either answer is handled (the Stage pose stays in charge without one).
        await("No anchor attempt",15_000) {WallAnchorDiagnostics.created.get()+WallAnchorDiagnostics.createFailed.get()>=1}
        log("anchor created=${WallAnchorDiagnostics.created.get()} failed=${WallAnchorDiagnostics.createFailed.get()} stored=${WallAnchorDiagnostics.stored.get()}")
        // With no seed left a tap on the slot hangs nothing.
        select("Moonbell Lantern");SystemClock.sleep(400)
        assertEquals(1,records().size)

        // ---- A tap shows one button, Take back, and no rotate bar; a tap again hides it.
        main {d.tapItem!!.invoke(id)}
        await("Tap did not show Take back") {selected()?.id==id && d.toolsShown && nodes().any {described(it,"Item controls")} && enabled("Take back")}
        SystemClock.sleep(400)
        assertFalse("A wall item has no rotate bar",main {itemBar.shown})
        assertFalse(shown("Confirm") || shown("Cancel"))
        main {d.turnTap!!.invoke(id,1)};SystemClock.sleep(200)
        assertEquals("A wall item is never turned",hung.rotation,pose(id).rotation)
        main {d.tapItem!!.invoke(id)}
        await("A second tap did not hide the button") {d.mode==DecorMode.Idle && !d.toolsShown}

        // ---- Grabbed, it slides along its wall (the walls are shown), never off it; the release is saved.
        val drag=checkNotNull(d.drag)
        assertTrue("The grab was refused",main {d.grabWall!!.invoke(id)})
        assertEquals(id,main {drag.activeId})
        assertTrue("The walls are shown while it is dragged",main {d.highlightedWalls!!.invoke()}.contains(face.id))
        main {
            val root=scene().get(id)!!.root
            drag.drag(Offset3D(60f,-30f,0f),root);drag.drag(Offset3D(0f,0f,400f),root);drag.drag(Offset3D(25f,10f,-300f),root)
        }
        val held=point(id)
        assertEquals("Still flush while in the hand",WallMount.LIFT_M,WallMount.distance(face,held),2e-3f)
        assertTrue("It did not move along the wall: ${hung.position} -> $held",(held-SurfacePoint(hung.position.x,hung.position.y,hung.position.z)).length()>0.01f)
        // Far past the wall's edge: it stays on the wall.
        main {val root=scene().get(id)!!.root;repeat(40) {drag.drag(Offset3D(400f,0f,0f),root)}}
        // Round 7: it may have come onto another wall on the way; it is never off the walls.
        assertNotNull("It left the walls",WallMount.seat(walls(),point(id)))
        main {drag.release("WALL_TEST_RELEASE")}
        assertTrue("The overlay stays after release",main {d.highlightedWalls!!.invoke()}.isEmpty())
        val moved=pose(id)
        assertHangs(id)
        await("The slide was not saved") {plain(records().single().transform)==plain(moved) && FileDecorRepository(file).load()!!.records==records()}
        // A plain drag without the host's grab moves nothing: there is no path that takes it off its wall.
        main {val root=scene().get(id)!!.root;drag.start(root);drag.drag(Offset3D(80f,80f,80f),root);drag.release("WALL_TEST_PLAIN")}
        await("A release without a wall changed the pose") {pose(id).position==moved.position}

        // ---- While Ivy is painted it is not a ray target; afterwards it is again.
        // Asked and read in one main-thread step: the host puts the targets back as soon as it sees that no Ivy tool is on.
        assertTrue(main {scene().setPainting(true);id in scene().parkedPlantTargets() && scene().get(id)!!.root.components[InteractableComponent::class.java]==null})
        main {scene().setPainting(false)}
        assertTrue(main {id !in scene().parkedPlantTargets() && scene().get(id)!!.root.components[InteractableComponent::class.java]!=null})

        // ---- Leaving and entering the garden again: it hangs where it was left.
        click("Close")
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && enabled("Enter Garden")}
        enterGarden()
        await("The lantern did not come back") {RoomGardenScene.current?.decorIds()==setOf(id)}
        val back=pose(id).position
        assertTrue("It moved between visits: ${moved.position} -> $back",kotlin.math.abs(back.x-moved.position.x)+kotlin.math.abs(back.y-moved.position.y)+kotlin.math.abs(back.z-moved.position.z)<0.02f)
        assertEquals(0f,WallMount.tilt(pose(id).rotation),1e-4f)

        // ---- Take back: the record is deleted, the lantern is in the Inventory again.
        main {d.tapItem!!.invoke(id)}
        await("Take back button") {selected()?.id==id && enabled("Take back")}
        click("Take back")
        await("Take back did not return the lantern") {d.mode==DecorMode.Idle && records().isEmpty() && scene().decorIds().isEmpty()}
        assertTrue(FileDecorRepository(file).load()!!.records.isEmpty())
        assertEquals(1,DecorRules.available(services.rewards.state.value.seedQuantities,records(),DecorType.MoonbellLantern))
        assertTrue("Its anchor reference is forgotten",services.wallAnchors.load().none {it.decorId==id})
        assertTrue("The lantern was made from its model",(DecorModelDiagnostics.fromModel["MOONBELL_LANTERN"]?.get() ?: 0)>=1);assertEquals(0,DecorModelDiagnostics.modelFailures.get())
        log("done moved=${moved.position} back=$back")
    }

    /** v1.1 final models: both items are made from their packaged model, fitted and checked; root, collider and pose rules are the same. */
    @Test fun suppliedModelsReplaceThePlaceholders() {
        earnEverything()
        fun log(text:String)=android.util.Log.i("MagicGardenDecor","DECOR_MODEL_TEST $text")
        assertNotNull(SpatialAssetCatalog.MoonbellLanternModel);assertNotNull(SpatialAssetCatalog.MushroomClusterModel)
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        enterGarden()
        await("The bar did not appear") {d.barShown && enabled("Inventory")}
        await("The models were not loaded") {main {RoomGardenScene.current?.decorModels?.types}?.containsAll(setOf(SpatialObjectType.MOONBELL_LANTERN,SpatialObjectType.MUSHROOM_CLUSTER))==true}
        await("The emulator room has no wall for this test",90_000) {d.walls!=null && walls().isNotEmpty()}
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
        select("Moonbell Lantern")
        await("The lantern was not hung") {d.mode==DecorMode.Idle && records().size==1 && scene().decorIds().size==1}
        val lantern=records().single().id
        select("Mushroom Cluster")
        await("The mushrooms were not placed") {d.mode==DecorMode.Idle && records().size==2 && scene().decorIds().size==2}
        val mushroom=records().first {it.id!=lantern}.id
        select("Mushroom Cluster")
        await("The second mushrooms were not placed") {d.mode==DecorMode.Idle && records().size==3 && scene().decorIds().size==3}
        val second=records().first {it.id!=lantern && it.id!=mushroom}.id
        assertEquals(1,DecorModelDiagnostics.fromModel["MOONBELL_LANTERN"]?.get());assertEquals(2,DecorModelDiagnostics.fromModel["MUSHROOM_CLUSTER"]?.get())
        assertEquals(0,DecorModelDiagnostics.modelFailures.get())
        assertEquals("Every model was measured in the scene and had the expected bounds",3,DecorModelDiagnostics.boundsChecked.get())
        assertHangs(lantern)
        fun holderOf(item:String,name:String):Entity=nodesOf(item).let {all -> main {all.first {it.getName()==name}}}
        fun check(item:String,holder:String,gone:String,fit:DecorModelFit.Fit) {
            val parts=nodesOf(item)
            assertTrue("$holder is missing",main {parts.any {it.getName()==holder}})
            assertFalse("The placeholder is still there",main {parts.any {it.getName()==gone}})
            assertTrue("Only the root takes a ray",main {parts.all {e -> val c=e.components[CollisionComponent::class.java]!=null;val i=e.components[InteractableComponent::class.java]!=null
                if(e===parts.first()) c && i else !c && !i}})
            // Scale and pivot are on the holder; the measured bounds are the fitted ones.
            val h=holderOf(item,holder)
            val at=main {h.transform().position};val scale=main {h.transform().scaleVector}
            assertEquals(fit.offset.x,at.x,1e-5f);assertEquals(fit.offset.y,at.y,1e-5f);assertEquals(fit.offset.z,at.z,1e-5f)
            assertEquals(fit.scale,scale.x,1e-5f);assertEquals(fit.scale,scale.y,1e-5f);assertEquals(fit.scale,scale.z,1e-5f)
            val b=main {h.getVisualBounds(parts.first(),true,true)}
            log("item=$holder min=${b.min} max=${b.max} expectedMin=${fit.min} expectedMax=${fit.max}")
            assertTrue("$holder bounds $b",DecorModelFit.matches(fit,PotVector(b.min.x,b.min.y,b.min.z),PotVector(b.max.x,b.max.y,b.max.z)))
            // The model's own mesh entities are there and drawn.
            assertTrue("$holder has no mesh",main {parts.any {it!==parts.first() && it.components[com.pico.spatial.core.ecs.ModelComponent::class.java]!=null && it.getName()!="MoonbellGlow" && it.getName()!="MoonbellHalo"}})
        }
        check(lantern,"MoonbellModel","Bell",DecorModelFit.Lantern)
        check(mushroom,"MushroomModel","MossBase",DecorModelFit.Mushroom)
        check(second,"MushroomModel","MossBase",DecorModelFit.Mushroom)
        // The warm glow is on the light bud inside the bell.
        val glow=holderOf(lantern,"MoonbellGlow");val halo=holderOf(lantern,"MoonbellHalo");val bud=DecorModelFit.LanternBud
        val glowAt=main {glow.transform().position}
        assertEquals(bud.x,glowAt.x,1e-5f);assertEquals(bud.y,glowAt.y,1e-5f);assertEquals(bud.z,glowAt.z,1e-5f)
        assertTrue("The glow is on",main {glow.enabled && halo.enabled})
        // Per-entity resources: taking one copy back leaves the other copy and the template whole.
        runBlocking {assertTrue(services.decor.takeBack(mushroom))}
        await("The first mushrooms did not leave") {scene().decorIds().size==2}
        SystemClock.sleep(1_000)
        check(second,"MushroomModel","MossBase",DecorModelFit.Mushroom)
        select("Mushroom Cluster")
        await("The mushrooms were not placed again") {d.mode==DecorMode.Idle && records().size==3 && scene().decorIds().size==3}
        val third=records().first {it.id!=lantern && it.id!=second}.id
        check(third,"MushroomModel","MossBase",DecorModelFit.Mushroom)
        assertEquals(3,DecorModelDiagnostics.fromModel["MUSHROOM_CLUSTER"]?.get());assertEquals(0,DecorModelDiagnostics.modelFailures.get())
        log("done lantern=${pose(lantern).position} boundsChecked=${DecorModelDiagnostics.boundsChecked.get()}")
        runBlocking {for(r in services.decor.state.value.snapshot.records) assertTrue(services.decor.takeBack(r.id))}
    }

    /** A file that is not the expected model (other bounds) is not shown: the item falls back to its placeholder. */
    @Test fun aModelWithOtherBoundsFallsBackToThePlaceholder() {
        earnEverything()
        DecorModels.testOverride=mapOf(SpatialObjectType.MOONBELL_LANTERN to SpatialAssetCatalog.MeadowTufts)
        try {
            context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
            enterGarden()
            await("The bar did not appear") {d.barShown && enabled("Inventory")}
            await("The models were not loaded") {main {RoomGardenScene.current?.decorModels?.types}?.containsAll(setOf(SpatialObjectType.MOONBELL_LANTERN,SpatialObjectType.MUSHROOM_CLUSTER))==true}
            await("The emulator room has no wall for this test",90_000) {d.walls!=null && walls().isNotEmpty()}
            click("Inventory")
            await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true}
            select("Moonbell Lantern")
            await("The lantern was not hung") {d.mode==DecorMode.Idle && records().size==1 && scene().decorIds().size==1}
            val lantern=records().single().id
            val parts=nodesOf(lantern)
            assertTrue("The placeholder was not used",main {listOf("WallMount","Bell","BellRim","MoonbellGlow","MoonbellHalo").all {name -> parts.any {it.getName()==name}}})
            assertFalse(main {parts.any {it.getName()=="MoonbellModel"}})
            assertEquals(1,DecorModelDiagnostics.modelFailures.get());assertEquals(0,DecorModelDiagnostics.boundsChecked.get())
            assertHangs(lantern)
            runBlocking {for(r in services.decor.state.value.snapshot.records) assertTrue(services.decor.takeBack(r.id))}
        } finally {DecorModels.testOverride=emptyMap()}
    }
}
