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

/** Explicit test-only controller samples over REAL simulator planes. No synthetic plane or save writes. */
@RunWith(AndroidJUnit4::class)
class IvyPlantingInstrumentedTest {
    @Test fun toolbarModesTrackedWallPathsAndStageCleanup() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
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
                inst.runOnMainSync { ready=RoomGardenScene.livePlants.get()==2 && RoomIvySession.current?.trackedWalls()?.values?.any { it.valid }==true }
                ready
            }
            await("Erase Ivy must be disabled") { action("Erase Ivy",click=false) }
            inst.runOnMainSync {
                assertFalse(RoomIvySession.current!!.drawing.planting)
                assertFalse(RoomIvySession.current!!.nativeEvent(1L,null,null,true,true,0L))
            }
            click("Plant Ivy")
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
            click("Plant Ivy"); click("Exit Planting")
            await("Erase Ivy remains disabled") { action("Erase Ivy",click=false) }
        } finally { if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace") }
        await("Stage cleanup and Shared Space return") {
            app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomIvySession.current==null && IvyStemRenderer.liveOwners.get()==0 && IvyLeafRenderer.liveOwners.get()==0
        }
    }
}
