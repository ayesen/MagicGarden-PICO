package com.ivory.magicgardenspatial

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomPlaneSession
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementController
import com.pico.spatial.sense.base.AnchorUpdate
import com.pico.spatial.sense.plane.*
import java.util.concurrent.ConcurrentHashMap
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises actual SDK containers and native controls; never seeds or restores user files. */
@RunWith(AndroidJUnit4::class)
class RoomGardenStageInstrumentedTest {
    @Test fun nativeControlsRepeatStageRoundTripWithoutDuplicateRoots() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val automation=inst.uiAutomation
        automation.serviceInfo=automation.serviceInfo.apply {
            flags=flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
        }
        fun await(message:String, condition:()->Boolean) {
            val end=SystemClock.uptimeMillis()+90_000
            while(SystemClock.uptimeMillis()<end) {
                if(condition()) return
                SystemClock.sleep(100)
            }
            fail(message)
        }
        fun find(node:AccessibilityNodeInfo?, label:String):AccessibilityNodeInfo? {
            node ?: return null
            if(node.text?.toString()==label || node.contentDescription?.toString()==label) return node
            for(i in 0 until node.childCount) find(node.getChild(i),label)?.let { return it }
            return null
        }
        fun click(label:String,roomTaskOnly:Boolean=false) {
            await("Native control unavailable: $label") {
                // Stage attachment displays are not always exported by emulator accessibility.
                // Invoke the actual attached Compose semantics action, never screen coordinates.
                var clicked=false
                inst.runOnMainSync {
                    fun semantics(node:SemanticsNode,inRoom:Boolean=false):Boolean {
                        val text=node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
                        val descriptions=node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                        val room=inRoom || descriptions.contains("Room To-Do Tree panel")
                        if((!roomTaskOnly || room) && (text.any { it.text==label } || descriptions.contains(label))) {
                            if(node.config.contains(SemanticsActions.OnClick) &&
                                node.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                        }
                        return node.children.any { semantics(it,room) }
                    }
                    fun view(view:View):Boolean {
                        if(view is ViewRootForTest && semantics(view.semanticsOwner.rootSemanticsNode)) return true
                        if(view is ViewGroup) for(i in 0 until view.childCount) if(view(view.getChildAt(i))) return true
                        return false
                    }
                    clicked=WindowInspector.getGlobalWindowViews().any { view(it) }
                }
                if(clicked) return@await true
                if(roomTaskOnly) return@await false
                automation.clearCache()
                val displays=automation.windowsOnAllDisplays
                for(i in 0 until displays.size()) for(window in displays.valueAt(i)) {
                    var node=find(window.root,label) ?: continue
                    while(!node.isClickable && node.parent!=null) node=node.parent
                    if(node.isClickable && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        return@await true
                }
                false
            }
        }
        fun roomDraft(text:String,write:Boolean) {
            await("Stage native editor ${if(write) "input" else "value"}: $text") {
                var accepted=false
                inst.runOnMainSync {
                    fun semantics(node:SemanticsNode,inRoom:Boolean=false):Boolean {
                        val room=inRoom || node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                            .contains("Room To-Do Tree panel")
                        if(room) {
                            if(write && node.config.contains(SemanticsActions.SetText) &&
                                node.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))==true) return true
                            if(!write && node.config.contains(SemanticsProperties.EditableText) &&
                                node.config[SemanticsProperties.EditableText].text==text) return true
                        }
                        return node.children.any { semantics(it,room) }
                    }
                    fun view(view:View):Boolean {
                        if(view is ViewRootForTest && semantics(view.semanticsOwner.rootSemanticsNode)) return true
                        if(view is ViewGroup) for(i in 0 until view.childCount) if(view(view.getChildAt(i))) return true
                        return false
                    }
                    accepted=WindowInspector.getGlobalWindowViews().any { view(it) }
                }
                accepted
            }
        }
        await("Default launch must be Shared Space") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        // Exit before worker loading finishes, then verify subsequent entries still work.
        click("Enter Garden")
        await("Stage root available for early exit") {
            app.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1
        }
        click("Back to Workspace")
        await("Early exit releases Stage ownership") {
            app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 &&
                RoomGardenScene.livePlants.get()==0 && RoomPlaneSession.liveSubscriptions.get()==0
        }
        repeat(3) { cycle ->
            click("Enter Garden")
            await("Stage must enter Full Space with one root and exactly three loaded plants") {
                app.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1 &&
                    RoomGardenScene.livePlants.get()==3
            }
            assertTrue("At most one Stage plane subscription",RoomPlaneSession.liveSubscriptions.get() in 0..1)
            // The surface-placement debug panel is hidden in production (DeveloperFeatures.surfacePlacementDebugUi stays false);
            // its controls are exercised only when a build shows it.
            val debugUi=com.ivory.magicgardenspatial.platform.DeveloperFeatures.surfacePlacementDebugUi
            if(debugUi) {
                click("Show detected planes")
                click("Hide detected planes")
                click("Retry tracking")
            }
            assertTrue("Retry must not duplicate plane subscriptions",RoomPlaneSession.liveSubscriptions.get() in 0..1)
            if(cycle==0) {
                // Actual SDK simulator callbacks, never an app-injected synthetic plane.
                val detected=ConcurrentHashMap<String,DetectedSurface>()
                val subscription=PlaneTrackingManager.subscribeAnchorUpdate { update ->
                    val a=update.anchor
                    if(update.event==AnchorUpdate.Event.REMOVED) detected.remove(a.anchorUUID.toString())
                    else {
                        val rotation=a.transform.rotation.toQuat()
                        val vertices=a.vertices.map { v -> (a.transform.position+rotation.rotateVector(v)).let { SurfacePoint(it.x,it.y,it.z) } }
                        val orientation=when(a.planeOrientation) {
                            PlaneOrientation.HORIZONTAL_UPWARD -> SurfaceOrientation.Up
                            PlaneOrientation.HORIZONTAL_DOWNWARD -> SurfaceOrientation.Down
                            PlaneOrientation.VERTICAL -> SurfaceOrientation.Vertical
                            else -> SurfaceOrientation.Other
                        }
                        detected[a.anchorUUID.toString()]=DetectedSurface(a.anchorUUID.toString(),vertices,a.indices.toList(),orientation,a.semantics.name)
                    }
                }
                try {
                    // SDK callbacks arrive incrementally; early supports can be too small for a plant.
                    await("SDK finite support covering the test footprint and vertical wall callbacks") {
                        val footprint=PlantFootprint(SurfacePoint(-0.15f,-0.15f,-0.15f),SurfacePoint(0.15f,0.15f,0.15f))
                        detected.values.any { it.kind()==SurfaceKind.Wall } && detected.values.filter { it.kind()==SurfaceKind.Support }.any { floor ->
                            floor.triangles().any { triangle -> SurfaceGeometry.fits(floor,triangle.reduce { a,b -> a+b }*(1f/3f),footprint) }
                        }
                    }
                    // Finite supports include small/concave patches. Require actual footprint coverage;
                    // neither callback order nor a vertex/triangle centroid alone establishes a valid fit.
                    val footprint=PlantFootprint(SurfacePoint(-0.15f,-0.15f,-0.15f),SurfacePoint(0.15f,0.15f,0.15f))
                    val hit=checkNotNull(detected.values.filter { it.kind()==SurfaceKind.Support }.firstNotNullOfOrNull { floor ->
                        floor.triangles().firstNotNullOfOrNull { triangle ->
                            val centre=triangle.reduce { a,b -> a+b }*(1f/3f)
                            SurfaceGeometry.intersect(SurfaceRay(centre+SurfacePoint(0f,2f,0f),SurfacePoint(0f,-1f,0f)),floor)
                                ?.takeIf { SurfaceGeometry.fits(it.surface,it.point,footprint) }
                        }
                    }) { "No SDK support triangle covers the isolated test footprint" }
                    val floor=hit.surface
                    val layout=RoomGardenLayout.initial()
                    for(snapshot in listOf(SpatialObjectSnapshot(layout.clock.id,SpatialObjectType.TOMATO_CLOCK,layout.clock.transform),
                        SpatialObjectSnapshot(layout.tree.id,SpatialObjectType.TODO_TREE,layout.tree.transform))) {
                        val testController=SurfacePlacementController()
                        testController.tracking(true,"SDK simulator test"); testController.upsert(floor)
                        testController.begin(snapshot,footprint); testController.previewAt(floor.id,hit.point)
                        val result=checkNotNull(testController.confirm()) { "Isolated SDK placement failed: ${testController.state.value}" }
                        assertEquals(hit.point.y,result.objectPose.transform.position.y+footprint.min.y,0.001f)
                    }
                    android.util.Log.i("MagicGardenSurface","SDK_SIMULATED_PLACEMENT_MATH_PASS typedPlants=2 noProductionSave=true")
                    if(debugUi) {
                        click("Place Potato"); click("Cancel placement")
                        click("Place Tree"); click("Cancel placement")
                    }
                } finally { subscription.cancel() }
            }
            // Real Stage attachment actions; shared-window canvases are excluded by ancestor semantics.
            click("Open To-Do Tree",roomTaskOnly=true)
            roomDraft("Stage input check (unsaved)",write=true)
            roomDraft("Stage input check (unsaved)",write=false)
            roomDraft("",write=true)
            roomDraft("",write=false)
            SystemClock.sleep(900) // allow native collider registration and panel-route diagnostics
            click("Collapse To-Do Tree",roomTaskOnly=true)
            click("Open To-Do Tree",roomTaskOnly=true)
            click("Collapse To-Do Tree",roomTaskOnly=true)
            click("Back to Workspace")
            await("Stage must release its root and return to Shared Space") {
                app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 &&
                    RoomGardenScene.livePlants.get()==0 && RoomPlaneSession.liveSubscriptions.get()==0
            }
        }
        assertEquals(0,RoomGardenScene.liveRoots.get())
    }
}
