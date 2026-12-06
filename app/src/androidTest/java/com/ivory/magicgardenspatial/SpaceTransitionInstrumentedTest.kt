package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.container.*
import com.pico.spatial.core.ecs.Entity
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Properties
import kotlinx.coroutines.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace

class SpaceTransitionInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx=inst.targetContext
    private val app get()=ctx.applicationContext as SpatialApplication
    private fun main(f:()->Boolean):Boolean {var b=false;inst.runOnMainSync {b=f()};return b}
    private fun await(label:String,f:()->Boolean) {
        val end=SystemClock.uptimeMillis()+150_000
        while(SystemClock.uptimeMillis()<end) {if(f()) return;SystemClock.sleep(60)}
        fail(label)
    }
    private fun click(label:String) {await("Native action $label") {main {
        fun node(n:SemanticsNode):Boolean {
            val match=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} || label in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()} || (n.config.contains(SemanticsActions.OnClick) && n.config[SemanticsActions.OnClick].label==label)
            if(match && n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled)) return n.config[SemanticsActions.OnClick].action?.invoke()==true
            return n.children.any(::node)
        }
        fun view(v:View):Boolean {
            if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
            return v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))}
        }
        WindowInspector.getGlobalWindowViews().any(::view)
    }}}
    private val types=listOf(SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.MAGIC_TREE)
    private fun effective(root:Entity?):Boolean {
        var node=root ?: return false
        while(true) {if(!node.enabled) return false;node=node.getParent() ?: return true}
    }
    private fun launch() {
        check((ctx.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).filesDir.name.startsWith("ui-qa-"))
        // 2026-12-05: likewise the Inventory card of the first room-garden visit (its own flags, on this isolated
        // profile only); OnboardingGuideInstrumentedTest covers the card.
        (ctx.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.inventoryGuide.update {it.copy(cardSeen=true,inventoryOpened=true)}
        // 5B: these layout/transition checks assume the ordinary collapsed panels. On a fresh isolated profile,
        // end the tour first (guide flags only); OnboardingGuideInstrumentedTest covers the tour itself.
        (ctx.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.onboarding.let { guide ->
            if(guide.state.value?.active==true) kotlinx.coroutines.runBlocking {
                // 5B revision: also mark the To-Do Tree gift as delivered, so the tree these checks use is present.
                guide.update {it.copy(finished=com.ivory.magicgardenspatial.domain.onboarding.OnboardingFinish.Skipped,todoSeedPlanted=true)} }
        }
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!)
    }
    private fun sharedLoadingTextPresent()=main {
        fun node(n:SemanticsNode):Boolean=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text=="Loading tomato clock..."} || n.children.any(::node)
        fun view(v:View):Boolean=(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) || (v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))})
        WindowInspector.getGlobalWindowViews().any(::view)
    }
    private fun readyShared() {
        await("Shared models and UI") {main {
            ctx.getSelfSpaceState()==SpaceState.SHARED_SPACE &&
                types.all {GardenInputDiagnostics.scene?.get()?.plantRoot(it)!=null} &&
                MenuProbe.enabled && TreePanelDiagnostics.sharedVisible
        }}
    }
    private fun full() {
        click("Enter Garden")
        await("Full native ownership, models and anchored UI") {main {
            val owner=SpaceVisualDiagnostics.roots.values.firstOrNull {it.space==VisualSpace.Full && it.lease.role=="RoomGardenSessionRoot"}?.entity?.get()
            val magic=owner?.getChildren()?.firstOrNull {it.getName().startsWith("MagicTree_")}
            val anchor=magic?.getChildren()?.firstOrNull {it.getName()=="MagicTreeAnchor_UI_Anchor"}
            ctx.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1 && RoomGardenScene.livePlants.get()==3 && anchor?.getChildren()?.any {effective(it)}==true
        }}
        assertMode(VisualSpace.Full)
    }
    private fun shared() {
        click("Back to Workspace")
        await("Full owner disposal") {ctx.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomGardenScene.livePlants.get()==0}
        readyShared();assertMode(VisualSpace.Shared)
    }
    private fun assertMode(expected:VisualSpace) {
        await("Exclusive visual ownership $expected") {main {
            app.roomGarden.presentation.state.value.let {if(expected==VisualSpace.Shared) it.shared && !it.full else it.full && !it.shared}
        }}
        inst.runOnMainSync {
            val roots=SpaceVisualDiagnostics.roots.values.filter {it.lease.registered}
            assertEquals("One current owner per role",roots.size,roots.map {it.space to it.lease.role}.distinct().size)
            // 5B revision: the reward popup adds one independent Shared owner (plants, menu, tree UI, DEV, popup).
            assertEquals(5,roots.count {it.space==VisualSpace.Shared})
            for(entry in roots) {
                val root=checkNotNull(entry.entity.get())
                Log.i("MagicGardenQa","SPACE_OWNER_SAMPLE mono=${SystemClock.uptimeMillis()} sdk=${ctx.getSelfSpaceState()} expected=$expected space=${entry.space} root=${root.id} uuid=${root.getUUID()} role=${entry.lease.role} owner=${entry.lease.id} generation=${entry.lease.generation} enabled=${root.enabled} effective=${effective(root)}")
                if(entry.space!=expected) assertFalse("Inactive native root ${entry.lease.role}",effective(root))
            }
            val shared=checkNotNull(GardenInputDiagnostics.scene?.get())
            for(type in types) shared.plantRoot(type)?.let {root ->
                if(expected==VisualSpace.Full) {assertFalse(effective(root));assertNull(shared.resolve(root))}
                else if(type!=SpatialObjectType.TOMATO_CLOCK || com.ivory.magicgardenspatial.ui.garden.PlantAccess.pomodoro(app.productivityRewards.state.value)) {
                    assertTrue("Active $type visible",effective(root));assertNotNull(shared.resolve(root))
                } else assertFalse("Locked Pomodoro remains hidden",effective(root))
            }
        }
    }
    /**
     * Headset QA round 2. P0-A: in Plant/Erase mode the core plants are not ray targets, and they are again
     * afterwards. P1-C: the drag highlight shows every support plane and has no collider of its own.
     * Emulator evidence only; the controller ray itself is a headset check.
     */
    @Test fun paintingParksPlantRayTargetsAndDragHighlightShowsSupports() {
        launch();readyShared();full()
        fun scene()=checkNotNull(RoomGardenScene.current)
        fun ivy()=checkNotNull(com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.current)
        fun targets()=scene().plantRayTargets()
        await("Plants are ray targets before painting") {main {targets().let {it.size==3 && it.values.all {v->v.first && v.second}}}}
        await("Erase mode entered") {main {ivy().enterErase();ivy().editing}}
        await("Plants are not ray targets while painting") {main {
            Log.i("MagicGardenQa","QA2_PLANT_TARGETS painting=true targets=${targets()} parked=${scene().parkedPlantTargets().size}")
            targets().values.none {it.first || it.second} && scene().parkedPlantTargets().size==3
        }}
        inst.runOnMainSync {
            // The models stay where they were and stay visible.
            for(type in types) assertTrue("$type visible",effective(scene().plant(type)?.root))
            ivy().exit()
        }
        await("Plants are ray targets again") {main {
            Log.i("MagicGardenQa","QA2_PLANT_TARGETS painting=false targets=${targets()} parked=${scene().parkedPlantTargets().size}")
            targets().values.all {it.first && it.second} && scene().parkedPlantTargets().isEmpty()
        }}
        inst.runOnMainSync {for(type in types) assertNotNull("$type resolves for tap and drag",scene().resolve(scene().plant(type)?.root))}
        val planes=ivy().planeSession()
        await("Support planes") {main {planes.supportGeometry().isNotEmpty()}}
        inst.runOnMainSync {
            val supports=planes.supportGeometry().map {it.id}.toSet()
            planes.highlightSupports(true)
            Log.i("MagicGardenQa","QA2_SUPPORT_HIGHLIGHT supports=${supports.size} shown=${planes.highlightedSupports().size}")
            assertEquals(supports,planes.highlightedSupports())
        }
        await("Highlight does not take the ray") {main {targets().values.all {it.first}}}
        inst.runOnMainSync {planes.highlightSupports(false);assertTrue(planes.highlightedSupports().isEmpty())}
        shared()
    }
    @Test fun completedImportsHaveExclusiveNativeModeOwnership() {
        launch()
        await("Shared plants") {main {types.all {GardenInputDiagnostics.scene?.get()?.plantRoot(it)!=null}}}
        click("Enter Garden")
        await("Full plants") {ctx.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.livePlants.get()==3}
        inst.runOnMainSync {
            val shared=checkNotNull(GardenInputDiagnostics.scene?.get())
            for(type in types) {
                val root=checkNotNull(shared.plantRoot(type))
                Log.i("MagicGardenQa","SPACE_BASELINE mono=${SystemClock.uptimeMillis()} sdk=${ctx.getSelfSpaceState()} type=$type root=${root.id} uuid=${root.getUUID()} parent=${root.getParent()?.id} enabled=${root.enabled} effective=${effective(root)} resolves=${shared.resolve(root)!=null}")
                assertFalse("Inactive Shared plant must reject input: $type",shared.resolve(root)!=null)
                assertFalse("Inactive Shared visual must be explicitly hidden: $type",effective(root))
            }
        }
    }
    @Test fun restoredRetainedWindowCannotRenderSharedObjectsInFull()=kotlinx.coroutines.runBlocking {
        launch()
        await("Shared plants") {main {types.all {GardenInputDiagnostics.scene?.get()?.plantRoot(it)!=null}}}
        click("Enter Garden")
        await("Full plants") {ctx.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.livePlants.get()==3}
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {checkNotNull(SpaceVisualDiagnostics.restoreWorkspace).invoke()}
        SystemClock.sleep(1000)
        inst.runOnMainSync {
            assertEquals(SpaceState.FULL_SPACE,ctx.getSelfSpaceState())
            val shared=checkNotNull(GardenInputDiagnostics.scene?.get())
            val root=checkNotNull(shared.plantRoot(SpatialObjectType.TODO_TREE))
            Log.i("MagicGardenQa","SPACE_RESTORE_IN_FULL mono=${SystemClock.uptimeMillis()} root=${root.id} uuid=${root.getUUID()} parent=${root.getParent()?.id} enabled=${root.enabled} effective=${effective(root)} resolves=${shared.resolve(root)!=null}")
            assertFalse("Retained-window restore must not render Shared plants in Full",effective(root))
            assertNull("Inactive Shared input",shared.resolve(root))
        }
        Unit
    }
    @Test fun delayedTodoCallbackCannotResurrectAfterEarlyRoundTrip()=delayed("TODO_TREE")
    @Test fun delayedMagicTreeCallbackCannotResurrectAfterEarlyRoundTrip()=delayed("MAGIC_TREE")
    @Test fun delayedPomodoroCallbackCannotResurrectAfterEarlyRoundTrip()=delayed("TOMATO_CLOCK")
    private fun delayed(target:String)=runBlocking {
        val prepared=CompletableDeferred<Entity>();val release=CompletableDeferred<Unit>();var held=false
        inst.runOnMainSync {
            SpaceVisualDiagnostics.beforeSharedAdmission={type,root ->
                if(type==target && !held) {
                    held=true;prepared.complete(root)
                    Log.i("MagicGardenQa","SPACE_IMPORT_DELAY type=$type entity=${root.id} uuid=${root.getUUID()} parent=${root.getParent()?.id}")
                    withContext(NonCancellable) {release.await()}
                    Log.i("MagicGardenQa","SPACE_IMPORT_CALLBACK_RELEASED type=$type")
                }
            }
        }
        try {
            launch();await("Prepared delayed $target") {prepared.isCompleted}
            val candidate=prepared.await();var oldUuid=""
            inst.runOnMainSync {oldUuid=candidate.getUUID().toString();assertNull(candidate.getParent());assertFalse(candidate.enabled)}
            click("Enter Garden")
            await("Full before Shared callback completes") {main {ctx.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1}}
            assertMode(VisualSpace.Full)
            inst.runOnMainSync {assertNull(candidate.getParent());assertFalse(effective(candidate))}
            withContext(Dispatchers.Main) {checkNotNull(SpaceVisualDiagnostics.restoreWorkspace).invoke()}
            await("Shared loading overlay hidden in Full") {!sharedLoadingTextPresent()}
            assertMode(VisualSpace.Full)
            click("Back to Workspace")
            await("Early Full disposal") {ctx.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0}
            release.complete(Unit);readyShared();assertMode(VisualSpace.Shared)
            inst.runOnMainSync {
                val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
                val type=when(target) {"MAGIC_TREE"->SpatialObjectType.MAGIC_TREE;"TODO_TREE"->SpatialObjectType.TODO_TREE;else->SpatialObjectType.TOMATO_CLOCK}
                assertNotEquals("Cancelled generation must be discarded",oldUuid,scene.plantRoot(type)?.getUUID().toString())
            }
            full();shared()
            Log.i("MagicGardenQa","SPACE_DELAY_PASS type=$target stale=$oldUuid pid=${android.os.Process.myPid()}")
        } finally {release.complete(Unit);inst.runOnMainSync {SpaceVisualDiagnostics.beforeSharedAdmission=null}}
        Unit
    }
    private fun placementValues():Map<String,Map<String,String>> {
        val names=listOf("garden-layout-v1.properties","todo-tree-v1.properties","tomato-clock-v1.properties","room-garden-layout-v1.properties",
            "main-hud-layout-v1.properties","tree-ui-layout-v1.properties","room-menu-ui-layout-v1.properties","room-tree-ui-layout-v1.properties")
        return names.associateWith {name ->
            val file=File(app.filesDir,name)
            if(!file.exists()) emptyMap() else Properties().also {p->file.inputStream().use {p.load(it)}}.entries.associate {it.key.toString() to it.value.toString()}
        }
    }
    @Test fun repeatedTransitionsAndProcessRestartPreserveOwnershipAndState()=runBlocking {
        val phase=InstrumentationRegistry.getArguments().getString("spacePhase")!!.toInt()
        // MVP B1 rule: a plant without a surface receipt is set on a detected surface once, on a garden entry with planes.
        // This probe checks that navigation alone moves nothing, so its clone starts with every plant already settled.
        if(phase==1) assertTrue(app.developerProfiles.services.value.fullSurface.settle(SpatialObjectType.values().filter {it.name in setOf("MAGIC_TREE","TODO_TREE","TOMATO_CLOCK")}.toSet()))
        launch();readyShared();assertMode(VisualSpace.Shared)
        val placements=placementValues()
        val progression=File(app.filesDir,"progression-v1.bin").readBytes()
        val ivyFile=File(app.filesDir,"ivy-strokes-v1.bin")
        val ivy=ivyFile.takeIf {it.exists()}?.readBytes()
        val rewards=app.productivityRewards
        val marker=File(app.filesDir,"space-progression-check.bin")
        if(phase==1) marker.writeBytes(progression) else assertArrayEquals(marker.readBytes(),progression)
        repeat(3) {iteration ->
            full()
            if(iteration==1) {
                withContext(Dispatchers.Main) {checkNotNull(SpaceVisualDiagnostics.restoreWorkspace).invoke()}
                SystemClock.sleep(500);assertMode(VisualSpace.Full)
            }
            shared()
        }
        if(phase%2==1) full() // Kill/restart probes cover a process last showing each mode.
        app.developerProfiles.services.value.ivy.flush()
        assertSame("Navigation must not replace reward owner",rewards,app.productivityRewards)
        assertArrayEquals(progression,File(app.filesDir,"progression-v1.bin").readBytes())
        if(ivy!=null) assertArrayEquals(ivy,ivyFile.readBytes()) else assertFalse(ivyFile.exists())
        assertEquals("All saved transforms/identities preserved",placements,placementValues())
        Log.i("MagicGardenQa","SPACE_RESTART_PROBE_PASS phase=$phase pid=${android.os.Process.myPid()} sdk=${ctx.getSelfSpaceState()} cycles=3 ivyBytesUnchanged=true progressionBytesUnchanged=true placementsUnchanged=true")
        Unit
    }

    @Test fun magicTreeAnchorsFollowMovementAndRestoreAcrossProcessRestart()=runBlocking {
        val resume=InstrumentationRegistry.getArguments().getString("magicPhase")=="resume"
        // MVP B1 rule (newer than this probe): unsettled plants are set on a surface once on a garden entry. The probe
        // checks that nothing else moves, so its clone starts with every plant settled.
        if(!resume) assertTrue(app.developerProfiles.services.value.fullSurface.settle(SpatialObjectType.values().filter {it.name in setOf("MAGIC_TREE","TODO_TREE","TOMATO_CLOCK")}.toSet()))
        launch();readyShared();assertMode(VisualSpace.Shared)
        val rewardOwner=app.productivityRewards
        if(InstrumentationRegistry.getArguments().getString("magicCapture")=="true") {
            Log.i("MagicGardenQa","MAGIC_TREE_CAPTURE_SHARED");delay(20_000)
        }
        val oldFiles=placementValues()
        val rewardBytes=File(app.filesDir,"progression-v1.bin").readBytes()
        val ivyFile=File(app.filesDir,"ivy-strokes-v1.bin");val ivyBytes=ivyFile.takeIf {it.exists()}?.readBytes()
        fun inspect(root:Entity,height:Float):Entity {
            fun descendants(e:Entity):List<Entity> = listOf(e)+e.getChildren().flatMap(::descendants)
            val all=descendants(root)
            assertEquals(4,all.count {it.getName().startsWith("MagicTreeAnchor_")})
            val anchor=all.single {it.getName()=="MagicTreeAnchor_UI_Anchor"}
            val panel=anchor.getChildren().single {it.enabled && !it.getName().contains("PanelBar")} // the drag bar (v1.1) is a sibling
            assertTrue(effective(panel))
            val body=all.single {it.getName()=="MagicTree_Body"}
            assertEquals(height,body.getVisualBounds(root,true,true).size.y,0.002f)
            val materials=all.mapNotNull {it.components[com.pico.spatial.core.ecs.ModelComponent::class.java]}
            assertTrue("Imported body keeps populated material slots",materials.isNotEmpty() && materials.all {it.materials.size>0})
            val ring=all.single {it.getName()=="MagicTreeAnchor_Rune_Ring_Center"}.transform().quaternion
            assertEquals(-0.122929536f,ring.x,0.0001f)
            assertEquals(0.98807424f,ring.w,0.0001f)
            assertEquals(root,anchor.getParent())
            return panel
        }
        val marker=File(app.filesDir,"magic-tree-checkpoint.txt")
        val sharedBefore=app.magicTreeShared.state.value.transform
        if(resume) assertEquals(marker.readLines()[0],sharedBefore.toString())
        inst.runOnMainSync {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            val root=checkNotNull(scene.plantRoot(SpatialObjectType.MAGIC_TREE))
            val panel=inspect(root,com.ivory.magicgardenspatial.domain.model.MagicTreeModel.SharedHeight)
            if(!resume) {
                val parent=checkNotNull(root.getParent())
                val before=panel.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,parent)
                val drag=PotDragHandler(scene,select={},changed={app.magicTreeShared.enqueue(it.transform)})
                drag.start(root);drag.drag(com.pico.spatial.ui.geometry.Offset3D(20f,0f,0f),root);drag.release("MAGIC_QA_RELEASE")
                val after=panel.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,parent)
                assertTrue("Native model drag moves attached panel",kotlin.math.abs(after.x-before.x)>0.0001f)
            }
        }
        app.magicTreeShared.flush()
        full()
        if(InstrumentationRegistry.getArguments().getString("magicCapture")=="true") {
            delay(1000);Log.i("MagicGardenQa","MAGIC_TREE_CAPTURE_FULL");delay(20_000)
        }
        inst.runOnMainSync {
            val owner=checkNotNull(SpaceVisualDiagnostics.roots.values.single {it.space==VisualSpace.Full && it.lease.role=="RoomGardenSessionRoot"}.entity.get())
            val trees=owner.getChildren().filter {it.getName().startsWith("MagicTree_")}
            assertEquals("One Full Magic Tree",1,trees.size)
            val root=trees.single();val panel=inspect(root,com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullHeight)
            assertNotEquals(app.magicTreeShared.state.value.transform,app.magicTreeFull.state.value.transform)
            if(!resume) {
                val before=panel.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,owner)
                val t=root.transform();val p=t.position;t.setPosition(p+com.pico.spatial.core.math.Vector3(.03f,0f,0f))
                panel.transform().setPosition(panel.transform().position)
                val after=panel.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,owner)
                assertEquals(.03f,after.x-before.x,.001f)
                val position=root.transform().position
                app.magicTreeFull.enqueue(checkNotNull(app.magicTreeFull.state.value.transform).copy(
                    position=com.ivory.magicgardenspatial.domain.model.PotVector(position.x,position.y,position.z)))
            }
        }
        app.magicTreeFull.flush()
        if(resume) assertEquals(marker.readLines()[1],app.magicTreeFull.state.value.transform.toString())
        else marker.writeText("${app.magicTreeShared.state.value.transform}\n${app.magicTreeFull.state.value.transform}")
        shared();full();shared()
        assertSame(rewardOwner,app.productivityRewards)
        assertArrayEquals(rewardBytes,File(app.filesDir,"progression-v1.bin").readBytes())
        if(ivyBytes!=null) assertArrayEquals(ivyBytes,ivyFile.readBytes())
        assertEquals(oldFiles,placementValues())
        Log.i("MagicGardenQa","MAGIC_TREE_RESTART_PASS resume=$resume pid=${android.os.Process.myPid()} shared=${app.magicTreeShared.state.value.transform} full=${app.magicTreeFull.state.value.transform}")
        Unit
    }

    private fun hasPolishLabel(label:String)=main {
        fun node(n:SemanticsNode):Boolean {
            val matches=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} ||
                label in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()} ||
                (n.config.contains(SemanticsActions.OnClick) && n.config[SemanticsActions.OnClick].label==label)
            return matches || n.children.any(::node)
        }
        fun view(v:View):Boolean=(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) ||
            (v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))})
        WindowInspector.getGlobalWindowViews().any(::view)
    }
    private fun polishLabels(vararg labels:String) {await("Visible plant labels ${labels.toList()}") {labels.all(::hasPolishLabel)}}
    private fun polishAbsent(vararg labels:String) {await("Inactive plant content ${labels.toList()}") {labels.none(::hasPolishLabel)}}
    @Test fun magicTreePolishDefaultsCollapsedAndAllThreePlantsToggleIndependently()=runBlocking {
        if(!com.ivory.magicgardenspatial.ui.garden.PlantAccess.pomodoro(app.productivityRewards.state.value)) {
            app.todoTasks.initialize()
            val task=(app.todoTasks.create("Isolated polish unlock") as com.ivory.magicgardenspatial.domain.todo.TaskResult.Success).task!!
            app.todoTasks.toggleCompletion(task.id)
            app.productivityRewards.claimReward(com.ivory.magicgardenspatial.domain.progression.FixedTutorial.Pomodoro.id)
        }
        launch();readyShared();assertMode(VisualSpace.Shared)
        inst.runOnMainSync {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            val tree=checkNotNull(scene.get(com.ivory.magicgardenspatial.domain.model.MagicTreeModel.SharedId))
            assertTrue("Magic Tree is admitted by the real tap target filter",scene.diagnoseTarget(tree.root,"tap"))
            val bounds=tree.visualBounds(tree.root)
            assertEquals(1.05f,bounds.size.y,.002f)
            assertEquals("Larger body and expanded UI fit current volume",com.pico.spatial.core.math.Vector3.ZERO,
                scene.constrain(tree,com.pico.spatial.core.math.Vector3.ZERO))
            scene.dispatchPlantPress();scene.dispatchPlantTap(tree.root)
        }
        polishLabels("Collapse Magic Tree","Open To-Do Tree","Open Pomodoro")
        polishAbsent("Magic Tree compact nourishment")
        inst.runOnMainSync {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            scene.dispatchPlantPress();scene.dispatchPlantTap(scene.plantRoot(SpatialObjectType.MAGIC_TREE))
        }
        fun cycle() {
            polishLabels("Magic Tree compact nourishment","Open To-Do Tree","Open Pomodoro")
            polishAbsent("Collapse Magic Tree","Claim Seed")
            click("Open Pomodoro")
            polishLabels("Collapse","Open To-Do Tree","Magic Tree compact nourishment")
            click("Open To-Do Tree")
            polishLabels("Collapse","Collapse To-Do Tree","Magic Tree compact nourishment")
            click("Magic Tree compact nourishment")
            polishLabels("Collapse","Collapse To-Do Tree","Collapse Magic Tree")
            polishAbsent("Magic Tree compact nourishment","Open To-Do Tree","Open Pomodoro")
            click("Collapse Magic Tree")
            polishLabels("Magic Tree compact nourishment","Collapse","Collapse To-Do Tree")
            click("Collapse To-Do Tree")
            polishLabels("Open To-Do Tree","Collapse","Magic Tree compact nourishment")
            click("Collapse")
            polishLabels("Open Pomodoro","Open To-Do Tree","Magic Tree compact nourishment")
        }
        cycle();full();cycle();shared();assertMode(VisualSpace.Shared)
        Log.i("MagicGardenQa","MAGIC_POLISH_INDEPENDENCE_PASS shared=true full=true height=1.05 savedPosesPreserved=true")
        Unit
    }
    @Test fun magicTreePolishReadyDotIsCompactOnlyAndClaimUsesExistingTutorial()=runBlocking {
        launch();readyShared()
        polishLabels("Magic Tree compact nourishment");polishAbsent("Seed ready notification","Claim Seed")
        app.todoTasks.initialize()
        val task=(app.todoTasks.create("Isolated polish ready dot") as com.ivory.magicgardenspatial.domain.todo.TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(task.id)
        polishLabels("Seed ready notification");polishAbsent("Claim Seed")
        click("Magic Tree compact nourishment")
        polishLabels("Seed Ready","Claim Seed","Collapse Magic Tree");polishAbsent("Seed ready notification")
        click("Collapse Magic Tree");polishLabels("Seed ready notification")
        click("Magic Tree compact nourishment");click("Claim Seed")
        polishLabels("0/2");polishAbsent("Seed ready notification")
        // 5B revision: the unlocked plant appears only after the reward popup is confirmed.
        polishAbsent("Open Pomodoro");click("Confirm reward")
        click("Collapse Magic Tree");polishLabels("Magic Tree compact nourishment","Open Pomodoro")
        polishAbsent("Seed ready notification","Claim Seed")
        assertEquals(com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.AlreadyClaimed,
            app.productivityRewards.claimReward(com.ivory.magicgardenspatial.domain.progression.FixedTutorial.Pomodoro.id))
        Log.i("MagicGardenQa","MAGIC_POLISH_NOTIFICATION_PASS existingClaimOwner=true")
        Unit
    }

    @Test fun inspectMagicTreeCollisionCoverageBeforeRepair() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("captureOldProxy")=="true")
        launch();readyShared()
        inst.runOnMainSync {
            val owner=checkNotNull(GardenInputDiagnostics.scene?.get())
            val root=checkNotNull(owner.plantRoot(SpatialObjectType.MAGIC_TREE))
            var importedColliders=0;var importedInteractables=0
            fun visit(e:Entity) {
                if(e!==root && e.getName()!="MagicTreeAnchor_UI_Anchor") {
                    if(e.components[com.pico.spatial.core.ecs.CollisionComponent::class.java]!=null) importedColliders++
                    if(e.components[com.pico.spatial.core.ecs.InteractableComponent::class.java]!=null) importedInteractables++
                }
                e.getChildren().filterNot {it.getName().startsWith("MagicTreeAnchor_")}.forEach(::visit)
            }
            visit(root)
            val b=root.getVisualBounds(root,true,true)
            Log.i("MagicGardenQa","MAGIC_COLLISION_BEFORE root=${root.id} body=$b proxySize=0.7502x0.987x0.4163 importedColliders=$importedColliders importedInteractables=$importedInteractables")
            for((x,y) in listOf(.25f to .35f,-.25f to .35f,-.045f to -.228f,0f to -.425f)) {
                val hits=checkNotNull(root.scene).rayCast(com.pico.spatial.core.math.Vector3(x,y,.9f),com.pico.spatial.core.math.Vector3(0f,0f,-1f),1.8f,
                    com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,com.pico.spatial.core.ecs.simulation.CollisionGroup(),root).results
                Log.i("MagicGardenQa","MAGIC_COLLISION_RAY_BEFORE x=$x y=$y hits=${hits.map {it.entity.getName()+":"+it.entity.id+":"+it.distance}}")
                if(x==.25f && y==.35f) assertTrue("Old canopy-sized app proxy is hit",hits.any {it.entity==root})
            }
        }
    }

    private fun rowRoots(full:Boolean):Pair<Entity,Map<SpatialObjectType,Entity>> {
        if(!full) {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            val roots=types.associateWith {checkNotNull(scene.plantRoot(it))}
            return checkNotNull(roots.values.first().getParent()) to roots
        }
        val owner=checkNotNull(SpaceVisualDiagnostics.roots.values.single {it.space==VisualSpace.Full && it.lease.role=="RoomGardenSessionRoot"}.entity.get())
        return owner to types.associateWith {type ->
            val prefix=when(type) {SpatialObjectType.MAGIC_TREE->"MagicTree_";SpatialObjectType.TODO_TREE->"TodoTree_";else->"TomatoClock_"}
            owner.getChildren().single {it.getName().startsWith(prefix)}
        }
    }
    private fun lowerCanopyPanel(expanded:Boolean,full:Boolean) {
        inst.runOnMainSync {
            val (_,roots)=rowRoots(full);val root=checkNotNull(roots[SpatialObjectType.MAGIC_TREE])
            val anchor=root.getChildren().single {it.getName()=="MagicTreeAnchor_UI_Anchor"}
            val panel=anchor.getChildren().single {it.enabled && !it.getName().contains("PanelBar")} // the drag bar (v1.1) is a sibling
            val center=panel.convertPositionTo(Vector3.ZERO,root)
            val profile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(expanded)
            val hollow=root.getChildren().single {it.getName()=="MagicTreeAnchor_Hollow_Center"}.convertPositionTo(Vector3.ZERO,root)
            assertEquals(com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.centerY(.525f,profile),center.y,.002f)
            assertTrue(center.y+profile.heightMeters/2<=.527f)
            assertTrue("Hollow remains clear",center.y-profile.heightMeters/2>hollow.y+.10f)
            Log.i("MagicGardenQa","MAGIC_UI_OFFSET_AFTER full=$full expanded=$expanded center=$center height=${profile.heightMeters} hollow=$hollow")
        }
    }
    private fun checkRowAndRays(full:Boolean) {
        // MVP B2: Full Space plants are set once on a detected support plane in front of the player.
        val marker=app.developerProfiles.services.value.fullSurface // The app-owned instance; a second one would cache its first read.
        if(full) await("Full plants not set on a surface") {marker.unsettled().isEmpty()}
        var support=0f
        inst.runOnMainSync {
            val (owner,roots)=rowRoots(full)
            if(full) support=roots.getValue(SpatialObjectType.MAGIC_TREE).getVisualBounds(owner,true,true).min.y
            for((type,root) in roots) {
                val b=root.getVisualBounds(owner,true,true)
                val expected=CorePlantArrangement.pose(type,full)
                val position=root.transform().position
                if(full) {
                    assertEquals(CorePlantArrangement.fullLateral(type),position.x,.16f)
                    assertTrue("In front of the player: $position",position.z<-.4f && position.z>-2.4f)
                    assertEquals("All three rest on the same detected floor",support,b.min.y,.02f)
                } else {
                    assertEquals(expected.position.x,position.x,.001f);assertEquals(expected.position.y,position.y,.001f);assertEquals(expected.position.z,position.z,.001f)
                    assertEquals(CorePlantArrangement.SharedSupport,b.min.y,.002f)
                }
                assertEquals(0f,root.transform().quaternion.y,.001f);assertEquals(1f,root.transform().quaternion.w,.001f)
                assertTrue(effective(root))
                Log.i("MagicGardenQa","PLANT_ROW_AFTER full=$full type=$type root=${root.id} bounds=$b pose=$position baseY=${b.min.y}")
                if(type!=SpatialObjectType.MAGIC_TREE) {
                    val hits=checkNotNull(owner.scene).rayCast(Vector3(position.x,position.y,if(full) .2f else .9f),Vector3(0f,0f,-1f),4f,
                        com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
                    Log.i("MagicGardenQa","NEARBY_PLANT_RAY full=$full type=$type hits=${hits.map {it.entity.getName()+":"+it.distance}}")
                    // 2026-12-04: a decoration the player has put in front of a plant is not a neighbour of the row. Whether it
                    // is in the scene when this ray is cast depends on when the decorations finish loading (seen both ways).
                    val decor=listOf("MushroomCluster_","GrassPatch_","Meadow_","MoonbellLantern_","MagicDoor_")
                    assertEquals("Neighbor gets its own nearest hit",root,hits.filter {h -> decor.none {h.entity.getName().startsWith(it)}}.minByOrNull {it.distance}?.entity)
                }
            }
            val magic=checkNotNull(roots[SpatialObjectType.MAGIC_TREE])
            val base=magic.getChildren().single {it.getName()=="MagicTreeAnchor_Tree_Base_Center"}.convertPositionTo(Vector3.ZERO,owner)
            assertEquals(if(full) support else CorePlantArrangement.SharedSupport,base.y,if(full) .02f else .002f)
            for((x,y) in listOf(.25f to .35f,-.25f to .35f,-.045f to -.228f,0f to -.425f)) {
                val hits=checkNotNull(magic.scene).rayCast(Vector3(x,y,.9f),Vector3(0f,0f,-1f),1.8f,
                    com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,com.pico.spatial.core.ecs.simulation.CollisionGroup(),magic).results
                Log.i("MagicGardenQa","MAGIC_COLLISION_RAY_AFTER full=$full x=$x y=$y hits=${hits.map {it.entity.getName()+":"+it.entity.id+":"+it.distance}}")
                if(y>.3f) assertFalse("Decorative canopy is not a hit target",hits.any {it.entity==magic})
                else assertTrue("Trunk/hollow stays tappable and grabbable",hits.any {it.entity==magic})
            }
        }
    }
    private fun overlappingUiProbe(full:Boolean,canopy:Boolean) {
        var probe:Entity?=null;var magic:Entity?=null
        val point=if(canopy) Vector3(.25f,.35f,-.08f) else Vector3(-.045f,-.228f,.30f)
        val x=point.x;val y=point.y
        try {
            inst.runOnMainSync {
                val (owner,roots)=rowRoots(full);magic=checkNotNull(roots[SpatialObjectType.MAGIC_TREE])
                probe=Entity().apply {
                    setName("IsolatedNearbyUiRayProbe");owner.addChild(this)
                    transform().setPosition(checkNotNull(magic).convertPositionTo(point,owner))
                    components.set(com.pico.spatial.core.ecs.CollisionComponent(collisionShape=listOf(com.pico.spatial.core.ecs.resource.ShapeResource.createBox(Vector3(.04f,.04f,.01f))),physicsMaterial=com.pico.spatial.core.ecs.resource.PhysicsMaterialResource()))
                    components.set(com.pico.spatial.core.ecs.InteractableComponent())
                }
                if(!full) assertNull(GardenInputDiagnostics.scene?.get()?.resolve(probe))
            }
            await("Native overlapping UI probe registered") {main {
                checkNotNull(magic?.scene).rayCast(Vector3(x,y,.9f),Vector3(0f,0f,-1f),1.8f,
                    com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,com.pico.spatial.core.ecs.simulation.CollisionGroup(),magic).results.any {it.entity==probe}
            }}
            inst.runOnMainSync {
                val hits=checkNotNull(magic?.scene).rayCast(Vector3(x,y,.9f),Vector3(0f,0f,-1f),1.8f,
                    com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,com.pico.spatial.core.ecs.simulation.CollisionGroup(),magic).results
                assertEquals("UI wins without raycast routing overrides",probe,hits.minByOrNull {it.distance}?.entity)
                Log.i("MagicGardenQa","OVERLAPPING_UI_RAY_AFTER full=$full canopy=$canopy hits=${hits.map {it.entity.getName()+":"+it.distance}}")
            }
        } finally {inst.runOnMainSync {probe?.destroy()}}
    }
    @Test fun calibratedRowLowerUiAndCompactCollisionWorkInBothSpaces()=runBlocking {
        if(!com.ivory.magicgardenspatial.ui.garden.PlantAccess.pomodoro(app.productivityRewards.state.value)) {
            app.todoTasks.initialize();val task=(app.todoTasks.create("Isolated layout unlock") as com.ivory.magicgardenspatial.domain.todo.TaskResult.Success).task!!
            app.todoTasks.toggleCompletion(task.id);app.productivityRewards.claimReward(com.ivory.magicgardenspatial.domain.progression.FixedTutorial.Pomodoro.id)
        }
        assertTrue(app.plantPlacements().directory.canonicalPath.startsWith(app.developerProfiles.services.value.directory.canonicalPath+"/"))
        launch();readyShared();checkRowAndRays(false);lowerCanopyPanel(false,false)
        click("Magic Tree compact nourishment");polishLabels("Collapse Magic Tree");lowerCanopyPanel(true,false)
        click("Collapse Magic Tree");overlappingUiProbe(false,true);overlappingUiProbe(false,false)
        inst.runOnMainSync {
            // v1.1: the menu's grab region is the system button's native tap and grab target.
            assertTrue(checkNotNull(MenuProbe.entry).native())
        }
        full();checkRowAndRays(true);lowerCanopyPanel(false,true)
        click("Magic Tree compact nourishment");polishLabels("Collapse Magic Tree");lowerCanopyPanel(true,true)
        click("Collapse Magic Tree");overlappingUiProbe(true,true);overlappingUiProbe(true,false)
        shared();assertMode(VisualSpace.Shared)
        Log.i("MagicGardenQa","CALIBRATED_LAYOUT_COLLISION_PASS pid=${android.os.Process.myPid()}")
        Unit
    }
    @Test fun freshPlayerDefaultsAreBaseAlignedInBothSpaces()=runBlocking {
        assertEquals(app.filesDir,app.plantPlacements().directory)
        app.todoTasks.initialize()
        val task=(app.todoTasks.create("Isolated first-use layout unlock") as com.ivory.magicgardenspatial.domain.todo.TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(task.id);app.productivityRewards.claimReward(com.ivory.magicgardenspatial.domain.progression.FixedTutorial.Pomodoro.id)
        launch();readyShared();checkRowAndRays(false);lowerCanopyPanel(false,false)
        full();checkRowAndRays(true);lowerCanopyPanel(false,true);shared()
        Log.i("MagicGardenQa","FRESH_PLAYER_DEFAULT_LAYOUT_PASS")
        Unit
    }
    @Test fun calibratedUserMovesSurviveOneTimeRecalibrationAndProcessRestart()=runBlocking {
        val phase=InstrumentationRegistry.getArguments().getString("placementPhase") ?: "move"
        // MVP B1 rule: a real release marks the plant as placed by the player, so the one-time surface placement never
        // moves it again. This probe moves plants by writing the store directly, so it records that receipt itself.
        if(phase=="move") assertTrue(app.developerProfiles.services.value.fullSurface.settle(SpatialObjectType.values().filter {it.name in setOf("MAGIC_TREE","TODO_TREE","TOMATO_CLOCK")}.toSet()))
        launch();readyShared()
        val id=app.developerProfiles.services.value.id
        assertFalse(com.ivory.magicgardenspatial.data.developer.QaPlantPlacement.recalibrate(app.filesDir,id,true).applied)
        val marker=File(app.filesDir,"placement-move-check.txt")
        if(phase=="move") {
            inst.runOnMainSync {
                val scene=checkNotNull(GardenInputDiagnostics.scene?.get());val root=checkNotNull(scene.plantRoot(SpatialObjectType.MAGIC_TREE))
                val handler=PotDragHandler(scene,select={},changed={app.magicTreeShared.enqueue(it.transform)})
                handler.start(root);handler.drag(com.pico.spatial.ui.geometry.Offset3D(20f,0f,0f),root);handler.release("QA_TRUNK_GRAB_END")
            }
            app.magicTreeShared.flush()
        } else assertEquals(marker.readLines()[0],app.magicTreeShared.state.value.transform.toString())
        full()
        if(phase=="move") {
            inst.runOnMainSync {
                val root=checkNotNull(rowRoots(true).second[SpatialObjectType.MAGIC_TREE]);val t=root.transform()
                t.setPosition(t.position+Vector3(.01f,0f,0f))
                val p=t.position;app.magicTreeFull.enqueue(checkNotNull(app.magicTreeFull.state.value.transform).copy(position=PotVector(p.x,p.y,p.z)))
            }
            app.magicTreeFull.flush();marker.writeText("${app.magicTreeShared.state.value.transform}\n${app.magicTreeFull.state.value.transform}")
        } else assertEquals(marker.readLines()[1],app.magicTreeFull.state.value.transform.toString())
        assertFalse(com.ivory.magicgardenspatial.data.developer.QaPlantPlacement.recalibrate(app.filesDir,id,true).applied)
        shared();full();shared()
        Log.i("MagicGardenQa","CALIBRATED_MOVE_RESTART_PASS phase=$phase pid=${android.os.Process.myPid()} shared=${app.magicTreeShared.state.value.transform} full=${app.magicTreeFull.state.value.transform}")
        Unit
    }
    @Test fun protectedPlayerSavedPosesOverrideNewDefaults() {
        assertFalse(app.developerProfiles.services.value.isTest)
        assertEquals(app.filesDir,app.plantPlacements().directory)
        launch();readyShared()
        fun check(full:Boolean) {inst.runOnMainSync {
            val (_,roots)=rowRoots(full)
            val names=if(full) listOf("room-garden-layout-v1.properties","magic-tree-full-v1.properties") else listOf("todo-tree-v1.properties","tomato-clock-v1.properties","magic-tree-shared-v1.properties")
            val records=names.flatMap {com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(File(app.filesDir,it)).load()!!}
            for((type,root) in roots) {
                val record=if(type==SpatialObjectType.MAGIC_TREE) records.single {it.id==if(full) MagicTreeModel.FullId else MagicTreeModel.SharedId}
                    else if(full) records.single {it.id==if(type==SpatialObjectType.TODO_TREE) RoomGardenLayout.TreeId else RoomGardenLayout.ClockId}
                    else records.single {it.id!=MagicTreeModel.SharedId && root.getName().endsWith(it.id.replace('-','_'))}
                val position=root.transform().position
                assertEquals(record.transform.position.x,position.x,.001f);assertEquals(record.transform.position.y,position.y,.001f);assertEquals(record.transform.position.z,position.z,.001f)
            }
        }}
        check(false);full();check(true);shared()
        Log.i("MagicGardenQa","PROTECTED_PLAYER_POSE_PRECEDENCE_PASS")
    }
    @Test fun qaOverlayReturnToPlayerUsesOriginalPosesInFullAndShared()=runBlocking {
        launch();readyShared();full()
        val controller=app.developerPanel;controller.refreshStorage()
        inst.runOnMainSync {controller.toggle();controller.request(com.ivory.magicgardenspatial.domain.developer.DeveloperAction.ReturnPlayer)}
        val token=checkNotNull(controller.state.value.confirmation).token
        controller.confirm(token)
        await("Player placement source restored") {app.developerProfiles.services.value.id=="player" && app.plantPlacements().directory==app.filesDir}
        // The Player record is read at each check: with no surface receipt in this clone, the MVP B1 one-time surface
        // placement may rewrite it once after the return (a rule newer than this probe); scene and record must agree.
        fun expectedFull()=com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(File(app.filesDir,"magic-tree-full-v1.properties")).load()!!.single().transform.position.x
        await("Recreated Full plants use original Player poses") {val expectedFull=expectedFull();main {runCatching {
            RoomGardenScene.livePlants.get()==3 && kotlin.math.abs(checkNotNull(rowRoots(true).second[SpatialObjectType.MAGIC_TREE]).transform().position.x-expectedFull)<.001f
        }.getOrDefault(false)}}
        inst.runOnMainSync {
            val root=checkNotNull(rowRoots(true).second[SpatialObjectType.MAGIC_TREE])
            val pose=com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(File(app.filesDir,"magic-tree-full-v1.properties")).load()!!.single().transform.position
            assertEquals(pose.x,root.transform().position.x,.001f)
        }
        shared()
        inst.runOnMainSync {
            val root=checkNotNull(GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.MAGIC_TREE))
            val pose=com.ivory.magicgardenspatial.data.repository.FileLayoutRepository(File(app.filesDir,"magic-tree-shared-v1.properties")).load()!!.single().transform.position
            assertEquals(pose.x,root.transform().position.x,.001f)
        }
        Log.i("MagicGardenQa","QA_OVERLAY_RETURN_PLAYER_PASS")
        Unit
    }
}
