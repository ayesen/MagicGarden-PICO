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
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.timer.TimerPresentation
import com.ivory.magicgardenspatial.ui.timer.components.*
import com.pico.spatial.ui.design.PicoTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/** Real attached Android render fixture; never changes the player's timer or synthesizes spatial input. */
@RunWith(AndroidJUnit4::class)
class ExpandedTimerPanelInstrumentedTest {
    @Test fun expandedBodyIsMeasuredPaintedAndAccessibleAtItsIntendedCanvasSize() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        var host: ViewGroup?=null
        val deadline=SystemClock.uptimeMillis()+30_000
        while(host==null && SystemClock.uptimeMillis()<deadline) {
            inst.runOnMainSync {
                host=WindowInspector.getGlobalWindowViews().filter { it.width>=1520 && it.height>=1040 }
                    .mapNotNull { it.findViewById<ViewGroup>(android.R.id.content) }.firstOrNull()
            }
            if(host==null) SystemClock.sleep(100)
        }
        assertNotNull("A live app window is required",host)
        val actions=CopyOnWriteArrayList<TimerAction>()
        var holder: FrameLayout?=null
        var view: ComposeView?=null
        var width=0; var height=0
        try {
            inst.runOnMainSync {
                val parent=host!!
                val density=parent.resources.displayMetrics.density
                width=(760*density).toInt(); height=(520*density).toInt()
                holder=FrameLayout(parent.context).apply {
                    contentDescription="P0 expanded panel fixture"
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                view=ComposeView(parent.context).apply {
                    setContent { PicoTheme {
                        TimerPanel(TimerPresentation.from(true,TimerSnapshot(TimerPhase.Idle,1_500_000,1_500_000)),
                            null,{}) { actions.add(it) }
                    } }
                }
                holder!!.addView(view,FrameLayout.LayoutParams(width,height))
                parent.addView(holder,ViewGroup.LayoutParams(width,height))
            }
            inst.waitForIdleSync(); SystemClock.sleep(1000); inst.waitForIdleSync()
            val automation=inst.uiAutomation
            automation.serviceInfo=automation.serviceInfo.apply {
                flags=flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            SystemClock.sleep(300)
            fun locate(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                node ?: return null
                if(node.contentDescription?.toString()=="P0 expanded panel fixture") return node
                for(i in 0 until node.childCount) locate(node.getChild(i))?.let { return it }
                return null
            }
            var fixture: AccessibilityNodeInfo?=null
            val displays=automation.windowsOnAllDisplays
            for(i in 0 until displays.size()) for(window in displays.valueAt(i)) {
                if(fixture==null) fixture=locate(window.root)
            }
            assertNotNull("Rendered fixture must be exposed in the real window hierarchy",fixture)
            val frame=Rect().also { fixture!!.getBoundsInScreen(it) }
            fun findLabel(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
                if((node.text?.toString()==text || node.contentDescription?.toString()==text)) return node
                for(i in 0 until node.childCount) node.getChild(i)?.let { findLabel(it,text)?.let { result -> return result } }
                return null
            }
            val labels=listOf("Pomodoro Potato Plant","Back","Collapse","25:00","Ready to Focus","Start")
            val bounds=linkedMapOf<String,Rect>()
            labels.forEach { label ->
                val node=findLabel(fixture!!,label)
                assertNotNull("Missing composed text/control: $label",node)
                val rect=Rect().also { node!!.getBoundsInScreen(it) }
                assertTrue("$label is clipped/zero-sized: $rect",rect.width()>0 && rect.height()>0 && frame.contains(rect))
                bounds[label]=rect
            }
            inst.runOnMainSync {
                assertTrue(view!!.isShown)
                assertEquals(width,view!!.width); assertEquals(height,view!!.height)
                val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                view!!.draw(Canvas(bitmap))
                val countdown=Rect(bounds.getValue("25:00")).apply { offset(-frame.left,-frame.top) }
                var painted=0
                for(y in countdown.top.coerceAtLeast(0) until countdown.bottom.coerceAtMost(height))
                    for(x in countdown.left.coerceAtLeast(0) until countdown.right.coerceAtMost(width)) {
                        val c=bitmap.getPixel(x,y)
                        if(android.graphics.Color.red(c)>180 && android.graphics.Color.green(c)>170 && android.graphics.Color.blue(c)>145) painted++
                    }
                assertTrue("Countdown has bounds but no painted light text pixels",painted>100)
                val directory=app.getExternalFilesDir(null)!!
                File(directory,"p0-expanded-render.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                File(directory,"p0-expanded-bounds.txt").writeText("canvas=$width x $height\n"+bounds.entries.joinToString("\n"))
                bitmap.recycle()
            }
            var start=findLabel(fixture!!,"Start")!!
            while(!start.isClickable && start.parent!=null) start=start.parent
            assertTrue("Start must remain clickable",start.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            inst.waitForIdleSync()
            assertEquals(listOf(TimerAction.Start),actions.toList())
        } finally {
            inst.runOnMainSync { holder?.let { host?.removeView(it) }; view?.disposeComposition() }
        }
    }
}
