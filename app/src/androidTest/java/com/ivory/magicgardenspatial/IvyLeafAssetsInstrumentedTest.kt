package com.ivory.magicgardenspatial

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Native offscreen lifecycle/load tests, not headset frame-rate or raster-quality evidence. */
@RunWith(AndroidJUnit4::class)
class IvyLeafAssetsInstrumentedTest {
    private fun wall(id:String="test-wall",x:Float=0f)=IvyWall(id,DetectedSurface(id,
        listOf(SurfacePoint(-20f,-20f,0f),SurfacePoint(20f,-20f,0f),SurfacePoint(20f,20f,0f),SurfacePoint(-20f,20f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(x,0f,-2f)))
    private fun models(e:Entity):List<ModelComponent> = listOfNotNull(e.components[ModelComponent::class.java])+e.getChildren().flatMap(::models)

    @Test fun hiddenAncestorStillLoadsMeasuredAssetsAndTinyStrokeKeepsItsLeaf() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        lateinit var root:Entity;lateinit var renderer:IvyStemRenderer
        inst.runOnMainSync { root=Entity();root.enabled=false;renderer=IvyStemRenderer(root,app) }
        var now=0L;var complete=false
        val w=wall();val path=IvyPath(88,w.id,listOf(SurfacePoint(0f,0f,0f),SurfacePoint(.006f,0f,0f)))
        try {
            val until=SystemClock.uptimeMillis()+120_000
            while(!complete && SystemClock.uptimeMillis()<until) {
                inst.runOnMainSync {
                    renderer.render(listOf(path),mapOf(w.id to w),true,now)
                    complete=renderer.leafStats()==Triple(true,1,1) && renderer.completeCount()==1
                    assertEquals(0,renderer.leafMetrics().failed)
                }
                now+=33;SystemClock.sleep(10)
            }
            assertTrue("Disabled Stage ancestors must not make imported bounds empty",complete)
            inst.runOnMainSync {
                root.enabled=true
                assertEquals(1,renderer.leafMetrics().visible)
                assertEquals(listOf(88L),renderer.retainedIds())
            }
        } finally { inst.runOnMainSync { renderer.close();root.destroy() } }
    }

    @Test fun wholeStrokeFifoKeepsCompleteLongFoliageThroughTwentyStrokes() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        lateinit var root:Entity;lateinit var renderer:IvyStemRenderer
        inst.runOnMainSync { root=Entity();renderer=IvyStemRenderer(root,app) }
        var now=0L
        var paths=emptyList<IvyPath>()
        val walls=listOf(wall(),wall("second-wall",1f)).associateBy { it.id }
        val submissionMicros=mutableListOf<Long>()
        fun tick() {
            inst.runOnMainSync {
                val before=renderer.leafMetrics().updates;val start=System.nanoTime()
                val removed=renderer.render(paths,walls,true,now)
                submissionMicros.add((System.nanoTime()-start)/1000)
                paths=paths.filterNot { it.id in removed }
                assertTrue(renderer.leafMetrics().updates-before<=IvyLeafTuning.MAX_INSTANCE_ADDS_PER_TICK+IvyLeafTuning.MAX_INSTANCE_UPDATES_PER_TICK)
            }
            now+=33;SystemClock.sleep(3)
        }
        fun expected()=paths.sumOf { IvyLeafPlan.create(IvyStemSource(it,walls.getValue(it.planeId).normal)).size }
        fun settle(requireLod2:Boolean=false) {
            val until=SystemClock.uptimeMillis()+120_000
            var done=false
            while(!done && SystemClock.uptimeMillis()<until) {
                tick()
                inst.runOnMainSync {
                    val stats=renderer.leafStats();val m=renderer.leafMetrics()
                    done=stats.first && stats.second==expected() && stats.third==expected() && renderer.completeCount()==paths.size &&
                        (!requireLod2 || renderer.lodCounts()[2]==expected())
                    assertEquals(0,m.failed)
                }
            }
            assertTrue("Every retained stroke matures completely, including all tail leaves",done)
        }
        try {
            for(id in 1L..20L) {
                val w=walls.values.elementAt((id%2).toInt())
                val path=IvyPath(id,w.id,(0..2000).map { i -> val x=i*.006f;SurfacePoint(x,.15f*kotlin.math.sin(x*.5f)+id*.015f,0f) })
                paths=paths+path
                val admissionDeadline=SystemClock.uptimeMillis()+120_000
                var admitted=false
                while(!admitted && SystemClock.uptimeMillis()<admissionDeadline) {
                    tick();inst.runOnMainSync { admitted=id in renderer.retainedIds() }
                }
                assertTrue("Worker-prepared valid stroke is eventually admitted",admitted)
                inst.runOnMainSync {
                    assertEquals((maxOf(1L,id-9)..id).toList(),renderer.retainedIds())
                    assertTrue(renderer.sources().all { source -> source.path.points.size==2001 })
                    if(id>10) assertTrue(renderer.retractingIds().contains(id-10))
                }
                settle()
                inst.runOnMainSync {
                    assertTrue(renderer.leafStats().second>50)
                    val ids=models(root).flatMap { it.meshInstances?.getAllIds().orEmpty() }
                    assertEquals(expected(),ids.size);assertEquals(ids.size,ids.toSet().size)
                    assertTrue(ids.all { value -> value.substringBefore('_').toLong() in renderer.retainedIds() })
                    Log.i(RoomIvySession.TAG,"IVY_DENSE_STEP id=$id retained="+renderer.retainedIds()+" metrics="+renderer.leafMetrics())
                }
            }
            settle(requireLod2=true)
            // Prior implementation recovered only the first mature leaf after hiding a batch.
            // Exercise more mature leaves than one frame's admission budget, without reallocating plans.
            val retainedBeforeHide=paths.map { it.id }
            inst.runOnMainSync {
                renderer.render(paths,walls,false,now)
                assertEquals(0,renderer.leafMetrics().visible)
                assertEquals(expected(),renderer.leafStats().second)
            }
            now+=5000
            settle(requireLod2=true)
            inst.runOnMainSync {
                assertEquals(retainedBeforeHide,renderer.retainedIds())
                assertEquals(expected(),renderer.leafMetrics().visible)
                assertEquals(expected(),models(root).flatMap { it.meshInstances?.getAllIds().orEmpty() }.toSet().size)
            }
            var beforeInvalid=emptyList<Long>()
            inst.runOnMainSync { beforeInvalid=renderer.retainedIds() }
            paths=paths+IvyPath(999,wall().id,listOf(SurfacePoint(0f,0f,0f),SurfacePoint(1f,0f,0f)))
            val invalidDeadline=SystemClock.uptimeMillis()+30_000
            while(paths.any { it.id==999L } && SystemClock.uptimeMillis()<invalidDeadline) tick()
            assertFalse(paths.any { it.id==999L })
            inst.runOnMainSync {
                assertEquals(beforeInvalid,renderer.retainedIds())
                val m=renderer.leafMetrics()
                assertEquals(10,m.retainedPlans);assertEquals(expected(),m.retainedLeaves)
                assertEquals(expected(),m.active);assertEquals(expected(),m.visible);assertEquals(0,m.pending)
                assertEquals(12,m.batches);assertTrue(m.migrations>0)
                val batches=models(root).filter { it.meshInstances!=null }
                assertEquals(4,batches.map { it.materials[0] }.toSet().size)
                assertEquals(12,batches.map { it.mesh }.toSet().size)
                val atRest=m.updates
                repeat(20) { now+=33;renderer.render(paths,walls,true,now) }
                assertEquals("Mature static foliage sends no native updates",atRest,renderer.leafMetrics().updates)
                // More mature instances than a single write budget: every pose must eventually update.
                val shifted=walls.mapValues { (_,w)->w.copy(pose=w.pose.copy(position=w.pose.position+SurfacePoint(.1f,0f,0f))) }
                val updatesBefore=renderer.leafMetrics().updates
                repeat(100) { now+=33;renderer.render(paths,shifted,true,now) }
                assertTrue(renderer.leafMetrics().updates-updatesBefore>=expected())
                val allAfter=models(root).flatMap { it.meshInstances?.getAllIds().orEmpty() }
                assertEquals(expected(),allAfter.size)
                val ordered=submissionMicros.sorted()
                Log.i(RoomIvySession.TAG,"IVY_DENSE_PROFILE "+JSONObject(mapOf(
                    "retainedStrokes" to 10,"retainedLeaves" to m.active,"visibleTriangles" to m.triangles,
                    "leafEntities" to 0,"batches" to m.batches,"materials" to 4,"migrations" to m.migrations,
                    "addMicros" to m.addMicros,"maxAddMicros" to m.maxAddMicros,"updateMicros" to m.updateMicros,
                    "maxUpdateMicros" to m.maxUpdateMicros,"loadMs" to m.loadMs,"pssKb" to Debug.getPss(),
                    "stemUploadMicros" to renderer.uploadMicros().first,"maxStemUploadMicros" to renderer.uploadMicros().second,
                    "submissionMedianMicros" to ordered[ordered.size/2],"submissionP95Micros" to ordered[ordered.size*95/100],
                    "submissionMaxMicros" to ordered.last(),"offscreenFixture" to true)).toString())
                val resources=batches.map { it.meshInstances!! }
                renderer.close();renderer.close()
                assertEquals(0,IvyStemRenderer.liveOwners.get());assertEquals(0,IvyLeafRenderer.liveOwners.get())
                assertTrue(resources.all { !it.valid })
            }
        } finally { inst.runOnMainSync { renderer.close();root.destroy() } }
    }

    @Test fun evictionDuringGrowthRemovesItsMeshAndScheduledLeavesOnly() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        lateinit var root:Entity;lateinit var renderer:IvyStemRenderer
        inst.runOnMainSync { root=Entity();renderer=IvyStemRenderer(root,app) }
        val w=wall()
        val all=(1L..10L).map { id -> IvyPath(id,w.id,(0..2000).map { SurfacePoint(it*.006f,id*.02f,0f) }) }
        var paths=listOf(all.first());var now=0L
        val removedIds=mutableSetOf<Long>()
        fun tick(advance:Boolean=false) {
            inst.runOnMainSync {
                val removed=renderer.render(paths,mapOf(w.id to w),true,now)
                removedIds.addAll(removed);paths=paths.filterNot { it.id in removed }
            }
            if(advance) now+=33
            SystemClock.sleep(5)
        }
        fun waitFor(condition:()->Boolean) {
            var done=false;val until=SystemClock.uptimeMillis()+120_000
            while(!done && SystemClock.uptimeMillis()<until) {
                tick();inst.runOnMainSync { done=condition() }
            }
            assertTrue(done)
        }
        try {
            waitFor { renderer.leafStats().first && renderer.retainedIds()==listOf(1L) }
            var growing=false
            val until=SystemClock.uptimeMillis()+30_000
            while(!growing && SystemClock.uptimeMillis()<until) {
                tick(true)
                inst.runOnMainSync { growing=renderer.leafStats().second>0 && renderer.completeCount()==0 }
            }
            assertTrue("Oldest object owns actual growing stem and foliage",growing)
            var oldMesh:com.pico.spatial.core.ecs.resource.MeshResource?=null
            inst.runOnMainSync {
                val first=root.getChildren().first { it.getName()=="IvyAuthoredStem_1" }
                oldMesh=first.components[ModelComponent::class.java]!!.mesh
            }
            // Hold the injected clock while worker preparation accepts nine more strokes.
            paths=all;waitFor { renderer.retainedIds().size==10 }
            inst.runOnMainSync { assertTrue(renderer.completeCount()<10) }
            paths=paths+IvyPath(11,w.id,(0..200).map { SurfacePoint(it*.006f,.4f,0f) })
            waitFor { 11L in renderer.retainedIds() }
            inst.runOnMainSync {
                assertEquals(setOf(1L),removedIds)
                assertEquals((2L..11L).toList(),renderer.retainedIds())
                assertTrue(oldMesh!!.valid);assertEquals(listOf(1L),renderer.retractingIds())
            }
            repeat(60) { tick(true) }
            inst.runOnMainSync {
                assertFalse(oldMesh!!.valid);assertTrue(renderer.leafMetrics().retired>0)
                assertFalse(renderer.sources().any { it.path.id==1L })
                assertFalse(models(root).flatMap { it.meshInstances?.getAllIds().orEmpty() }.any { it.startsWith("1_") })
            }
        } finally { inst.runOnMainSync { renderer.close();root.destroy() } }
    }

    @Test fun canceledDraftNeverEvictsACompleteStrokeAndStageCleanupIsRepeatable() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        repeat(3) {
            lateinit var root:Entity;lateinit var renderer:IvyPathRenderer
            inst.runOnMainSync { root=Entity();renderer=IvyPathRenderer(root,app) }
            val drawing=IvyDrawing { end -> renderer.strokeEnded(end) }
            val w=wall();val walls=mapOf(w.id to w)
            var now=0L
            fun ray(x:Float,y:Float)=SurfaceRay(SurfacePoint(x,y,0f),SurfacePoint(0f,0f,-1f))
            fun tick() {
                inst.runOnMainSync { renderer.render(drawing,walls,true,now) }
                now+=33;SystemClock.sleep(5)
            }
            try {
                inst.runOnMainSync { drawing.enter() }
                repeat(10) { id ->
                    inst.runOnMainSync {
                        drawing.freshPress()
                        for(i in 0..30) { drawing.frame(walls,ray(i*.01f,id*.04f),true,now);now+=20 }
                        drawing.frame(walls,ray(.3f,id*.04f),false,now);now+=20
                    }
                    var accepted=false;val until=SystemClock.uptimeMillis()+30_000
                    while(!accepted && SystemClock.uptimeMillis()<until) {
                        tick();inst.runOnMainSync { accepted=renderer.retainedIds().size==id+1 }
                    }
                    assertTrue(accepted)
                }
                inst.runOnMainSync {
                    val before=renderer.retainedIds()
                    drawing.freshPress()
                    drawing.frame(walls,ray(0f,.5f),true,now);now+=20
                    drawing.frame(walls,ray(.05f,.5f),true,now)
                    drawing.interrupt("input_error")
                    renderer.render(drawing,walls,true,now)
                    assertEquals(before,renderer.retainedIds());assertEquals(10,drawing.paths.size)
                    // Cancel both worker preparation and asynchronous model loading on Stage close.
                    drawing.freshPress();now+=20;drawing.frame(walls,ray(0f,.6f),true,now)
                    now+=20;drawing.frame(walls,ray(.05f,.6f),true,now)
                    now+=20;drawing.frame(walls,ray(.05f,.6f),false,now)
                    renderer.render(drawing,walls,true,now)
                    renderer.close();renderer.close()
                    assertEquals(0,IvyStemRenderer.liveOwners.get());assertEquals(0,IvyLeafRenderer.liveOwners.get())
                }
            } finally { inst.runOnMainSync { renderer.close();root.destroy() } }
            SystemClock.sleep(250)
        }
    }
}
