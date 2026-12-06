package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.roomgarden.*
import com.pico.spatial.core.container.*
import com.pico.spatial.core.ecs.Entity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Real SDK hosts in cache-only profiles; semantic clicks do not simulate a controller. */
class SpaceUiLifecycleInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val ctx=inst.targetContext
    private val app get()=ctx.applicationContext as SpatialApplication
    private fun main(block:()->Boolean):Boolean {var result=false;inst.runOnMainSync {result=block()};return result}
    private fun await(label:String,condition:()->Boolean) {
        val end=SystemClock.uptimeMillis()+120_000
        while(SystemClock.uptimeMillis()<end) {if(condition()) return;SystemClock.sleep(100)}
        fail(label)
    }
    private fun nodes():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        fun node(n:SemanticsNode) {result+=n;n.children.forEach(::node)}
        fun view(v:View) {
            if(v is ViewRootForTest) node(v.semanticsOwner.rootSemanticsNode)
            if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
        }
        WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        return result
    }
    private fun matches(n:SemanticsNode,text:String)=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
        text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun actions(text:String)=nodes().filter {matches(it,text) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
    private fun click(text:String) {await("Enabled action $text") {main {
        actions(text).singleOrNull()?.config?.get(SemanticsActions.OnClick)?.action?.invoke()==true
    }}}
    private fun effective(root:Entity?):Boolean {
        var node=root ?: return false
        while(true) {if(!node.enabled) return false;node=node.getParent() ?: return true}
    }
    private fun dev(space:VisualSpace)=SpaceVisualDiagnostics.roots.values.singleOrNull {
        it.lease.registered && it.space==space && it.lease.role==if(space==VisualSpace.Shared) "SharedDeveloperOwner" else "FullDeveloperOwner"
    }?.entity?.get()
    private fun assertUi(space:VisualSpace) {
        val full=space==VisualSpace.Full
        await("One native DEV entry and navigation in $space") {main {
            val root=dev(space)
            val children=root?.getChildren().orEmpty()
            // v1.1 review round 2: DEV is an entry of the system menu, so the DEV owner shows no separate entry button;
            // its only shown child is the panel, while open.
            effective(root) && children.count {effective(it)}==if(app.developerPanel.state.value.open) 1 else 0
        } && main {actions(if(full) "Back to Workspace" else "Enter Garden").size==1 &&
            actions(if(app.developerPanel.state.value.open) "DEV - close" else "DEV").size==1}}
        inst.runOnMainSync {
            val roots=SpaceVisualDiagnostics.roots.values.filter {it.lease.registered}
            assertEquals(roots.size,roots.map {it.space to it.lease.role}.distinct().size)
            roots.filter {it.space!=space}.forEach {assertFalse("Inactive ${it.lease.role}",effective(it.entity.get()))}
            android.util.Log.i("MagicGardenQa","V4_UI_NATIVE space=$space roots=${roots.map {it.lease.role}} dev=${dev(space)?.id} open=${app.developerPanel.state.value.open}")
        }
    }
    private fun launch() {
        check(app.filesDir.name.startsWith("ui-qa-"))
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)!!)
        await("Shared native menu") {MenuProbe.enabled}
        assertUi(VisualSpace.Shared)
        if(InstrumentationRegistry.getArguments().getString("v4SharedCapture")=="true") {
            android.util.Log.i("MagicGardenQa","V4_SHARED_CAPTURE_READY")
            SystemClock.sleep(15_000) // Instrumentation-only optical evidence hold; never used by the app.
        }
    }
    private fun full() {
        val before=WorkspaceWindowDiagnostics.requests
        click("Enter Garden")
        await("Full space") {ctx.getSelfSpaceState()==SpaceState.FULL_SPACE && app.roomGarden.state.value.phase==RoomGardenPhase.Garden}
        await("Confirmed SDK window chrome minimization") {main {
            WorkspaceWindowDiagnostics.requests>before && WorkspaceWindowDiagnostics.lastSucceeded
        }}
        assertUi(VisualSpace.Full)
    }
    private fun shared() {
        click("Back to Workspace")
        await("Shared navigation after reset/transition") {ctx.getSelfSpaceState()==SpaceState.SHARED_SPACE && app.roomGarden.state.value.phase==RoomGardenPhase.Workspace}
        assertUi(VisualSpace.Shared)
    }
    @Test fun entriesDefaultHiddenAndRepeatedRoundTrips() {
        launch();assertFalse(app.developerPanel.state.value.open)
        repeat(3) {
            click("DEV");click("Close DEV");assertFalse(app.developerPanel.state.value.open)
            full();click("DEV");click("Close DEV");shared()
        }
    }
    @Test fun resetWithInheritedPlacementOverlayKeepsNavigation()=runBlocking {
        launch();assertTrue(app.developerProfiles.services.value.isTest)
        val originalDirectory=app.plantPlacements().directory
        full()
        val stage=app.roomGarden.stageSession.value
        assertTrue(stage!=0L)
        click("DEV");click("Safe resets")
        click("Reset Test Progress");click("Confirm Reset")
        await("Reset committed") {!app.developerPanel.state.value.busy && app.plantPlacements().directory!=originalDirectory}
        assertUi(VisualSpace.Full)
        assertEquals("A profile reset must not replace the SDK Stage session",stage,app.roomGarden.stageSession.value)
        assertEquals(RoomGardenPhase.Garden,app.roomGarden.state.value.phase)
        click("Close DEV");shared();full();shared()
        assertTrue(app.todoTasks.state.value.tasks.isEmpty())
        assertEquals(0,app.productivityRewards.state.value.ivyCapacity)
        android.util.Log.i("MagicGardenQa","V4_RESET_NAVIGATION_PASS active=${app.developerProfiles.services.value.id}")
        Unit
    }
    @Test fun recreatedActivityRetainsExactlyOneEntryAndMenu() {
        launch()
        inst.runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).first().recreate()
        }
        assertUi(VisualSpace.Shared);full();shared()
    }
    @Test fun restoredWindowReassertsChromeOwnership()=runBlocking {
        launch();full()
        val before=WorkspaceWindowDiagnostics.requests
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            checkNotNull(SpaceVisualDiagnostics.restoreWorkspace).invoke()
        }
        await("SDK window chrome must be minimized again after exposure") {main {
            WorkspaceWindowDiagnostics.requests>before && WorkspaceWindowDiagnostics.lastSucceeded
        }}
        assertUi(VisualSpace.Full)
        inst.runOnMainSync {
            fun hiddenTree(e:Entity) {
                assertFalse("Shared visual or target ${e.getName()}",effective(e))
                e.getChildren().forEach(::hiddenTree)
            }
            SpaceVisualDiagnostics.roots.values.filter {it.space==VisualSpace.Shared && it.lease.registered}
                .forEach {hiddenTree(checkNotNull(it.entity.get()))}
            // v1.1: the Workspace system button (the old menu) is not shown, so it is no target, in the garden.
            assertFalse(checkNotNull(MenuProbe.entry).shown())
        }
        android.util.Log.i("MagicGardenQa","V4_FULL_CHROME_CAPTURE_READY")
        if(InstrumentationRegistry.getArguments().getString("v4Capture")=="true") kotlinx.coroutines.delay(15_000)
        shared()
        Unit
    }
}
