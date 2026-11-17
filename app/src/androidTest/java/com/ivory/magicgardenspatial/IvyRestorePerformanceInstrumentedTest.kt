package com.ivory.magicgardenspatial

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.container.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

class IvyRestorePerformanceRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val dir=File(context.cacheDir,"ui-qa-ivy-restore-${UUID.randomUUID()}").apply {check(mkdir())}
        val source=File(File(context.cacheDir,"ivy-restore-performance-source.txt").readText()).canonicalFile
        check(source.name.startsWith("ui-qa-ivy-restore-") && source.parentFile==context.cacheDir.canonicalFile)
        source.listFiles()!!.filter {it.isFile}.forEach {it.copyTo(File(dir,it.name))}
        return dir
    }
}
class IvyRestorePerformanceSeedRunner:IsolatedUiProfileRunner() {
    override fun profile(context:Context):File {
        val dir=File(context.cacheDir,"ui-qa-ivy-restore-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-") && !it.name.startsWith("ivy-strokes-")}
            ?.forEach {it.copyTo(File(dir,it.name))}
        val profiles=DeveloperProfileFiles(context.filesDir);val active=profiles.directory(profiles.selected())
        DeveloperProfileFiles.names.filterNot {it.startsWith("ivy-strokes-")}.forEach {name ->File(active,name).takeIf {it.exists()}?.copyTo(File(dir,name),overwrite=true)}
        File(context.cacheDir,"ivy-restore-performance-source.txt").writeText(dir.canonicalPath)
        return dir
    }
}

/** No CRUD/input/erase: repeat cold process launches of the exact same copied accepted QA save. */
@RunWith(AndroidJUnit4::class)
class IvyRestorePerformanceInstrumentedTest {
    @Test fun coldRestoreTimeline() {
        val inst=InstrumentationRegistry.getInstrumentation();val context=inst.targetContext
        val app=context.applicationContext as SpatialApplication
        check(app.filesDir.name.startsWith("ui-qa-ivy-restore-"))
        val origin=android.os.Process.getStartElapsedRealtime()
        fun now()=SystemClock.elapsedRealtime()-origin
        fun main(f:()->Boolean):Boolean {var b=false;inst.runOnMainSync {b=f()};return b}
        fun click(text:String):Boolean=main {
            fun node(n:SemanticsNode):Boolean {
                val match=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text}
                if(match && n.config.contains(SemanticsActions.OnClick) && !n.config.contains(SemanticsProperties.Disabled))
                    return n.config[SemanticsActions.OnClick].action?.invoke()==true
                return n.children.any(::node)
            }
            fun view(v:View):Boolean {
                if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                return v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))}
            }
            WindowInspector.getGlobalWindowViews().any(::view)
        }
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        val result=JSONObject().put("pid",android.os.Process.myPid()).put("processStartMonoMs",origin)
        var entered=false;var complete=false;var expectedLeaves=0
        val end=SystemClock.elapsedRealtime()+240_000
        while(SystemClock.elapsedRealtime()<end && !complete) {
            if(!entered && click("Enter Garden")) {entered=true;result.put("enterActionMs",now())}
            main {
                val s=RoomIvySession.current
                if(s!=null && context.getSelfSpaceState()==SpaceState.FULL_SPACE) {
                    val saved=s.savedStatus()
                    val count=saved?.snapshot?.strokes?.size ?: 0
                    if(RoomGardenScene.livePlants.get()>=2 && !result.has("fullReadyMs")) result.put("fullReadyMs",now())
                    if(saved?.ready==true && !result.has("storeMs")) result.put("storeMs",now()).put("savedCount",count)
                        .put("fileReadMs",saved.readNanos/1e6).put("fileValidationMs",saved.validationNanos/1e6)
                    if(s.trackedWalls().isNotEmpty() && !result.has("firstWallMs")) result.put("firstWallMs",now())
                    if(InstrumentationRegistry.getArguments().getString("seed")=="true" && s.trackedWalls().size>=18 && count==0) {
                        val walls=s.trackedWalls()
                        val hit=walls.values.mapNotNull {w->w.hit(SurfaceRay(SurfacePoint(0f,2.5f,0f),SurfacePoint(0f,0f,-1f)))?.let {w to it}}
                            .minBy {it.second.distance}
                        val wall=hit.first
                        val ids=1L..minOf(3,IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit).toLong()
                        for(id in ids) {
                            val points=(0..150).map {i ->
                                val t=i/150f
                                val stage=SurfacePoint((id-2)*.65f+.12f*kotlin.math.sin(t*6.28f),2.12f+t*.7f,hit.second.point.z)
                                val local=wall.pose.toLocal(stage);val a=wall.local.vertices.first()
                                local-wall.normal*((local-a).dot(wall.normal))
                            }
                            val normal=wall.normal*(if(wall.normal.dot(wall.pose.toLocal(SurfacePoint(0f,1.6f,0f))-points.first())<0) -1f else 1f)
                            val path=IvyPath(id,wall.id,points,outwardNormal=normal)
                            check(IvyStemGeometry.create(path,wall)!=null);s.drawing.restoreCompleted(path)
                        }
                        result.put("seeded",true)
                    }
                    if(count>0 && s.restoredCount()==count && !result.has("resolvedMs")) result.put("resolvedMs",now())
                    if(s.renderedLines()>0 && !result.has("firstStemMs")) result.put("firstStemMs",now())
                    val leaves=s.leafStats()
                    // Seed mode: latch only at the full seed count (a partial persisted count could latch too few leaves).
                    if(expectedLeaves==0 && count>0 && s.stemSources().size==count &&
                        (InstrumentationRegistry.getArguments().getString("seed")!="true" || count==minOf(3,IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit)))
                        expectedLeaves=s.stemSources().sumOf {IvyLeafPlan.create(it).size}
                    if(leaves.second>0 && !result.has("firstLeafMs")) result.put("firstLeafMs",now())
                    complete=count>0 && s.completeStems()==count && leaves.first && expectedLeaves>0 && leaves.second==expectedLeaves && leaves.second==leaves.third &&
                        (InstrumentationRegistry.getArguments().getString("seed")!="true" || count==minOf(3,IvyCapacityPolicy.resolve(app.productivityRewards.state.value,true).limit))
                    if(complete) result.put("completeMs",now()).put("leafCount",leaves.second)
                };false
            }
            SystemClock.sleep(50)
        }
        assertTrue("All accepted QA strokes must restore fully",complete)
        if(InstrumentationRegistry.getArguments().getString("seed")=="true") {
            kotlinx.coroutines.runBlocking {app.developerProfiles.services.value.ivy.flush()}
        }
        android.util.Log.i("MagicGardenRestoreBench","IVY_RESTORE_RESULT $result")
        SystemClock.sleep(10_000) // Passive presentation observation; no UI/input changes.
    }
}
