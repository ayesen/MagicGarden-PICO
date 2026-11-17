package com.ivory.magicgardenspatial

import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenInputDiagnostics
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Same probe is built/run against old and replacement assets. No timer/task/reward commands. */
@RunWith(AndroidJUnit4::class)
class PlantLoadingBenchmarkInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private fun nodes():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(n:SemanticsNode) {result+=n;n.children.forEach(::tree)}
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        }
        return result
    }
    private fun label(n:SemanticsNode,text:String)=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
        text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun await(message:String,condition:()->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+120_000
        while(SystemClock.elapsedRealtime()<deadline) {if(condition()) return;SystemClock.sleep(25)}
        fail(message)
    }
    private fun click(text:String) {
        await("Enabled native action: $text") {
            val n=nodes().firstOrNull {label(it,text) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
            var accepted=false
            if(n!=null) inst.runOnMainSync {accepted=n.config[SemanticsActions.OnClick].action?.invoke()==true}
            accepted
        }
    }
    @Test fun coldProcessMenuModelsAndNativePlantUi() {
        val origin=Process.getStartElapsedRealtime()
        val result=JSONObject().put("pid",Process.myPid()).put("processStartMonoMs",origin)
        val context=inst.targetContext
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Main Menu native visibility") {MainHudDiagnostics.native.enabled && nodes().any {label(it,"Enter Garden")}}
        result.put("menuMs",SystemClock.elapsedRealtime()-origin)
        var treeAt:Long?=null;var clockAt:Long?=null
        await("Both attached plant models") {
            inst.runOnMainSync {
                val scene=GardenInputDiagnostics.scene?.get()
                if(treeAt==null && scene?.plantRoot(SpatialObjectType.TODO_TREE)!=null) treeAt=SystemClock.elapsedRealtime()-origin
                if(clockAt==null && scene?.plantRoot(SpatialObjectType.TOMATO_CLOCK)!=null) clockAt=SystemClock.elapsedRealtime()-origin
            }
            treeAt!=null && clockAt!=null
        }
        result.put("treeAttachedMs",treeAt).put("clockAttachedMs",clockAt)
        fun tap(type:SpatialObjectType) {inst.runOnMainSync {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            val root=checkNotNull(scene.plantRoot(type));assertTrue(root.enabled)
            scene.dispatchPlantPress();scene.dispatchPlantTap(root)
        }}
        val todoStart=SystemClock.elapsedRealtime()
        tap(SpatialObjectType.TODO_TREE)
        await("Editable task control") {nodes().any {it.config.contains(SemanticsActions.SetText) && !it.config.contains(SemanticsProperties.Disabled)}}
        val field=nodes().first {it.config.contains(SemanticsActions.SetText) && !it.config.contains(SemanticsProperties.Disabled)}
        inst.runOnMainSync {assertTrue(field.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString("Loading probe draft")))}
        await("Native draft response") {nodes().any {it.config.getOrElse(SemanticsProperties.EditableText) {AnnotatedString("")}.text=="Loading probe draft"}}
        result.put("todoUiMs",SystemClock.elapsedRealtime()-origin).put("todoTapResponseMs",SystemClock.elapsedRealtime()-todoStart)
        click("Collapse To-Do Tree")
        val clockStart=SystemClock.elapsedRealtime()
        tap(SpatialObjectType.TOMATO_CLOCK)
        await("Native Pomodoro panel") {nodes().any {label(it,"Pomodoro Potato Plant")} && nodes().any {label(it,"Collapse") && it.config.contains(SemanticsActions.OnClick)}}
        click("Collapse")
        result.put("pomodoroUiMs",SystemClock.elapsedRealtime()-origin).put("pomodoroTapResponseMs",SystemClock.elapsedRealtime()-clockStart)
        android.util.Log.i("MagicGardenBenchmark","PLANT_LOADING_RESULT $result")
        println("PLANT_LOADING_RESULT $result")
    }
}
