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
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupOverlapSafetyInstrumentedTest {
    @Test fun earlyMenuThenEarlyFullExitAndRetryRecoverBothPlants() {
        val inst=InstrumentationRegistry.getInstrumentation();val context=inst.targetContext
        val app=context.applicationContext as SpatialApplication
        check(app.filesDir.name.startsWith("ui-qa-plant-loading-"))
        fun await(message:String,condition:()->Boolean) {
            val end=SystemClock.elapsedRealtime()+120_000
            while(SystemClock.elapsedRealtime()<end) {if(condition()) return;SystemClock.sleep(75)}
            fail(message)
        }
        fun action(text:String):SemanticsNode? {
            fun node(n:SemanticsNode):SemanticsNode? {
                val match=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
                    text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
                if(match && n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled)) return n
                return n.children.firstNotNullOfOrNull(::node)
            }
            fun view(v:View):SemanticsNode? {
                if(v is ViewRootForTest) node(v.semanticsOwner.rootSemanticsNode)?.let {return it}
                return if(v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull {view(v.getChildAt(it))} else null
            }
            return WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::view)
        }
        fun click(text:String) {
            await("Native action $text") {
                var ok=false;inst.runOnMainSync {ok=action(text)?.config?.get(SemanticsActions.OnClick)?.action?.invoke()==true};ok
            }
        }
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        var plantsReadyAtFirstClick=true
        await("Early enabled Main Menu") {
            var accepted=false
            inst.runOnMainSync {
                if(MainHudDiagnostics.native.enabled) action("Enter Garden")?.let {
                    val scene=GardenInputDiagnostics.scene?.get()
                    plantsReadyAtFirstClick=listOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE).all {type->scene?.plantRoot(type)!=null}
                    accepted=it.config[SemanticsActions.OnClick].action?.invoke()==true
                }
            };accepted
        }
        assertFalse("Menu must work while at least one Shared plant is still loading",plantsReadyAtFirstClick)
        await("Full root before model completion") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1}
        click("Back to Workspace")
        await("Full root released") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomGardenScene.livePlants.get()==0}
        await("Both Shared plants recover after cancelled import generations") {
            var ready=false
            inst.runOnMainSync {
                val scene=GardenInputDiagnostics.scene?.get()
                ready=MainHudDiagnostics.native.enabled && listOf(SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE).all {scene?.plantRoot(it)!=null}
            };ready
        }
        click("Enter Garden")
        await("Retry has one Full owner and three plants") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1 && RoomGardenScene.livePlants.get()==3}
        click("Back to Workspace")
        await("Retry releases Full ownership") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomGardenScene.livePlants.get()==0 && MainHudDiagnostics.native.enabled}
        android.util.Log.i("MagicGardenQa","STARTUP_OVERLAP_EARLY_EXIT_PASS controllerNotSimulated=true")
    }
}
