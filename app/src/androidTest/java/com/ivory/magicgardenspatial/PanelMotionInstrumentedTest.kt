package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.ui.timer.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import androidx.compose.runtime.snapshots.Snapshot

@RunWith(AndroidJUnit4::class)
class PanelMotionInstrumentedTest {
    @Test fun sequentialHandoffReversalAndSteadyRecompositionNeverFlashOrEnableMidMotion() {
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
        val requested=mutableStateOf(PanelSurface.Hidden)
        val tick=mutableStateOf(0)
        val frames=CopyOnWriteArrayList<PanelMotion>()
        var view: ComposeView?=null
        val frameClock=BroadcastFrameClock()
        val testScope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate+frameClock)
        val recomposer=Recomposer(testScope.coroutineContext)
        var frameTime=0L
        try {
            inst.runOnMainSync {
                testScope.launch { recomposer.runRecomposeAndApplyChanges() }
                view=ComposeView(host!!.context).apply {
                    setParentCompositionContext(recomposer)
                    setContent {
                        val observedTick=tick.value
                        val frame=rememberPanelMotion(requested.value)
                        SideEffect { if(observedTick>=0) frames.add(frame) }
                        // Exercise an actual painted layer, as the production attachment does.
                        Box(Modifier.fillMaxSize().graphicsLayer {
                            alpha=frame.progress; scaleX=PanelMotionPolicy.scale(frame.progress); scaleY=scaleX
                        }.background(Color.Red))
                    }
                }
                host!!.addView(view,ViewGroup.LayoutParams(100,100))
            }
            inst.waitForIdleSync()
            SystemClock.sleep(200)
            fun settle(surface: PanelSurface) {
                val until=SystemClock.uptimeMillis()+20_000
                while(SystemClock.uptimeMillis()<until) {
                    val frame=frames.lastOrNull()
                    if(frame?.surface==surface && (if(surface==PanelSurface.Hidden) frame.progress==0f else frame.interactive)) return
                    inst.runOnMainSync {
                        Snapshot.sendApplyNotifications()
                        frameTime+=40_000_000L
                        frameClock.sendFrame(frameTime)
                    }
                    SystemClock.sleep(5)
                }
                fail("Transition stuck: "+frames.lastOrNull())
            }
            inst.runOnMainSync { requested.value=PanelSurface.Expanded }
            settle(PanelSurface.Expanded)
            assertTrue(frames.any { it.progress>0f && it.progress<1f })
            assertTrue(frames.filter { it.progress>0f && it.progress<0.999f }.none { it.interactive })
            val start=frames.size
            inst.runOnMainSync { tick.value++ }
            inst.runOnMainSync {
                Snapshot.sendApplyNotifications()
                frameTime+=40_000_000L; frameClock.sendFrame(frameTime)
            }
            inst.waitForIdleSync()
            assertTrue(frames.drop(start).all { it.progress==1f && it.surface==PanelSurface.Expanded })
            val closing=frames.size
            inst.runOnMainSync { requested.value=PanelSurface.Compact }
            settle(PanelSurface.Compact)
            val handoff=frames.drop(closing)
            assertTrue(handoff.any { it.surface==PanelSurface.Expanded && it.progress<1f })
            assertTrue(handoff.first { it.surface==PanelSurface.Compact }.progress<0.1f)
            inst.runOnMainSync { requested.value=PanelSurface.Hidden }
            repeat(4) {
                inst.runOnMainSync {
                    Snapshot.sendApplyNotifications()
                    frameTime+=40_000_000L; frameClock.sendFrame(frameTime)
                }
                SystemClock.sleep(5)
            }
            inst.runOnMainSync { requested.value=PanelSurface.Expanded }
            settle(PanelSurface.Expanded)
            inst.runOnMainSync { requested.value=PanelSurface.Hidden }
            settle(PanelSurface.Hidden)
        } finally { inst.runOnMainSync { view?.let { host?.removeView(it); it.disposeComposition() }; recomposer.cancel(); testScope.cancel() } }
    }
}
