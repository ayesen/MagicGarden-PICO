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
            fail("$message button=${MenuProbe.position} shown=${MenuProbe.enabled}")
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
        // v1.1: the menu panel was replaced by the system button with a compact menu (kept open here by the runner).
        val until = SystemClock.uptimeMillis()+90_000L
        var current = emptyList<String>()
        while (SystemClock.uptimeMillis()<until) {
            current = labels()
            if ("Enter Garden" in current && "To-Do Tree" in current && MenuProbe.enabled && MenuProbe.position!=null) break
            SystemClock.sleep(100)
        }
        assertEquals("Exactly one native entry control",1,current.count { it=="Enter Garden" })
        assertFalse("Experimental creation stays hidden", "Add Pot" in current)
        assertFalse("Experimental removal stays hidden", "Remove Selected" in current)
        assertTrue("Production compact To-Do panel remains",current.any { it=="To-Do Tree" })
        val button=checkNotNull(MenuProbe.entry)
        assertTrue("The system button and its menu are shown in the Workspace",button.shown() && button.menuShown())
        assertTrue("The button has its native tap and grab target",button.native())
        val place=checkNotNull(MenuProbe.position)
        assertTrue(place.x.isFinite() && place.y.isFinite() && place.z.isFinite())
        // Ordinary process publications must not recreate or move the button.
        repeat(3) { labels(); SystemClock.sleep(100) }
        assertSame(button,MenuProbe.entry);assertEquals(place,MenuProbe.position)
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
        assertEquals("Plant UI updates must not move the button",place,MenuProbe.position)
        click("Enter Garden")
        await("The app must enter Full Space") { context.getSelfSpaceState()==SpaceState.FULL_SPACE }
        await("The Workspace button is not shown in the garden") { !button.shown() } // hidden by the next presentation pass
        click("Back to Workspace")
        await("The app must return to Shared Space") { context.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        await("The button must be shown again after the return") { MenuProbe.enabled }
        assertEquals(place,MenuProbe.position)
    }
}
