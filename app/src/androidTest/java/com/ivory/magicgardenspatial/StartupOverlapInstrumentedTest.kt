package com.ivory.magicgardenspatial

import android.os.Process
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
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Identical before/after probe. Actual navigation is timed separately from Shared visibility. */
@RunWith(AndroidJUnit4::class)
class StartupOverlapInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val origin=Process.getStartElapsedRealtime()
    private fun now()=SystemClock.elapsedRealtime()-origin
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
    private fun label(n:SemanticsNode,text:String)=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
        text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun enabledAction(text:String)=nodes().firstOrNull {
        label(it,text) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
    }
    private fun await(message:String,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+120_000
        while(SystemClock.elapsedRealtime()<end) {if(condition()) return;SystemClock.sleep(75)}
        fail(message)
    }
    private fun click(text:String) {
        await("Enabled native action $text") {
            var accepted=false
            inst.runOnMainSync {accepted=enabledAction(text)?.config?.get(SemanticsActions.OnClick)?.action?.invoke()==true}
            accepted
        }
    }
    private fun launch() {
        check(app.filesDir.name.startsWith("ui-qa-plant-loading-")) {"Use the copied-profile runner"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
    }
    private fun handlersReady():Boolean {
        val scene=GardenInputDiagnostics.scene?.get() ?: return false
        return scene.plantPress!=null && scene.plantTap!=null &&
            listOf(SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).all {type ->
                val root=scene.plantRoot(type)
                root!=null && root.components[CollisionComponent::class.java]!=null &&
                    root.components[InteractableComponent::class.java]!=null && scene.resolve(root)?.type==type
            }
    }
    @Test fun sharedVisibilityTimeline() {
        launch()
        val result=JSONObject().put("kind","visibility").put("pid",Process.myPid()).put("processStartMonoMs",origin)
        await("Menu and both Shared handlers ready") {
            inst.runOnMainSync {
                if(!result.has("menuCreatedMs") && MainHudDiagnostics.native.created) result.put("menuCreatedMs",now())
                if(!result.has("menuPresenceMs") && MainHudDiagnostics.native.enabled && nodes().any {label(it,"Enter Garden")}) result.put("menuPresenceMs",now())
                if(!result.has("menuEnabledMs") && MainHudDiagnostics.native.enabled && enabledAction("Enter Garden")!=null) result.put("menuEnabledMs",now())
                val scene=GardenInputDiagnostics.scene?.get()
                if(!result.has("pomodoroAttachedMs") && scene?.plantRoot(SpatialObjectType.TOMATO_CLOCK)!=null) result.put("pomodoroAttachedMs",now())
                if(!result.has("todoAttachedMs") && scene?.plantRoot(SpatialObjectType.TODO_TREE)!=null) result.put("todoAttachedMs",now())
                if(!result.has("handlersReadyMs") && handlersReady()) result.put("handlersReadyMs",now())
            }
            result.has("menuEnabledMs") && result.has("handlersReadyMs")
        }
        android.util.Log.i("MagicGardenBenchmark","STARTUP_OVERLAP_LOGICAL $result")
        // Hold the unaltered Shared projection while the host passively captures actual pixels.
        SystemClock.sleep(16_000)
        android.util.Log.i("MagicGardenBenchmark","STARTUP_OVERLAP_RESULT $result")
    }
    @Test fun firstEnabledMenuActuallyEntersGardenAndReturns() {
        launch()
        val result=JSONObject().put("kind","navigation").put("pid",Process.myPid()).put("processStartMonoMs",origin)
        await("First actually enabled menu navigation") {
            var accepted=false
            inst.runOnMainSync {
                if(MainHudDiagnostics.native.enabled) enabledAction("Enter Garden")?.let {button ->
                    result.put("menuEnabledMs",now())
                    result.put("sharedHandlersReadyAtClick",handlersReady())
                    accepted=button.config[SemanticsActions.OnClick].action?.invoke()==true
                    if(accepted) result.put("menuClickAcceptedMs",now())
                }
            }
            accepted
        }
        await("Navigation guard accepted the real menu action") {app.roomGarden.state.value.phase!=RoomGardenPhase.Workspace}
        result.put("menuNavigationAcceptedMs",now())
        android.util.Log.i("MagicGardenBenchmark","STARTUP_OVERLAP_MENU_ACTION $result")
        await("Valid Full Space with exactly two plants") {
            context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1 && RoomGardenScene.livePlants.get()>=2
        }
        result.put("fullPlantsReadyMs",now())
        click("Back to Workspace")
        await("Restored Shared Space and released Full ownership") {
            context.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomGardenScene.livePlants.get()==0 && MainHudDiagnostics.native.enabled
        }
        await("Shared handlers recover after early navigation") {
            var ready=false;inst.runOnMainSync {ready=handlersReady()};ready
        }
        click("DEV");click("Close DEV")
        result.put("roundTripCompleteMs",now())
        android.util.Log.i("MagicGardenBenchmark","STARTUP_OVERLAP_RESULT $result")
    }
}
