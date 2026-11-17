package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomPlaneSession
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Passive coverage observation. Never confirms placement or edits timer/tasks/layouts. */
@RunWith(AndroidJUnit4::class)
class PlaneCoverageDiagnosticInstrumentedTest {
    @Test fun observeRawAndRenderedPlanesWithoutMutatingUserData() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        val label=InstrumentationRegistry.getArguments().getString("sceneLabel") ?: "unspecified_scene"
        val seconds=InstrumentationRegistry.getArguments().getString("holdSeconds")?.toLongOrNull()?.coerceIn(10,120) ?: 55L
        fun await(message:String,condition:()->Boolean) {
            val until=SystemClock.uptimeMillis()+90_000
            while(SystemClock.uptimeMillis()<until) { if(condition()) return; SystemClock.sleep(100) }
            fail(message)
        }
        fun click(text:String) {
            await("Missing native control: $text") {
                var clicked=false
                inst.runOnMainSync {
                    fun node(node:SemanticsNode):Boolean {
                        val labels=node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }+
                            node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                        if(text in labels && node.config.contains(SemanticsActions.OnClick) &&
                            node.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                        return node.children.any { node(it) }
                    }
                    fun view(view:View):Boolean {
                        if(view is ViewRootForTest && node(view.semanticsOwner.rootSemanticsNode)) return true
                        if(view is ViewGroup) for(i in 0 until view.childCount) if(view(view.getChildAt(i))) return true
                        return false
                    }
                    clicked=WindowInspector.getGlobalWindowViews().any { view(it) }
                }
                clicked
            }
        }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared Space launch") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        Log.i("MagicGardenSurface","COVERAGE_PROBE_BEGIN sceneLabel=$label holdSeconds=$seconds")
        click("Enter Garden")
        try {
            await("Three Stage plants") { app.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.livePlants.get()==3 }
            click("Show detected planes")
            SystemClock.sleep(seconds*1000)
            // Select real runtime footprints and allow read-only native ray/preview diagnostics.
            // These temporary modes never confirm a production placement or touch saved poses.
            click("Place Potato")
            SystemClock.sleep(6500)
            click("Cancel placement")
            click("Place Tree")
            SystemClock.sleep(6500)
            click("Cancel placement")
            assertEquals(3,RoomGardenScene.livePlants.get())
            assertTrue(RoomPlaneSession.liveSubscriptions.get() in 0..1)
            click("Hide detected planes")
        } finally {
            if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace")
        }
        await("Stage ownership released") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomPlaneSession.liveSubscriptions.get()==0 }
        Log.i("MagicGardenSurface","COVERAGE_PROBE_END sceneLabel=$label")
    }
}
