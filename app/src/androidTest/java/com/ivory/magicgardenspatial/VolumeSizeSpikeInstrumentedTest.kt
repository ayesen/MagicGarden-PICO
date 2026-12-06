package com.ivory.magicgardenspatial

import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.developer.VolumeSizeSpike
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 feasibility probe (V1.1-FEASIBILITY.md section 1): what the Shared volume does when its size
 * constraints change at runtime. A measurement, not a regression test: it records what the emulator does
 * (tag MagicGardenVolume, VOLUME_PROBE lines). Run only with [IsolatedUiProfileRunner] on emulator-5554.
 */
@RunWith(AndroidJUnit4::class)
class VolumeSizeSpikeInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private fun roots():List<View> {
        val result=mutableListOf<View>()
        inst.runOnMainSync {
            fun view(v:View) {if(v is ViewRootForTest) result+=v;if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))}
            WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        };return result
    }
    private fun present(label:String):Boolean {
        var found=false
        val views=roots()
        inst.runOnMainSync {
            fun tree(node:SemanticsNode) {
                if(node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label}) found=true
                node.children.forEach(::tree)
            }
            views.forEach {tree((it as ViewRootForTest).semanticsOwner.rootSemanticsNode)}
        };return found
    }
    private fun measure(reason:String):String {
        var line=""
        inst.runOnMainSync {line=VolumeSizeSpike.report(reason)}
        val sizes=roots().map {"${it.width}x${it.height}"}
        val config=context.resources.configuration
        Log.i("MagicGardenVolume","VOLUME_PROBE reason=$reason views=$sizes appConfigDp=${config.screenWidthDp}x${config.screenHeightDp} $line")
        return line
    }
    private fun half(line:String)=line.substringAfter("half=(").substringBefore(")")
    /** Polls for up to [seconds]; returns the last report and logs each change of the measured volume. */
    private fun settle(reason:String,seconds:Int):String {
        var last=measure("$reason:start")
        val until=SystemClock.uptimeMillis()+seconds*1000L
        while(SystemClock.uptimeMillis()<until) {
            SystemClock.sleep(250)
            var now="";inst.runOnMainSync {now=VolumeSizeSpike.reporter?.invoke() ?: ""}
            if(half(now)!=half(last)) {Log.i("MagicGardenVolume","VOLUME_PROBE_CHANGE reason=$reason atMs=${SystemClock.uptimeMillis()} half=${half(now)}");last=now}
        }
        return measure("$reason:end")
    }

    @Test fun volumeSizeChangesAtRuntimeProbe() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-clone-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        val until=SystemClock.uptimeMillis()+120_000
        while(!present("Enter Garden") && SystemClock.uptimeMillis()<until) SystemClock.sleep(200)
        assertTrue("Workspace did not open",present("Enter Garden"))
        SystemClock.sleep(6000)
        val shipped=settle("shipped",2)
        assertTrue("No Shared scene report: $shipped",shipped.startsWith("half=("))
        val activity:Context=roots().first().context
        // 1. Constraints only (Modifier.windowConstraints): smaller, then back.
        for(preset in listOf(VolumeSizeSpike.presets[1],VolumeSizeSpike.presets[2])) {
            inst.runOnMainSync {VolumeSizeSpike.selected.value=preset}
            settle("constraints:${preset.name}",4)
        }
        // 2. Constraints first, then the direct resize request once the new limits are applied.
        val sizes=listOf(VolumeSizeSpike.Preset("1900",1900,1900,1300),VolumeSizeSpike.Preset("1500",1500,1500,1000),
            VolumeSizeSpike.Preset("1200x1500",1200,1500,1000),VolumeSizeSpike.Preset("1000",1000,1000,800),
            VolumeSizeSpike.Preset("600",600,600,600),VolumeSizeSpike.Preset("2500",2500,2400,1600),
            VolumeSizeSpike.Preset("3200",3200,3000,2200),VolumeSizeSpike.Preset("2500 again",2500,2400,1600))
        for(preset in sizes) {
            inst.runOnMainSync {VolumeSizeSpike.selected.value=preset}
            SystemClock.sleep(1500)
            val sent=SystemClock.uptimeMillis()
            inst.runOnMainSync {VolumeSizeSpike.forceResize(activity,preset)}
            Log.i("MagicGardenVolume","VOLUME_PROBE_SENT preset=${preset.name} atMs=$sent")
            settle("force:${preset.name}",5)
        }
        // 3. Back to the shipped rule.
        inst.runOnMainSync {VolumeSizeSpike.selected.value=null}
        settle("off",6)
    }
}
