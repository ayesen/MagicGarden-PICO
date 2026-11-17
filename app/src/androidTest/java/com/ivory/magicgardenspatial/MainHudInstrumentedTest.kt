package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics
import com.ivory.magicgardenspatial.domain.model.MainHudPlacement
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Inspects the actual attachment canvases; does not synthesize controller or mouse input. */
@RunWith(AndroidJUnit4::class)
class MainHudInstrumentedTest {
    @Test fun oneNativeHudReplacesStandaloneEntryAndPreservesProductionPlants() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        val app = context.applicationContext as SpatialApplication
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        fun await(message: String, condition: () -> Boolean) {
            val deadline=SystemClock.uptimeMillis()+90_000L
            while(SystemClock.uptimeMillis()<deadline) {
                if(condition()) return
                SystemClock.sleep(100)
            }
            fail("$message native=${MainHudDiagnostics.native}")
        }
        fun labels(): List<String> {
            val result = mutableListOf<String>()
            inst.runOnMainSync {
                fun semantics(node: SemanticsNode) {
                    result += node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
                    node.children.forEach(::semantics)
                }
                fun view(view: View) {
                    if (view is ViewRootForTest) semantics(view.semanticsOwner.rootSemanticsNode)
                    if (view is ViewGroup) for (i in 0 until view.childCount) view(view.getChildAt(i))
                }
                WindowInspector.getGlobalWindowViews().filter { it.isAttachedToWindow }.forEach(::view)
            }
            return result
        }
        val until = SystemClock.uptimeMillis()+90_000L
        var current = emptyList<String>()
        while (SystemClock.uptimeMillis()<until) {
            current = labels()
            if ("Magic Garden" in current && "Enter Garden" in current && "To-Do Tree" in current &&
                app.mainHud.state.value.transform!=null && MainHudDiagnostics.native.enabled &&
                MainHudDiagnostics.native.synchronized && MainHudDiagnostics.painted) break
            SystemClock.sleep(100)
        }
        assertEquals("Exactly one independent HUD title",1,current.count { it=="Magic Garden" })
        assertEquals("Exactly one native entry control",1,current.count { it=="Enter Garden" })
        assertFalse("Experimental creation stays hidden", "Add Pot" in current)
        assertFalse("Experimental removal stays hidden", "Remove Selected" in current)
        assertTrue("Production compact To-Do panel remains",current.any { it=="To-Do Tree" })
        val pose = checkNotNull(app.mainHud.state.value.transform)
        val native=MainHudDiagnostics.native
        assertTrue("Created and registered in Shared Space",native.created && native.inScene)
        assertTrue("Attachment must be parented under the HUD root",native.attached)
        assertTrue("Native panel must be enabled and refreshed",native.enabled && native.synchronized)
        assertTrue("Converted panel corners must fit the stationary volume",native.insideVolume)
        assertTrue("Native panel scale must match its physical size",native.correctScale)
        assertTrue("Panel must face the player side of the volume",native.forwardFacing)
        assertEquals(MainHudPlacement.WIDTH,native.widthMeters,0.001f)
        assertEquals(MainHudPlacement.HEIGHT,native.heightMeters,0.001f)
        assertTrue("The actual canvas must have measured and painted",MainHudDiagnostics.canvasWidth>0 && MainHudDiagnostics.canvasHeight>0 && MainHudDiagnostics.painted)
        await("The native title target must be ray-hittable without blocking Enter Garden") {
            MainHudDiagnostics.titleRayHit && !MainHudDiagnostics.buttonRayBlocked
        }
        assertTrue(pose.position.x.isFinite() && pose.position.y.isFinite() && pose.position.z.isFinite())
        // Ordinary process publications must not recreate or move the HUD.
        repeat(3) { labels(); SystemClock.sleep(100) }
        assertEquals(pose,app.mainHud.state.value.transform)
        fun click(label: String) {
            await("Native action unavailable: $label") {
                var clicked=false
                inst.runOnMainSync {
                    fun semantics(node: SemanticsNode): Boolean {
                        val text=node.config.getOrElse(SemanticsProperties.Text) { emptyList() }
                        val description=node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
                        if((text.any { it.text==label } || label in description) && node.config.contains(SemanticsActions.OnClick) &&
                            node.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                        return node.children.any(::semantics)
                    }
                    fun view(view: View): Boolean {
                        if(view is ViewRootForTest && semantics(view.semanticsOwner.rootSemanticsNode)) return true
                        if(view is ViewGroup) for(i in 0 until view.childCount) if(view(view.getChildAt(i))) return true
                        return false
                    }
                    clicked=WindowInspector.getGlobalWindowViews().any(::view)
                }
                clicked
            }
        }
        click("Open To-Do Tree")
        click("Collapse To-Do Tree")
        assertEquals("Plant UI updates must not move the HUD",native.position,MainHudDiagnostics.native.position)
        assertEquals("Volume limits must not depend on HUD translation",native.half,MainHudDiagnostics.native.half)
        click("Enter Garden")
        await("HUD must enter Full Space") { context.getSelfSpaceState()==SpaceState.FULL_SPACE }
        click("Back to Workspace")
        await("HUD must return to Shared Space") { context.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        await("HUD must remain natively visible after return") { MainHudDiagnostics.native.enabled && MainHudDiagnostics.native.insideVolume }
        assertEquals(pose,app.mainHud.state.value.transform)
    }
}
