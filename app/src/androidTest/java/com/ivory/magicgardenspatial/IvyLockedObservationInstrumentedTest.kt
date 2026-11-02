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
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit test-only controller samples over REAL simulator planes. No synthetic plane or save writes. */
@RunWith(AndroidJUnit4::class)
class IvyLockedObservationInstrumentedTest {
    @Test fun observeRealInputWithoutSyntheticControllerSamples() {
        org.junit.Assume.assumeTrue("Explicit host-input observation only",InstrumentationRegistry.getArguments().getString("ivyHostObservation")=="true")
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
        fun await(label:String,condition:()->Boolean) {
            val end=SystemClock.uptimeMillis()+120_000
            while(SystemClock.uptimeMillis()<end) { if(condition()) return; SystemClock.sleep(100) }
            fail(label)
        }
        fun action(label:String,click:Boolean=true):Boolean {
            var found=false
            inst.runOnMainSync {
                fun node(n:SemanticsNode):Boolean {
                    val text=n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
                    if(label in text) {
                        if(!click && n.config.contains(SemanticsProperties.Disabled)) return true
                        if(click && !n.config.contains(SemanticsProperties.Disabled) && n.config.contains(SemanticsActions.OnClick)
                            && n.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                    }
                    return n.children.any { node(it) }
                }
                fun view(v:View):Boolean {
                    if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    if(v is ViewGroup) for(i in 0 until v.childCount) if(view(v.getChildAt(i))) return true
                    return false
                }
                found=WindowInspector.getGlobalWindowViews().any { view(it) }
            }
            return found
        }
        fun click(label:String)=await("Missing native control $label") { action(label) }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared Space") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        click("Enter Garden")
        try {
            await("Loaded plants and real wall candidates") {
                var ready=false
                inst.runOnMainSync { ready=RoomGardenScene.livePlants.get()==2 && RoomIvySession.current?.trackedWalls()?.values?.any { it.valid }==true }
                ready
            }
            await("Erase Ivy must be disabled") { action("Erase Ivy",click=false) }
            inst.runOnMainSync {
                assertFalse(RoomIvySession.current!!.drawing.planting)
                assertFalse(RoomIvySession.current!!.nativeEvent(1L,null,null,true,true,0L))
            }
            click("Plant Ivy")
            SystemClock.sleep(1500)
            val session=RoomIvySession.current!!
            session.captureLockedTrace=true
            Log.i(RoomIvySession.TAG,"IVY_LOCK_OBSERVATION_READY enabled=${session.lockedWallEnabled} actualSdkInputOnly=true")
            SystemClock.sleep(45000)
            Log.i(RoomIvySession.TAG,"IVY_LOCK_OBSERVATION_DONE paths=${session.drawing.paths.size}")
            click("Exit Planting")
        } finally { if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace") }
    }
}
