package com.ivory.magicgardenspatial

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.timer.TimerPresentation
import com.ivory.magicgardenspatial.ui.timer.components.*
import com.pico.spatial.ui.design.PicoTheme
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PomodoroHeaderStatesInstrumentedTest {
    @Test fun headerAndActionBoundsStayFixedAndDisabledControlsAreGreyAndInert() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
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
        val state=mutableStateOf(TimerSnapshot(TimerPhase.Idle,1500000,1500000,null))
        val actions=CopyOnWriteArrayList<TimerAction>(); val collapses=AtomicInteger()
        var holder: FrameLayout?=null; var view: ComposeView?=null
        var density=1f
        try {
            inst.runOnMainSync {
                density=host!!.resources.displayMetrics.density
                holder=FrameLayout(host!!.context).apply {
                    contentDescription="Header state fixture"
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                view=ComposeView(host!!.context).apply {
                    setContent { PicoTheme {
                        TimerPanel(TimerPresentation.from(true,state.value),null,{ collapses.incrementAndGet() }) { actions.add(it) }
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
                inst.waitForIdleSync(); automation.clearCache()
                val displays=automation.windowsOnAllDisplays
                for(i in 0 until displays.size()) for(window in displays.valueAt(i))
                    find(window.root) { it.contentDescription?.toString()=="Header state fixture" }?.let { return it }
                throw AssertionError("Fixture missing")
            }
            fun label(text: String): AccessibilityNodeInfo {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    find(fixture()) { (it.text?.toString()==text || it.contentDescription?.toString()==text) }?.let { return it }
                    SystemClock.sleep(100)
                }
                throw AssertionError("Missing visible label: "+text)
            }
            fun control(text: String): AccessibilityNodeInfo {
                var node=label(text)
                while(node.parent!=null && node.isEnabled && !node.isClickable && node.className?.toString()!="android.widget.Button")
                    node=node.parent
                return node
            }
            fun localBounds(node: AccessibilityNodeInfo): Rect {
                val frame=Rect().also { fixture().getBoundsInScreen(it) }
                val rect=Rect().also { node.getBoundsInScreen(it) }
                assertTrue("Clipped control "+node.text,rect.width()>0 && rect.height()>0 && frame.contains(rect))
                return rect.apply { offset(-frame.left,-frame.top) }
            }
            data class Scenario(val name: String,val snapshot: TimerSnapshot,val enabled: Map<String,Boolean>)
            val scenarios=listOf(
                Scenario("selection",TimerSnapshot(TimerPhase.Idle,1500000,1500000,null),emptyMap()),
                Scenario("break-options",TimerSnapshot(TimerPhase.Idle,1500000,1500000,null,PomodoroPage.BreakOptions),mapOf("Back" to true)),
                Scenario("ready",TimerSnapshot(TimerPhase.Idle,1500000,1500000),mapOf("Back" to true,"Start" to true)),
                Scenario("running",TimerSnapshot(TimerPhase.Running,1500000,1234567),mapOf("Back" to false,"Stop" to true)),
                Scenario("paused",TimerSnapshot(TimerPhase.Paused,1500000,1234567),mapOf("Back" to true,"Start" to true)),
                Scenario("completed",TimerSnapshot(TimerPhase.Completed,1500000,0),mapOf("Back" to true,"Start" to true)),
            )
            val restScenarios=listOf(
                Scenario("rest-ready",TimerSnapshot(TimerPhase.Idle,300000,300000,SessionType.ShortBreak),mapOf("Back" to true,"Start" to true)),
                Scenario("rest-running",TimerSnapshot(TimerPhase.Running,900000,123456,SessionType.LongBreak),mapOf("Back" to false,"Stop" to true)))
            val header=linkedMapOf<String,Rect>(); val buttons=linkedMapOf<String,Rect>(); val report=StringBuilder()
            for(scenario in scenarios+restScenarios) {
                inst.runOnMainSync { state.value=scenario.snapshot }
                inst.waitForIdleSync(); SystemClock.sleep(1200)
                for((text,enabled) in scenario.enabled+("Collapse" to true)) {
                    val deadline=SystemClock.uptimeMillis()+6000
                    var node=control(text)
                    while(node.isEnabled!=enabled && SystemClock.uptimeMillis()<deadline) {
                        SystemClock.sleep(100); node=control(text)
                    }
                    assertEquals(scenario.name+" "+text+" enabled",enabled,node.isEnabled)
                    val rect=localBounds(node)
                    if(text in listOf("Back","Collapse")) {
                        assertEquals((148*density).toInt(),rect.width())
                        assertEquals((48*density).toInt(),rect.height())
                        header[text]?.let { assertEquals(text+" moved in "+scenario.name,it,rect) } ?: run { header[text]=rect }
                    } else buttons["primary"]?.let { assertEquals("Primary action moved in "+scenario.name,it,rect) } ?: run { buttons["primary"]=rect }
                    report.append(scenario.name+" "+text+" "+rect+" enabled="+enabled+"\n")
                    val actionCount=actions.size; val collapseCount=collapses.get()
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    inst.waitForIdleSync()
                    if(!enabled) {
                        assertEquals("Disabled "+text+" fired",actionCount,actions.size)
                        assertEquals(collapseCount,collapses.get())
                        assertFalse("Disabled control still exposes a click action",node.actionList.any { it.id==AccessibilityNodeInfo.ACTION_CLICK })
                        inst.runOnMainSync {
                            val bitmap=Bitmap.createBitmap(view!!.width,view!!.height,Bitmap.Config.ARGB_8888)
                            view!!.draw(Canvas(bitmap))
                            val color=bitmap.getPixel(rect.centerX(),rect.top+(6*density).toInt())
                            assertEquals("Disabled fill must be neutral grey",android.graphics.Color.red(color),android.graphics.Color.green(color))
                            assertEquals(android.graphics.Color.green(color),android.graphics.Color.blue(color))
                            assertTrue("Disabled fill shade changed",kotlin.math.abs(android.graphics.Color.red(color)-69)<=3)
                            bitmap.recycle()
                        }
                    } else if(text=="Collapse") assertEquals(collapseCount+1,collapses.get())
                    else assertEquals("Enabled "+text+" did not fire",actionCount+1,actions.size)
                }
                if(scenario.snapshot.page==PomodoroPage.Selection)
                    assertNull("Root Back must be absent, not disabled",find(fixture()) { it.contentDescription?.toString()=="Back" || it.text?.toString()=="<" })
                val title=localBounds(label(if(scenario.snapshot.page==PomodoroPage.BreakOptions) "Set your relax timer" else "Pomodoro Potato Plant"))
                assertTrue("Title must be below the toolbar",title.top>=header.getValue("Collapse").bottom+(8*density).toInt())
                assertTrue("Page title must be larger than the old 28sp title",title.height()>(28*density).toInt())
                header["title"]?.let {
                    assertEquals("Title center moved",it.centerX(),title.centerX())
                    assertEquals("Title vertical position moved",it.top,title.top)
                    assertEquals(it.height(),title.height())
                } ?: run { header["title"]=title }
                for(removed in listOf("Pause","Resume","Reset"))
                    assertNull("Old control still visible: "+removed,find(fixture()) { it.text?.toString()==removed })
                if(scenario.snapshot.page==PomodoroPage.Timer) {
                    val rest=scenario.snapshot.sessionType!=SessionType.Focus
                    val caption=when(scenario.snapshot.phase) {
                        TimerPhase.Idle -> if(rest) "Ready to Rest" else "Ready to Focus"
                        TimerPhase.Running -> if(rest) "Resting" else "Focusing"
                        TimerPhase.Paused -> "Focus interrupted - ready to continue"
                        TimerPhase.Completed -> "Focus complete"
                    }
                    val captionRect=localBounds(label(caption))
                    inst.runOnMainSync {
                        val bitmap=Bitmap.createBitmap(view!!.width,view!!.height,Bitmap.Config.ARGB_8888)
                        view!!.draw(Canvas(bitmap))
                        val expected=if(rest) 0xFF8DBDD3.toInt() else 0xFFE78772.toInt()
                        var colored=0
                        for(y in captionRect.top until captionRect.bottom) for(x in captionRect.left until captionRect.right)
                            if(bitmap.getPixel(x,y)==expected) colored++
                        assertTrue("Mode/status caption color missing: "+scenario.name,colored>20)
                        val primary=buttons.getValue("primary")
                        val fill=bitmap.getPixel(primary.centerX(),primary.top+(6*density).toInt())
                        assertEquals("Primary button background changed",0xFFEFCB80.toInt(),fill)
                        bitmap.recycle()
                    }
                }
                inst.runOnMainSync {
                    val bitmap=Bitmap.createBitmap(view!!.width,view!!.height,Bitmap.Config.ARGB_8888)
                    view!!.draw(Canvas(bitmap))
                    java.io.File(app.getExternalFilesDir(null),"header-"+scenario.name+".png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG,100,it)
                    }
                    bitmap.recycle()
                }
            }
            java.io.File(app.getExternalFilesDir(null),"header-state-bounds.txt").writeText(report.toString())
        } finally { inst.runOnMainSync { holder?.let { host?.removeView(it) }; view?.disposeComposition() } }
    }
}
