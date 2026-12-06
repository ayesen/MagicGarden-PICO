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
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.container.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real SDK scene inventory + finite-triangle front/back probes. Never moves a saved object. */
@RunWith(AndroidJUnit4::class)
class IvySceneDiagnosticInstrumentedTest {
    @Test fun compareRealWallGeometryAndNativeHits() {
        val inst=InstrumentationRegistry.getInstrumentation(); val app=inst.targetContext
        val label=InstrumentationRegistry.getArguments().getString("sceneLabel") ?: "unspecified"
        fun await(label:String,condition:()->Boolean) {
            val end=SystemClock.uptimeMillis()+120_000
            while(SystemClock.uptimeMillis()<end) { if(condition()) return; SystemClock.sleep(100) }
            fail(label)
        }
        fun click(label:String) = await(label) {
            var clicked=false
            inst.runOnMainSync {
                fun node(n:SemanticsNode):Boolean {
                    if(n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text==label } &&
                        n.config.contains(SemanticsActions.OnClick) && n.config[SemanticsActions.OnClick].action?.invoke()==true) return true
                    return n.children.any { node(it) }
                }
                fun view(v:View):Boolean {
                    if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    if(v is ViewGroup) for(i in 0 until v.childCount) if(view(v.getChildAt(i))) return true
                    return false
                }
                clicked=WindowInspector.getGlobalWindowViews().any { view(it) }
            }
            clicked
        }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared Space") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE }
        click("Enter Garden")
        try {
            await("Loaded plants and eligible walls") {
                var ready=false
                inst.runOnMainSync { ready=RoomGardenScene.livePlants.get()>=2 && RoomIvySession.current?.trackedWalls()?.isNotEmpty()==true }
                ready
            }
            // Wait for the initial batch of real plane callbacks before counting.
            SystemClock.sleep(5000)
            InventoryRoute.via("Plant Ivy").forEach { click(it) }; SystemClock.sleep(1800)
            inst.runOnMainSync {
                val session=RoomIvySession.current!!
                var front=0; var back=0; var cpuFront=0; var cpuBack=0; var viewerCpu=0; var viewerNative=0
                val walls=session.trackedWalls().values
                for(wall in walls) {
                    val triangle=wall.local.triangles().maxBy { (a,b,c) -> (b-a).cross(c-a).length() }
                    val centre=triangle.reduce { a,b -> a+b }*(1f/3f)
                    val a=SurfaceRay(wall.pose.toStage(centre+wall.normal*0.04f),wall.pose.directionToStage(wall.normal*(-1f)))
                    val b=SurfaceRay(wall.pose.toStage(centre-wall.normal*0.04f),wall.pose.directionToStage(wall.normal))
                    val cf=wall.hit(a)!=null; val cb=wall.hit(b)!=null
                    val nf=wall.id in session.nativeWallHits(a); val nb=wall.id in session.nativeWallHits(b)
                    if(cf) cpuFront++; if(cb) cpuBack++; if(nf) front++; if(nb) back++
                    val viewer=SurfacePoint(0f,1.6f,0f)
                    val direction=wall.pose.toStage(centre)-viewer
                    val vr=SurfaceRay(viewer,direction*(1f/direction.length()))
                    if(wall.hit(vr)!=null) {
                        viewerCpu++
                        if(wall.id in session.nativeWallHits(vr,8f)) viewerNative++
                    }
                    Log.i(RoomIvySession.TAG,"IVY_WALL_PROBE scene=$label id=${wall.id} cpuFront=$cf cpuBack=$cb nativeFront=$nf nativeBack=$nb pose=${wall.pose}")
                }
                Log.i(RoomIvySession.TAG,"IVY_SCENE_PROBE scene=$label ${session.wallInventory()} valid=${walls.count { it.valid }} " +
                    "cpuFront=$cpuFront cpuBack=$cpuBack nativeFront=$front nativeBack=$back viewerCpu=$viewerCpu viewerNative=$viewerNative")
                assertEquals(walls.size,cpuFront); assertEquals(walls.size,cpuBack)
                assertEquals("Native front faces",walls.size,front)
                assertEquals("Native back faces",walls.size,back)
            }
            click("Exit Planting")
        } finally { if(app.getSelfSpaceState()==SpaceState.FULL_SPACE) click("Back to Workspace") }
        await("Stage cleanup") { app.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomIvySession.current==null }
    }
}
