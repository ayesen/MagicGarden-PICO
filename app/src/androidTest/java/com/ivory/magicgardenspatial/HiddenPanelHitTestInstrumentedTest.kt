package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.timer.TimerPresentation
import com.ivory.magicgardenspatial.ui.timer.components.TimerPanel
import com.pico.spatial.ui.design.PicoTheme
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Isolated Android/Compose hit-chain test. Not a controller simulation or proof of native ECS gestures. */
@RunWith(AndroidJUnit4::class)
class HiddenPanelHitTestInstrumentedTest {
    @Test fun invisibleCompactCanvasMustNotStealSceneProbePressAndMove() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        var host: ViewGroup?=null
        val deadline=SystemClock.uptimeMillis()+30_000
        while(host==null && SystemClock.uptimeMillis()<deadline) {
            inst.runOnMainSync {
                host=WindowInspector.getGlobalWindowViews().filter { it.isShown && it.isAttachedToWindow && it.width>=1520 }
                    .mapNotNull { it.findViewById<ViewGroup>(android.R.id.content) }.firstOrNull()
            }
            if(host==null) SystemClock.sleep(50)
        }
        assertNotNull(host)
        val overlay=mutableStateOf(false)
        val expanded=mutableStateOf(false)
        val opacity=mutableStateOf(0f)
        val activeHost=mutableStateOf(true)
        val interactive=mutableStateOf(false)
        val presses=AtomicInteger(); val moves=AtomicInteger(); val compactClicks=AtomicInteger()
        var view: ComposeView?=null
        try {
            inst.runOnMainSync {
                view=ComposeView(host!!.context).apply {
                    setContent { PicoTheme {
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while(true) {
                                        val event=awaitPointerEvent()
                                        event.changes.forEach {
                                            if(it.pressed && !it.previousPressed) presses.incrementAndGet()
                                            if(it.pressed && it.position!=it.previousPosition) moves.incrementAndGet()
                                        }
                                    }
                                }
                            })
                            if(overlay.value) TimerPanel(
                                TimerPresentation.from(expanded.value,TimerSnapshot(TimerPhase.Running,1500000,1234567)),
                                null,{},motion=opacity.value,interactive=interactive.value,activeHost=activeHost.value,
                                onExpand={ compactClicks.incrementAndGet() }) { }
                        }
                    } }
                }
                val density=host!!.resources.displayMetrics.density
                host!!.addView(view,ViewGroup.LayoutParams((360*density).toInt(),(112*density).toInt()))
            }
            fun dispatchProbe(drag: Boolean = true) {
                inst.waitForIdleSync(); SystemClock.sleep(1000)
                inst.runOnMainSync {
                    val down=SystemClock.uptimeMillis()
                    val actions=if(drag) listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP) else listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)
                    for((index,action) in actions.withIndex()) {
                        val event=MotionEvent.obtain(down,down+index*20L,action,
                            view!!.width*(if(drag) 0.4f+0.1f*index else 0.5f),view!!.height*0.5f,0).apply { source=InputDevice.SOURCE_TOUCHSCREEN }
                        try { view!!.dispatchTouchEvent(event) } finally { event.recycle() }
                    }
                }
                inst.waitForIdleSync()
            }
            dispatchProbe()
            assertTrue("Control probe must receive press",presses.get()>0)
            assertTrue("Control probe must receive move",moves.get()>0)
            data class Scenario(val name: String,val expanded: Boolean,val alpha: Float,val active: Boolean)
            for((name,isExpanded,alpha,isActive) in listOf(
                Scenario("visible expanded before hiding",true,1f,true),
                Scenario("transparent compact",false,0f,true),
                Scenario("inactive compact",false,1f,false),
                Scenario("inactive expanded",true,1f,false),
                Scenario("transparent expanded",true,0f,true),
                Scenario("visible expanded after reopening",true,1f,true),
                Scenario("hidden expanded after reopening",true,0f,true),
                Scenario("nonactionable compact transition",false,0.5f,true))) {
                presses.set(0); moves.set(0)
                inst.runOnMainSync {
                    overlay.value=true; expanded.value=isExpanded
                    opacity.value=alpha; activeHost.value=isActive
                }
                dispatchProbe()
                assertTrue(name.toString()+" intercepted the scene press",presses.get()>0)
                assertTrue(name.toString()+" intercepted the scene move",moves.get()>0)
                if(!isActive || alpha==0f) inst.runOnMainSync {
                    // Verify actual raster alpha after visible/invisible changes, not just semantics.
                    val bitmap=android.graphics.Bitmap.createBitmap(view!!.width,view!!.height,android.graphics.Bitmap.Config.ARGB_8888)
                    view!!.draw(android.graphics.Canvas(bitmap))
                    for(y in 0 until bitmap.height step 8) for(x in 0 until bitmap.width step 8)
                        assertEquals("Hidden canvas painted an opaque backing: "+name,0,android.graphics.Color.alpha(bitmap.getPixel(x,y)))
                    bitmap.recycle()
                }
            }
            presses.set(0); moves.set(0)
            inst.runOnMainSync { expanded.value=false; opacity.value=1f; activeHost.value=true; interactive.value=true }
            dispatchProbe(drag=false)
            assertEquals("Visible compact action must still work",1,compactClicks.get())
            assertEquals("Compact UI action must not reach the scene probe",0,presses.get())
            assertEquals(0,moves.get())
        } finally { inst.runOnMainSync { view?.let { host?.removeView(it); it.disposeComposition() } } }
    }
}
