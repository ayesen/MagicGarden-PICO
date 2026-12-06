package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Test-only controller samples over REAL simulator planes; persistence writes only an isolated profile. */
@RunWith(AndroidJUnit4::class)
class IvyPlantingInstrumentedTest {
    @Test fun toolbarModesTrackedWallPathsAndStageCleanup() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
        check((app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).filesDir.name.startsWith("ui-qa-")) {
            "Use an isolated profile runner: completed test strokes now persist"
        }
        fun await(label:String,condition:()->Boolean) {
            val end=SystemClock.uptimeMillis()+120_000
            while(SystemClock.uptimeMillis()<end) { if(condition()) return; SystemClock.sleep(100) }
            fail(label)
        }
        fun action(label:String,click:Boolean=true):Boolean {
            var found=false
            inst.runOnMainSync {
                fun node(n:SemanticsNode):Boolean {
                    val text=n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
                    if(label in text) {
                        if(!click && n.config.contains(SemanticsProperties.Disabled)) return true
                        if(click && !n.config.contains(SemanticsProperties.Disabled) && n.config.contains(SemanticsActions.OnClick)
                            && n.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                    }
                    return n.children.any { node(it) }
                }
                fun view(v:View):Boolean {
                    if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    if(v is ViewGroup) for(i in 0 until v.childCount) if(view(v.getChildAt(i))) return true
                    return false
                }
                found=WindowInspector.getGlobalWindowViews().any { view(it) }
            }
            return found
        }
        fun click(label:String)=await("Missing native control $label") { action(label) }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared Space") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        click("Enter Garden")
        try {
            await("Loaded plants and real wall candidates") {
                var ready=false
                inst.runOnMainSync { ready=RoomGardenScene.livePlants.get()>=2 && RoomIvySession.current?.trackedWalls()?.values?.any { it.valid }==true }
                ready
            }
            InventoryRoute.via("Erase Ivy").forEach { click(it) }
            inst.runOnMainSync { assertTrue(RoomIvySession.current!!.erasing);assertFalse(RoomIvySession.current!!.drawing.planting) }
            click("Exit Erasing")
            inst.runOnMainSync {
                assertFalse(RoomIvySession.current!!.drawing.planting)
                assertFalse(RoomIvySession.current!!.nativeEvent(1L,null,null,true,true,0L))
            }
            InventoryRoute.via("Plant Ivy").forEach { click(it) }
            SystemClock.sleep(1800) // Allow real pose/action callbacks and lazy wall collider registration.
            val session=RoomIvySession.current!!
            inst.runOnMainSync {
                assertTrue(session.drawing.planting)
                val wall=session.trackedWalls().values.filter { it.valid }.maxBy { w ->
                    w.local.triangles().maxOf { (a,b,c) -> (b-a).cross(c-a).length() }
                }
                val triangle=wall.local.triangles().maxBy { (a,b,c) -> (b-a).cross(c-a).length() }
                val centre=triangle.reduce { a,b -> a+b }*(1f/3f)
                assertEquals(wall.id,session.nativeWallHit(SurfaceRay(wall.pose.toStage(centre+wall.normal*0.03f),
                    wall.pose.directionToStage(wall.normal*(-1f)))))
                val direction=(triangle[1]-triangle[0]).let { it*(1f/it.length()) }
                var time=SystemClock.uptimeMillis()
                assertFalse(session.nativeEvent(99L,wall.id,wall.pose.toStage(centre),false,false,time))
                assertNotNull(session.drawing.cursor)
                repeat(2) { stroke ->
                    repeat(5) { i ->
                        val p=wall.pose.toStage(centre+direction*(i*0.015f))
                        assertTrue(session.nativeEvent(100L+stroke,wall.id,p,true,i==0,time))
                        time+=33
                        if(i==1) {
                            val active=session.drawing.active!!.id
                            val cursor=session.drawing.cursor
                            assertFalse(session.nativeEvent(999L,wall.id,p,true,true,time-1000))
                            assertEquals(cursor,session.drawing.cursor)
                            assertTrue(session.nativeEvent(100L+stroke,null,null,true,false,time))
                            assertEquals(active,session.drawing.active!!.id)
                            assertFalse(session.nativeEvent(999L,wall.id,p,false,false,time))
                            assertEquals(active,session.drawing.active!!.id)
                            time+=33
                        }
                    }
                    assertTrue(session.nativeEvent(100L+stroke,wall.id,wall.pose.toStage(centre),false,false,time))
                    time+=33
                }
                assertEquals(2,session.drawing.paths.size)
                assertTrue(session.drawing.paths.all { it.planeId==wall.id && it.points.size>=2 })
                assertTrue(session.drawing.paths.all { it.rawSamples.size==5 && it.points.size>it.rawSamples.size })
                Log.i(RoomIvySession.TAG,"IVY_TEST_TRACKED_WALL_PASS paths=2 testControllerSamples=true noProductionSave=true")
            }
            await("Growing stem meshes rendered") { var count=0; inst.runOnMainSync { count=session.renderedLines() }; count==2 }
            await("Both stems finish their short growth animation") { var count=0; inst.runOnMainSync { count=session.completeStems() }; count==2 }
            var stableStats=0 to 0
            inst.runOnMainSync {
                stableStats=session.stemMeshStats()
                assertEquals(2,stableStats.first)
                assertTrue(stableStats.second in 2..100)
                assertEquals(session.drawing.paths,session.stemSources().map { it.path }.sortedBy { it.id })
                session.setGuideOverlay(true)
            }
            SystemClock.sleep(300)
            inst.runOnMainSync {
                assertEquals("Completed growth must not upload/rebuild every frame",stableStats,session.stemMeshStats())
                session.setGuideOverlay(false)
                Log.i(RoomIvySession.TAG,"IVY_STEM_NATIVE_PASS sources=2 complete=2 generated=${stableStats.first} uploads=${stableStats.second} debugOverlay=true noProductionSave=true")
            }
            // Compare a fast/sparse native hold to the slow samples above, over actual finite SDK geometry.
            inst.runOnMainSync {
                val wall=session.trackedWalls().values.filter { it.valid }.maxBy { w ->
                    w.local.triangles().maxOf { (a,b,c) -> (b-a).cross(c-a).length() }
                }
                val triangle=wall.local.triangles().maxBy { (a,b,c) -> (b-a).cross(c-a).length() }
                val center=triangle.reduce { a,b -> a+b }*(1f/3f)
                val direction=(triangle[1]-triangle[0]).let { it*(1f/it.length()) }
                fun point(distance:Float)=wall.pose.toStage(center+direction*distance)
                val t=SystemClock.uptimeMillis()
                assertTrue(session.nativeEvent(1010,wall.id,point(0f),true,true,t))
                val id=session.drawing.active!!.id
                assertTrue(session.nativeEvent(1010,wall.id,point(0.2f),true,false,t+25))
                assertEquals(id,session.drawing.active!!.id)
                // Missing target UUID with a valid native point must recover ONLY this owned wall.
                assertTrue(session.nativeEvent(1010,null,point(0.21f),true,false,t+80))
                session.drawing.advance(session.trackedWalls(),t+1000)
                assertTrue(session.nativeEvent(1010,null,null,true,false,t+1000))
                assertNotNull(session.drawing.active)
                assertTrue(session.nativeEvent(1010,null,null,false,false,t+1050,up=false))
                assertTrue(session.nativeEvent(1010,wall.id,point(0.23f),true,false,t+1100))
                assertEquals(id,session.drawing.active!!.id)
                // A known non-wall target may not reuse coincident wall coordinates.
                assertTrue(session.nativeEvent(1010,null,point(0.24f),true,false,t+1110,up=false,targetMissing=false))
                assertEquals(4,session.drawing.active!!.rawSamples.size)
                assertTrue(session.nativeEvent(1010,null,null,false,false,t+1110,up=true))
                assertEquals(3,session.drawing.paths.size)
                assertEquals(4,session.drawing.paths.last().rawSamples.size)
                assertEquals("release",session.drawing.lastTermination!!.reason)
                assertTrue(session.drawing.interpolationRecoveries>0)
                Log.i(RoomIvySession.TAG,"IVY_CONTINUITY_NATIVE_PASS fastSpeed=8 quietHoldMs=920 knownMissMs=100 finiteOwnedTargetRecovery=true genuineUp=true raw=4 paths=3 testControllerSamples=true")
            }
            await("Third continuous stem completes") { var count=0; inst.runOnMainSync { count=session.completeStems() }; count==3 }
            await("Leaf templates and reveal-driven leaf growth") { var ready=false; inst.runOnMainSync { val stats=session.leafStats();ready=stats.first && stats.second>0 && stats.second==stats.third };ready }
            inst.runOnMainSync {
                val stats=session.leafStats()
                assertTrue(stats.second in 1..24)
                assertEquals(stats.second,IvyLeafRenderer.liveOwners.get())
                Log.i(RoomIvySession.TAG,"IVY_LEAF_NATIVE_PASS templates=4 leaves=${stats.second} mature=${stats.third} budgets=true")
            }
            val hold=InstrumentationRegistry.getArguments().getString("ivyHoldSeconds")?.toLongOrNull()?.coerceIn(0,120) ?: 0L
            if(hold>0) SystemClock.sleep(hold*1000)
            click("Exit Planting")
            inst.runOnMainSync {
                assertFalse(session.drawing.planting); assertNull(session.drawing.cursor); assertEquals(3,session.drawing.paths.size)
                assertFalse(session.nativeEvent(1L,null,null,true,true,0L))
            }
            InventoryRoute.via("Plant Ivy").forEach { click(it) }; click("Exit Planting")
            InventoryRoute.via("Erase Ivy").forEach { click(it) }
            inst.runOnMainSync {
                assertTrue(session.erasing);assertFalse(session.drawing.planting)
                val source=session.stemSources().last()
                val wall=session.trackedWalls().getValue(source.path.planeId)
                val p=wall.pose.toStage(source.path.points.first())
                val now=SystemClock.uptimeMillis()
                assertFalse(session.nativeEvent(8001,wall.id,p,true,true,now))
                assertTrue(session.eraseEvent(8001,wall.id,p,true,true,now))
                assertFalse(session.eraseEvent(8001,wall.id,p,true,true,now+1))
                assertNull(session.drawing.active)
            }
            await("Whole stroke reverse growth removes exactly one path and its stem") {
                var done=false;inst.runOnMainSync { done=session.drawing.paths.size==2 && session.renderedLines()==2 };done
            }
            InventoryRoute.via("Plant Ivy").forEach { click(it) }
            inst.runOnMainSync { assertFalse(session.erasing);assertTrue(session.drawing.planting);assertNull(session.drawing.active) }
            InventoryRoute.via("Erase Ivy").forEach { click(it) }
            inst.runOnMainSync { assertTrue(session.erasing);assertFalse(session.drawing.planting);assertNull(session.drawing.active) }
            click("Exit Erasing")
        } finally { if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace") }
        await("Stage cleanup and Shared Space return") {
            app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomIvySession.current==null && IvyStemRenderer.liveOwners.get()==0 && IvyLeafRenderer.liveOwners.get()==0
        }
    }

    /**
     * B2 regression guard. Real controller samples arrive as separate Main messages, so session ticks create
     * and destroy the live guide line DURING each stroke (the synthetic one-block strokes above never do).
     * Every stroke must end by release (never input_error from a released native resource): consecutive
     * strokes, after a Plant/Erase switch, after erasing down to zero native stems, and after re-entering Full.
     */
    @Test fun tickedRepeatStrokesKeepDrawing() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
        check((app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).filesDir.name.startsWith("ui-qa-")) {
            "Use an isolated profile runner: completed test strokes now persist"
        }
        fun await(label:String,timeout:Long=120_000,condition:()->Boolean) {
            val end=SystemClock.uptimeMillis()+timeout
            while(SystemClock.uptimeMillis()<end) { if(condition()) return; SystemClock.sleep(100) }
            fail(label)
        }
        fun click(label:String)=await("Missing native control $label") {
            var found=false
            inst.runOnMainSync {
                fun node(n:SemanticsNode):Boolean {
                    val text=n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
                    if(label in text && !n.config.contains(SemanticsProperties.Disabled) && n.config.contains(SemanticsActions.OnClick)
                        && n.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                    return n.children.any { node(it) }
                }
                fun view(v:View):Boolean {
                    if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    if(v is ViewGroup) for(i in 0 until v.childCount) if(view(v.getChildAt(i))) return true
                    return false
                }
                found=WindowInspector.getGlobalWindowViews().any { view(it) }
            }
            found
        }
        fun main(block:()->Unit)=inst.runOnMainSync(block)
        fun enterFull():RoomIvySession {
            click("Enter Garden")
            await("Loaded plants and real wall candidates") {
                var ready=false
                main { ready=RoomGardenScene.livePlants.get()>=2 && RoomIvySession.current?.trackedWalls()?.values?.any { it.valid }==true }
                ready
            }
            InventoryRoute.via("Plant Ivy").forEach { click(it) }
            SystemClock.sleep(1800) // Real pose/action callbacks and lazy wall collider registration.
            return RoomIvySession.current!!
        }
        var pointer=3000L
        fun tickedStroke(session:RoomIvySession,k:Int,label:String):Long {
            lateinit var wall:com.ivory.magicgardenspatial.domain.ivy.IvyWall
            lateinit var start:com.ivory.magicgardenspatial.domain.surface.SurfacePoint
            lateinit var direction:com.ivory.magicgardenspatial.domain.surface.SurfacePoint
            var before=0; var completed=0L
            main {
                assertTrue("$label: Plant Ivy active",session.drawing.planting)
                wall=session.trackedWalls().values.filter { it.valid }.maxBy { w -> w.local.triangles().maxOf { (a,b,c) -> (b-a).cross(c-a).length() } }
                val triangle=wall.local.triangles().maxBy { (a,b,c) -> (b-a).cross(c-a).length() }
                val centre=triangle.reduce { a,b -> a+b }*(1f/3f)
                direction=(triangle[1]-triangle[0]).let { it*(1f/it.length()) }
                val side=wall.normal.cross(direction).let { it*(1f/it.length()) }
                start=centre+side*((k%5-2)*0.06f)-direction*0.08f
                before=session.drawing.paths.size
            }
            val id=++pointer
            for(i in 0..24) {
                main { session.nativeEvent(id,wall.id,wall.pose.toStage(start+direction*(i*0.006f)),true,i==0,SystemClock.uptimeMillis()) }
                SystemClock.sleep(12) // Separate Main messages at the real stream cadence; renderer ticks run in between.
            }
            main {
                session.nativeEvent(id,wall.id,wall.pose.toStage(start+direction*0.15f),false,false,SystemClock.uptimeMillis())
                assertEquals("$label must end by release",  "release",session.drawing.lastTermination?.reason)
                assertEquals("$label must complete",before+1,session.drawing.paths.size)
                completed=session.drawing.paths.last().id
            }
            Log.i(RoomIvySession.TAG,"IVY_TICKED_STROKE_PASS label=$label id=$completed")
            return completed
        }
        // Waits for worker-prepared admission of the specific new stroke (not just 0==0 before admission).
        fun settled(session:RoomIvySession,id:Long)=await("Ticked stroke $id admitted and complete") {
            var done=false; main { done=id in session.retainedStrokeIds() && session.strokePhases().values.none { it.name=="RETRACTING" } && session.completeStems()==session.retainedStrokeIds().size }; done
        }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared Space") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        try {
            var session=enterFull()
            settled(session,tickedStroke(session,0,"entry1-first"))
            settled(session,tickedStroke(session,1,"entry1-second"))
            InventoryRoute.via("Erase Ivy").forEach { click(it) }; click("Exit Erasing"); InventoryRoute.via("Plant Ivy").forEach { click(it) }; SystemClock.sleep(500)
            settled(session,tickedStroke(session,2,"entry1-afterModeSwitch"))
            // Erase every native stem (one reverse growth at a time) so no stem/guide Entity remains, then draw.
            InventoryRoute.via("Erase Ivy").forEach { click(it) }
            var erasePointer=8100L
            while(true) {
                var target:Long?=null
                main { target=session.retainedStrokeIds().lastOrNull() }
                val id=target ?: break
                main {
                    val source=session.stemSources().first { it.path.id==id }
                    val wall=session.trackedWalls().getValue(source.path.planeId)
                    val p=wall.pose.toStage(source.path.points[source.path.points.size/2])
                    val now=SystemClock.uptimeMillis(); val press=++erasePointer
                    val accepted=session.eraseEvent(press,wall.id,p,true,true,now)
                    assertTrue("Erase $id state=${session.state.value} erasing=${session.erasing} retained=${session.retainedStrokeIds()} phases=${session.strokePhases()}",accepted)
                    // The synthetic release used to be stamped now+1. When the DOWN handling finished within the same
                    // millisecond that stamp was in the future, the press latch (correctly) ignored it and kept its
                    // owner, so the next erase was rejected. Native events are never in the future: stamp the release
                    // with a real, strictly later time.
                    val downMs=SystemClock.uptimeMillis()-now
                    var releaseAt=SystemClock.uptimeMillis()
                    while(releaseAt<=now) releaseAt=SystemClock.uptimeMillis()
                    session.eraseEvent(press,wall.id,p,false,false,releaseAt)
                    android.util.Log.i("MagicGardenIvy","IVY_TEST_ERASE id=$id downMs=$downMs oldStampWouldBeInFuture=${downMs<1}")
                }
                await("Reverse growth removes $id") { var gone=false; main { gone=id !in session.retainedStrokeIds() && session.strokePhases().values.none { it.name=="RETRACTING" } && session.stemSources().none { it.path.id==id } }; gone }
            }
            main { assertEquals(0,session.renderedLines());assertTrue(session.retainedStrokeIds().isEmpty()) }
            click("Exit Erasing"); InventoryRoute.via("Plant Ivy").forEach { click(it) }; SystemClock.sleep(500)
            settled(session,tickedStroke(session,3,"entry1-afterEraseToZero"))
            main { assertEquals(1,session.renderedLines()) }
            settled(session,tickedStroke(session,4,"entry1-afterEraseToZero-second"))
            click("Exit Planting"); click("Back to Workspace")
            await("Shared Space after round trip") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomIvySession.current==null }
            session=enterFull()
            settled(session,tickedStroke(session,0,"entry2-first"))
            settled(session,tickedStroke(session,1,"entry2-second"))
            click("Exit Planting")
            Log.i(RoomIvySession.TAG,"IVY_TICKED_REPEAT_PASS strokes=7 eraseToZero=true reentry=true")
        } finally { if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace") }
        await("Stage cleanup and Shared Space return") {
            app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomIvySession.current==null && IvyStemRenderer.liveOwners.get()==0
        }
    }
}
