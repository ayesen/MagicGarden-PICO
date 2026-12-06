package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.magictree.NourishmentBinding
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.content.TreePanelDiagnostics
import com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore
import com.pico.spatial.ui.geometry.Offset3D
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.core.container.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class P0UiLifecycleInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private fun nodes(only:View?=null):List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(node:SemanticsNode) { result+=node; node.children.forEach(::tree) }
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            if(only!=null) view(only) else WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        }
        return result
    }
    private fun matches(node:SemanticsNode,label:String)=
        node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} ||
        label in node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun await(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+90_000L
        while(SystemClock.uptimeMillis()<until) { if(condition()) return; SystemClock.sleep(100) }
        android.util.Log.e("MagicGardenQa","P0_AWAIT_FAILED $message labels="+nodes().flatMap {it.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}})
        fail(message)
    }
    private fun click(label:String,only:View?=null) {
        var clicked=false
        await("No enabled native action: $label") {
            val node=nodes(only).firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
    }
    private fun launch() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Shared HUD not ready") {nodes().any {matches(it,"Enter Garden")} && MenuProbe.enabled}
    }

    private fun isolated():SpatialApplication {
        val app=context.applicationContext as SpatialApplication
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-"))
        launch()
        await("Independent Tree and plant routes not initialized") {
            TreePanelDiagnostics.sharedVisible &&
                com.ivory.magicgardenspatial.content.GardenInputDiagnostics.scene?.get()?.plantRoot(
                    com.ivory.magicgardenspatial.domain.model.SpatialObjectType.MAGIC_TREE)!=null
        }
        return app
    }
    @Test fun coldLaunchRestoredPlacementAndOrphanStageRecovery() {
        val app=isolated()
        val roots=MenuProbe.entry to TreePanelDiagnostics.scene?.get()
        assertNotNull(roots.first);assertNotNull(roots.second)
        SystemClock.sleep(2500)
        assertTrue(MenuProbe.enabled);assertTrue(TreePanelDiagnostics.sharedVisible)
        inst.runOnMainSync {app.roomGarden.sceneAttached()}
        await("An orphan Stage token must not hide the actual Shared workspace") {
            app.roomGarden.state.value.phase==com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase.Workspace &&
                MenuProbe.enabled && TreePanelDiagnostics.sharedVisible
        }
        assertSame(roots.first,MenuProbe.entry)
        assertSame(roots.second,TreePanelDiagnostics.scene?.get())
        await("Exactly one usable Shared menu") {nodes().count {matches(it,"Enter Garden") && it.config.contains(SemanticsActions.OnClick)}==1}
        android.util.Log.i("MagicGardenQa","P0_COLD_PASS menu=${MenuProbe.position} tree=${TreePanelDiagnostics.sharedPosition}")
    }
    @Test fun titleTargetsMoveOnlyTheirPanelAndPersistRelease()=runBlocking {
        val app=isolated();val menu=checkNotNull(MenuProbe.entry);val tree=checkNotNull(TreePanelDiagnostics.scene?.get())
        val beforeMenu=MenuProbe.position;val beforeTree=TreePanelDiagnostics.sharedPosition
        inst.runOnMainSync {
            // v1.1: the menu panel is the system button; it is moved by its own press-and-move.
            menu.dragBy(com.ivory.magicgardenspatial.domain.model.PotVector(0.02f,0f,0f))
        }
        app.systemButtonShared.flush()
        assertNotEquals(beforeMenu,MenuProbe.position)
        assertEquals(beforeTree,TreePanelDiagnostics.sharedPosition)
        val afterMenu=MenuProbe.position
        val scene=checkNotNull(com.ivory.magicgardenspatial.content.GardenInputDiagnostics.scene?.get())
        inst.runOnMainSync {
            val root=checkNotNull(scene.plantRoot(com.ivory.magicgardenspatial.domain.model.SpatialObjectType.MAGIC_TREE))
            val handler=com.ivory.magicgardenspatial.content.PotDragHandler(scene,select={},changed={app.magicTreeShared.enqueue(it.transform)})
            handler.start(root);handler.drag(Offset3D(24f,0f,0f),root);handler.release("MAGIC_TREE_RELEASE")
        }
        app.magicTreeShared.flush()
        assertEquals(afterMenu,MenuProbe.position)
        val menuRestore=MainHudPlacementStore(FileLayoutRepository(File(app.filesDir,"system-button-shared-v1.properties")))
        menuRestore.initialize();assertTrue(MenuProbe.at(menuRestore.state.value.transform!!.position));assertNotNull(afterMenu)
        val treeRestore=MainHudPlacementStore(FileLayoutRepository(File(app.filesDir,"magic-tree-shared-v1.properties")),recordId=com.ivory.magicgardenspatial.domain.model.MagicTreeModel.SharedId)
        treeRestore.initialize();assertEquals(app.magicTreeShared.state.value.transform,treeRestore.state.value.transform)
        android.util.Log.i("MagicGardenQa","P0_DIRECT_TRANSFORM_PASS controllerGestureNotSimulated=true")
        Unit
    }
    @Test fun plantPanelsOpenCloseAndNavigationKeepsIndependentRoots() {
        isolated()
        val scene=checkNotNull(com.ivory.magicgardenspatial.content.GardenInputDiagnostics.scene?.get())
        fun tap(type:com.ivory.magicgardenspatial.domain.model.SpatialObjectType) {
            // Independent imports may complete in either order, including after an early return.
            await("Requested plant route ready: $type") {
                var ready=false
                inst.runOnMainSync {ready=scene.plantRoot(type)?.enabled==true}
                ready
            }
            inst.runOnMainSync {
            val root=checkNotNull(scene.plantRoot(type));assertTrue(root.enabled)
            scene.dispatchPlantPress();scene.dispatchPlantTap(root)
        }}
        tap(com.ivory.magicgardenspatial.domain.model.SpatialObjectType.TODO_TREE)
        click("Collapse To-Do Tree")
        tap(com.ivory.magicgardenspatial.domain.model.SpatialObjectType.TOMATO_CLOCK)
        click("Collapse")
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        click("Back to Workspace")
        await("Shared restore") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && MenuProbe.enabled}
        // Each plant now retains its own compact/expanded state across a mode round trip.
        // Validate the model-tap route without assuming the other editor was collapsed.
        if(nodes().any {matches(it,"Collapse To-Do Tree")}) click("Collapse To-Do Tree")
        tap(com.ivory.magicgardenspatial.domain.model.SpatialObjectType.TODO_TREE)
        click("Collapse To-Do Tree")
        assertTrue(TreePanelDiagnostics.sharedVisible)
        await("Exactly one usable Shared menu") {nodes().count {matches(it,"Enter Garden") && it.config.contains(SemanticsActions.OnClick)}==1}
    }
    @Test fun activityRecreationRebindsPanelsWithoutDuplicateRoots() {
        isolated()
        inst.runOnMainSync {
            val activities=androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
            check(activities.isNotEmpty())
            activities.first().recreate()
        }
        await("Recreated UI not natively ready") {MenuProbe.enabled && TreePanelDiagnostics.sharedVisible}
        SystemClock.sleep(3000)
        await("Exactly one usable Shared menu") {nodes().count {matches(it,"Enter Garden") && it.config.contains(SemanticsActions.OnClick)}==1}
        assertTrue(MenuProbe.enabled)
    }
    @Test fun persistedPanelPositionsRestoreInSeparateProcess() {
        val app=isolated()
        // v1.1: the system button's place is saved only after the player moved it; a default place has no record.
        val expectedMenu=app.systemButtonShared.state.value.transform?.position
        // The Magic Tree panel has been part of the 3D Magic Tree since V3: its reported place is the tree root, saved in the
        // Magic Tree pose record, not in the old temporary panel's layout file.
        val expectedTree=checkNotNull(app.magicTreeShared.state.value.transform).position
        await("Both persisted poses must reach native roots") {
            (expectedMenu==null || MenuProbe.at(expectedMenu)) && MenuProbe.enabled && TreePanelDiagnostics.sharedPosition==expectedTree
        }
        android.util.Log.i("MagicGardenQa","P0_RESTART_POSES_PASS menu=$expectedMenu tree=$expectedTree")
    }

}
