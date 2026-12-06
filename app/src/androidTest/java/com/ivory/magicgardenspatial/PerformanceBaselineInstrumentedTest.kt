package com.ivory.magicgardenspatial

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.ivory.magicgardenspatial.content.GardenInputDiagnostics
import com.ivory.magicgardenspatial.content.GardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase
import com.pico.spatial.core.container.SpaceState
import com.pico.spatial.core.container.getSelfSpaceState
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.InteractableComponent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Performance A runners. Live player files are read only: each process gets a fresh copy of
 * the protected Player root files (developer generations excluded) under cacheDir.
 * Cold-cache runs also get a fresh model-extraction cache; warm-cache runs reuse the cache
 * populated by the preceding cold-cache run.
 */
open class PerfBaselineColdCacheRunner:AndroidJUnitRunner() {
    protected open fun modelCache(context:Context):File {
        val dir=File(context.cacheDir,"perf-a-models-${UUID.randomUUID()}").apply {check(mkdir())}
        File(context.cacheDir,"perf-a-model-cache.txt").writeText(dir.canonicalPath)
        return dir
    }
    override fun newApplication(cl:ClassLoader,className:String,context:Context):Application {
        val directory=File(context.cacheDir,"ui-qa-perf-a-${UUID.randomUUID()}").apply {check(mkdir())}
        context.filesDir.listFiles()?.filter {it.isFile && !it.name.startsWith("developer-")}
            ?.forEach {it.copyTo(File(directory,it.name),overwrite=false)}
        val models=modelCache(context).canonicalFile
        check(models.parentFile==context.cacheDir.canonicalFile && models.name.startsWith("perf-a-models-"))
        val isolated=object:ContextWrapper(context) {
            override fun getFilesDir():File=directory
            override fun getCacheDir():File=models
        }
        android.util.Log.i("MagicGardenBenchmark","PERF_A_PROFILE runner=${javaClass.simpleName} files=$directory modelCache=$models liveFilesReadOnly=true")
        com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.pinOpen=true // v1.1: tests written for the always-open menu.
        return super.newApplication(cl,className,isolated)
    }
}
class PerfBaselineWarmCacheRunner:PerfBaselineColdCacheRunner() {
    override fun modelCache(context:Context):File=
        File(File(context.cacheDir,"perf-a-model-cache.txt").readText()).canonicalFile.also {check(it.isDirectory)}
}

/** Measurement only: no plant, task, timer, reward, Ivy or placement mutation is requested. */
@RunWith(AndroidJUnit4::class)
class PerformanceBaselineInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val origin=Process.getStartElapsedRealtime()
    private fun now()=SystemClock.elapsedRealtime()-origin
    private fun log(tag:String,o:JSONObject)=android.util.Log.i("MagicGardenBenchmark","$tag $o")

    private fun nodes():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        fun node(n:SemanticsNode) {result+=n;n.children.forEach(::node)}
        fun view(v:View) {
            if(v is ViewRootForTest) node(v.semanticsOwner.rootSemanticsNode)
            if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
        }
        WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        return result
    }
    private fun label(n:SemanticsNode,text:String)=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
        text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun enabledAction(text:String)=nodes().firstOrNull {
        label(it,text) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)
    }
    private fun main(f:()->Boolean):Boolean {var b=false;inst.runOnMainSync {b=f()};return b}
    private fun await(message:String,timeoutMs:Long=180_000,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+timeoutMs
        while(SystemClock.elapsedRealtime()<end) {if(condition()) return;SystemClock.sleep(50)}
        fail(message)
    }
    private fun clickNow(text:String)=main {enabledAction(text)?.config?.get(SemanticsActions.OnClick)?.action?.invoke()==true}

    private fun ready(scene:GardenScene,type:SpatialObjectType):Boolean {
        val root=scene.plantRoot(type) ?: return false
        return root.components[CollisionComponent::class.java]!=null &&
            root.components[InteractableComponent::class.java]!=null && scene.resolve(root)?.type==type
    }
    private fun pomodoroExpected()=com.ivory.magicgardenspatial.ui.garden.PlantAccess.pomodoro(app.productivityRewards.state.value)
    private fun sharedTypes()=listOfNotNull(SpatialObjectType.TODO_TREE,SpatialObjectType.MAGIC_TREE,
        SpatialObjectType.TOMATO_CLOCK.takeIf {pomodoroExpected()})

    /** Polls a fresh Shared scene; [previous] excludes a destroyed activity's scene. */
    private fun sharedTimeline(result:JSONObject,base:Long,previous:GardenScene?=null) {
        fun put(key:String) {if(!result.has(key)) result.put(key,now()-base)}
        await("Shared Menu and all expected plants ready") {
            main {
                val scene=GardenInputDiagnostics.scene?.get()?.takeIf {it!==previous}
                if(MenuProbe.created) put("menuCreatedMs")
                if(MenuProbe.enabled && enabledAction("Enter Garden")!=null) put("menuEnabledMs")
                if(scene!=null) {
                    put("sceneMs")
                    if(scene.plantRoot(SpatialObjectType.TODO_TREE)!=null) put("todoAttachedMs")
                    if(scene.plantRoot(SpatialObjectType.TOMATO_CLOCK)!=null) put("pomodoroAttachedMs")
                    if(scene.plantRoot(SpatialObjectType.MAGIC_TREE)!=null) put("magicAttachedMs")
                    val core=listOf(SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).filter {it in sharedTypes()}
                    if(scene.plantPress!=null && scene.plantTap!=null && core.all {ready(scene,it)}) put("coreHandlersReadyMs")
                    if(scene.plantPress!=null && scene.plantTap!=null && sharedTypes().all {ready(scene,it)}) put("allPlantsReadyMs")
                }
                result.has("menuEnabledMs") && result.has("allPlantsReadyMs")
            }
        }
        result.put("pomodoroExpected",pomodoroExpected())
    }
    private fun launch() {
        check(app.filesDir.name.startsWith("ui-qa-perf-a-")) {"Use a Performance A isolated runner"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    private fun liveActivities():List<Activity> {
        val list=mutableListOf<Activity>()
        inst.runOnMainSync {
            val monitor=ActivityLifecycleMonitorRegistry.getInstance()
            listOf(Stage.PRE_ON_CREATE,Stage.CREATED,Stage.STARTED,Stage.RESUMED,Stage.PAUSED,Stage.STOPPED,Stage.RESTARTED)
                .forEach {list+=monitor.getActivitiesInStage(it)}
        }
        return list.distinct()
    }

    /** Process-cold start followed by two warm (same-process, activity-recreated) starts. */
    @Test fun startupTimeline() {
        val runner=InstrumentationRegistry.getArguments().getString("cache") ?: "unknown"
        val cold=JSONObject().put("kind","cold").put("cache",runner).put("pid",Process.myPid()).put("processStartMonoMs",origin)
        cold.put("testStartMs",now())
        launch()
        sharedTimeline(cold,0L)
        log("PERF_A_STARTUP",cold)
        SystemClock.sleep(3_000) // Let deferred Shared work (DEV binding, resync) settle before relaunch.
        val warms=JSONArray()
        repeat(2) {index ->
            val previous=GardenInputDiagnostics.scene?.get()
            val activities=liveActivities()
            check(activities.isNotEmpty()) {"No live app activity to finish"}
            val finishAt=now()
            inst.runOnMainSync {activities.forEach {it.finish()}}
            await("Activity destroyed",60_000) {liveActivities().isEmpty()}
            val destroyedAt=now()
            SystemClock.sleep(1_000)
            check(Process.myPid()==cold.getInt("pid"))
            val warm=JSONObject().put("kind","warm").put("index",index+1).put("cache",runner).put("pid",Process.myPid())
                .put("finishToDestroyedMs",destroyedAt-finishAt)
            val base=now();warm.put("relaunchAtProcessMs",base)
            launch()
            sharedTimeline(warm,base,previous)
            log("PERF_A_STARTUP",warm)
            warms.put(warm)
            SystemClock.sleep(3_000)
        }
        log("PERF_A_STARTUP_RESULT",JSONObject().put("cold",cold).put("warm",warms))
    }

    private fun fullTypes()=sharedTypes().size
    private fun ivySnapshot(out:JSONObject,base:Long) {
        val s=RoomIvySession.current ?: return
        val saved=s.savedStatus() ?: return
        val count=saved.snapshot.strokes.size
        out.put("ivySaved",count)
        fun put(key:String) {if(!out.has(key)) out.put(key,now()-base)}
        if(saved.ready) put("ivyStoreMs")
        if(s.trackedWalls().isNotEmpty()) put("ivyFirstWallMs")
        if(s.restoredCount()>0) {put("ivyFirstBoundMs");out.put("ivyBound",s.restoredCount())}
        if(s.renderedLines()>0) put("ivyFirstStemMs")
        if(s.leafStats().second>0) put("ivyFirstLeafMs")
    }

    /** Settled Shared → Full → Shared round trips in one process, three per run. */
    @Test fun transitionTimeline() {
        val runner=InstrumentationRegistry.getArguments().getString("cache") ?: "unknown"
        launch()
        val startup=JSONObject().put("pid",Process.myPid())
        sharedTimeline(startup,0L)
        SystemClock.sleep(3_000)
        val trips=JSONArray()
        repeat(3) {index ->
            val trip=JSONObject().put("index",index+1).put("cache",runner).put("pid",Process.myPid())
            val base=now();trip.put("enterAtProcessMs",base)
            fun put(key:String) {if(!trip.has(key)) trip.put(key,now()-base)}
            await("Enter Garden accepted",60_000) {clickNow("Enter Garden")}
            put("enterClickAcceptedMs")
            await("Full Space with all plants") {
                main {
                    if(app.roomGarden.state.value.phase!=RoomGardenPhase.Workspace) put("navAcceptedMs")
                    if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) put("sdkFullMs")
                    if(RoomGardenScene.liveRoots.get()==1) put("fullSceneMs")
                    if(app.roomGarden.state.value.phase==RoomGardenPhase.Garden) put("phaseGardenMs")
                    val plants=RoomGardenScene.livePlants.get()
                    for(n in 1..plants) put("fullPlant${n}Ms")
                    if(enabledAction("Back to Workspace")!=null) put("backEnabledMs")
                    ivySnapshot(trip,base)
                    context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.liveRoots.get()==1 && plants>=fullTypes() &&
                        enabledAction("Back to Workspace")!=null
                }
            }
            put("fullAllPlantsMs")
            // Observe Ivy restoration only; no drawing/erase input. Bounded so missing walls cannot stall the run.
            val ivyEnd=SystemClock.elapsedRealtime()+20_000
            while(SystemClock.elapsedRealtime()<ivyEnd) {
                main {ivySnapshot(trip,base);false}
                SystemClock.sleep(100)
            }
            val exitBase=now();trip.put("exitAtProcessMs",exitBase)
            fun putExit(key:String) {if(!trip.has(key)) trip.put(key,now()-exitBase)}
            await("Back to Workspace accepted",60_000) {clickNow("Back to Workspace")}
            putExit("exitClickAcceptedMs")
            await("Shared restored with all plants") {
                main {
                    if(context.getSelfSpaceState()==SpaceState.SHARED_SPACE) putExit("sdkSharedMs")
                    if(RoomGardenScene.liveRoots.get()==0) putExit("fullDisposedMs")
                    if(app.roomGarden.state.value.phase==RoomGardenPhase.Workspace) putExit("phaseWorkspaceMs")
                    if(MenuProbe.enabled && enabledAction("Enter Garden")!=null) putExit("menuEnabledMs")
                    val scene=GardenInputDiagnostics.scene?.get()
                    val all=scene!=null && scene.plantPress!=null && sharedTypes().all {ready(scene,it)}
                    if(all) putExit("sharedPlantsReadyMs")
                    context.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 &&
                        trip.has("menuEnabledMs") && all
                }
            }
            log("PERF_A_TRANSITION",trip)
            trips.put(trip)
            SystemClock.sleep(3_000)
        }
        log("PERF_A_TRANSITION_RESULT",JSONObject().put("startup",startup).put("trips",trips))
    }
}
