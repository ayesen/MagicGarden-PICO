package com.ivory.magicgardenspatial

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.timer.*
import com.ivory.magicgardenspatial.ui.timer.components.*
import com.pico.spatial.ui.design.PicoTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual attached render/semantics fixture; uses a local fake-clock timer, never the player's session/input. */
@RunWith(AndroidJUnit4::class)
class SessionUxInstrumentedTest {
    @Test fun renderedSessionNavigationControlsAndCompactExpansionPreserveSession() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        var host: ViewGroup?=null
        val until=SystemClock.uptimeMillis()+30_000
        while(host==null && SystemClock.uptimeMillis()<until) {
            inst.runOnMainSync {
                host=WindowInspector.getGlobalWindowViews().filter { it.isShown && it.isAttachedToWindow && it.width>=1520 && it.height>=1040 }
                    .mapNotNull { it.findViewById<ViewGroup>(android.R.id.content) }.firstOrNull()
            }
            if(host==null) SystemClock.sleep(50)
        }
        assertNotNull(host)
        var now=0L
        val restoredIdle=TimerSnapshot(TimerPhase.Idle,1500000,1500000,SessionType.Focus)
        val timer=PomodoroTimer(MonotonicClock { now },restored=restoredIdle)
        val snapshot=mutableStateOf(timer.snapshot())
        val expanded=mutableStateOf(true)
        var holder: FrameLayout?=null; var view: ComposeView?=null
        try {
            inst.runOnMainSync {
                val density=host!!.resources.displayMetrics.density
                holder=FrameLayout(host!!.context).apply {
                    contentDescription="Session UX fixture"
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                view=ComposeView(host!!.context).apply {
                    setContent { PicoTheme {
                        TimerPanel(TimerPresentation.from(expanded.value,snapshot.value),null,{ expanded.value=false },
                            page=SessionNavigation.page(snapshot.value),
                            onExpand={ expanded.value=true }) { action ->
                            when(action) {
                                TimerAction.BreakOptions -> timer.showBreakOptions()
                                TimerAction.Selection -> timer.back()
                                TimerAction.Focus -> timer.select(SessionType.Focus)
                                TimerAction.ShortBreak -> timer.select(SessionType.ShortBreak)
                                TimerAction.LongBreak -> timer.select(SessionType.LongBreak)
                                TimerAction.Start -> timer.start()
                                TimerAction.Stop -> timer.stop()
                                TimerAction.Back -> timer.back()
                            }
                            snapshot.value=timer.snapshot()
                        }
                    } }
                }
                holder!!.addView(view,FrameLayout.LayoutParams((760*density).toInt(),(520*density).toInt()))
                host!!.addView(holder,ViewGroup.LayoutParams((760*density).toInt(),(520*density).toInt()))
            }
            val automation=inst.uiAutomation
            automation.serviceInfo=automation.serviceInfo.apply {
                flags=flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo)->Boolean): AccessibilityNodeInfo? {
                node ?: return null
                if(matches(node)) return node
                for(i in 0 until node.childCount) find(node.getChild(i),matches)?.let { return it }
                return null
            }
            fun fixture(): AccessibilityNodeInfo {
                inst.waitForIdleSync(); SystemClock.sleep(120)
                val deadline=SystemClock.uptimeMillis()+3000
                while(SystemClock.uptimeMillis()<deadline) {
                    // PICO virtual-display accessibility events may leave old nodes cached.
                    // Public API 34+, project minSdk 35; this only refreshes test-side inspection.
                    automation.clearCache()
                    val displays=automation.windowsOnAllDisplays
                    for(i in 0 until displays.size()) for(window in displays.valueAt(i))
                        find(window.root) { it.contentDescription?.toString()=="Session UX fixture" }?.let { return it }
                    SystemClock.sleep(100)
                }
                throw AssertionError("Fixture missing")
            }
            fun label(text: String): AccessibilityNodeInfo {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    val root=fixture()
                    // Clickable compact charm merges caption/countdown into one accessibility node.
                    val node=find(root) {
                        val value=it.text?.toString() ?: ""
                        value==text || it.contentDescription?.toString()==text ||
                            ((text.contains(":") || text=="Complete") && value.contains(text))
                    }
                    if(node!=null) {
                        val bounds=Rect().also { node.getBoundsInScreen(it) }
                        val frame=Rect().also { root.getBoundsInScreen(it) }
                        assertTrue("Clipped/empty "+text,bounds.width()>0 && bounds.height()>0 && frame.contains(bounds))
                        return node
                    }
                    SystemClock.sleep(100)
                }
                val dump=StringBuilder()
                fun dumpNode(node: AccessibilityNodeInfo?, depth: Int) {
                    if(node==null) return
                    dump.append(" ".repeat(depth)).append("text=").append(node.text)
                        .append(" description=").append(node.contentDescription).append(" clickable=").append(node.isClickable).append("\n")
                    for(i in 0 until node.childCount) dumpNode(node.getChild(i),depth+1)
                }
                dumpNode(fixture(),0)
                java.io.File(app.getExternalFilesDir(null),"2d2-session-hierarchy.txt").writeText(dump.toString())
                throw AssertionError("Missing: "+text+" snapshot="+snapshot.value+" expanded="+expanded.value+" hierarchy="+dump)
            }
            fun click(text: String) {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    var node=label(text)
                    while(!node.isClickable && node.parent!=null) node=node.parent
                    if(node.isClickable && node.isEnabled) {
                        assertTrue(text+" click failed",node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        inst.waitForIdleSync()
                        return
                    }
                    SystemClock.sleep(100)
                }
                throw AssertionError(text+" must be enabled; snapshot="+snapshot.value)
            }
            fun assertDisabled(text: String) {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    var node=label(text)
                    while(node.isEnabled && !node.isClickable && node.parent!=null) node=node.parent
                    if(!node.isEnabled) return
                    SystemClock.sleep(100)
                }
                fail(text+" remained enabled")
            }
            label("Pomodoro Potato Plant"); label("25:00"); label("Start"); label("Back")
            assertEquals(restoredIdle,snapshot.value)
            click("Collapse"); inst.runOnMainSync { expanded.value=true }
            label("25:00"); assertEquals(restoredIdle,snapshot.value)
            click("Back"); label("Focus"); label("Rest")
            click("Rest"); label("Set your relax timer"); label("5 Min"); label("15 Min")
            val picker=snapshot.value
            click("Collapse"); inst.runOnMainSync { expanded.value=true }
            label("5 Min"); label("15 Min"); assertEquals(picker,snapshot.value)
            click("5 Min"); label("05:00"); label("Ready to Rest")
            click("Start"); assertDisabled("Back"); label("Stop")
            inst.runOnMainSync { now+=1234; snapshot.value=timer.snapshot() }
            val runningRest=snapshot.value
            click("Collapse"); click("04:59"); assertEquals(runningRest,snapshot.value)
            click("Stop"); label("05:00"); label("Start"); label("Back")
            assertEquals(TimerPhase.Idle,snapshot.value.phase)
            val stopped=snapshot.value
            click("Collapse"); inst.runOnMainSync { expanded.value=true }
            label("05:00"); assertEquals(stopped,snapshot.value)
            click("Back"); label("5 Min"); label("15 Min")
            click("Back"); label("Focus"); label("Rest")
            click("Focus"); label("25:00"); label("Ready to Focus")
            click("Start"); label("Stop"); assertDisabled("Back")
            click("Stop"); label("25:00"); label("Start")
            click("Back"); label("Rest"); click("Rest"); click("15 Min")
            label("15:00"); click("Start")
            inst.runOnMainSync { now+=900000; snapshot.value=timer.snapshot() }
            label("00:00"); label("Rest complete"); label("Start"); label("Back")
            val complete=snapshot.value
            click("Collapse"); click("Complete"); assertEquals(complete,snapshot.value)
            click("Start"); label("15:00"); label("Stop"); assertDisabled("Back")
            click("Stop"); click("Back"); label("5 Min"); label("15 Min")
        } finally {
            inst.runOnMainSync { holder?.let { host?.removeView(it) }; view?.disposeComposition() }
        }
    }
}
