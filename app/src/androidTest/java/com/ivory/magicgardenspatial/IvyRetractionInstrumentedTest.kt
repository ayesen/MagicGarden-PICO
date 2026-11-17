package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real native mesh/instance operations, injected clocks and offscreen paths; no private save writes. */
@RunWith(AndroidJUnit4::class)
class IvyRetractionInstrumentedTest {
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val app=inst.targetContext
    private fun wall()=IvyWall("erase-wall",DetectedSurface("erase-wall",
        listOf(SurfacePoint(-5f,-5f,0f),SurfacePoint(5f,-5f,0f),SurfacePoint(5f,5f,0f),SurfacePoint(-5f,5f,0f)),
        listOf(0,1,2,0,2,3),SurfaceOrientation.Vertical,"WALL"),IvyWallPose(SurfacePoint(0f,0f,-2f)))
    private fun path(id:Long)=IvyPath(id,"erase-wall",(0..500).map {
        val x=it*.008f;SurfacePoint(x,.08f*kotlin.math.sin(x*2f)+id*.01f,0f)
    })
    private fun models(e:Entity):List<ModelComponent> = listOfNotNull(e.components[ModelComponent::class.java])+e.getChildren().flatMap(::models)
    private inner class Fixture(restore:Boolean=false,limit:Int=10) {
        lateinit var root:Entity;lateinit var renderer:IvyStemRenderer
        var paths=emptyList<IvyPath>();val w=wall();val walls=mapOf(w.id to w);var now=0L
        var maxVisual=0;var maxRetractions=0;var maxTickMicros=0L
        val retractionMicros=mutableListOf<Long>()
        init {
            app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!);inst.waitForIdleSync()
            inst.runOnMainSync { root=Entity();renderer=IvyStemRenderer(root,app,restored={restore && it<=10},capacity={limit}) }
        }
        fun tick(advance:Long=33,visible:Boolean=true) {
            inst.runOnMainSync {
                val began=System.nanoTime()
                val retracting=renderer.retractingIds().isNotEmpty()
                val retired=renderer.render(paths,walls,visible,now)
                paths=paths.filterNot { it.id in retired }
                maxTickMicros=maxOf(maxTickMicros,(System.nanoTime()-began)/1000)
                if(retracting) retractionMicros.add((System.nanoTime()-began)/1000)
                maxVisual=maxOf(maxVisual,renderer.sources().size)
                maxRetractions=maxOf(maxRetractions,renderer.retractingIds().size)
                assertTrue(renderer.retainedIds().size<=10);assertTrue(renderer.retractingIds().size<=2)
                assertTrue(renderer.sources().size<=12);assertEquals(0,renderer.leafMetrics().failed)
            }
            now+=advance;SystemClock.sleep(5)
        }
        fun until(label:String,advance:Long=33,condition:()->Boolean) {
            val limit=SystemClock.uptimeMillis()+120_000;var done=false
            while(!done && SystemClock.uptimeMillis()<limit) { tick(advance);inst.runOnMainSync { done=condition() } }
            assertTrue(label,done)
        }
        fun settled()=renderer.retractingIds().isEmpty() && renderer.retainedIds().size==paths.size &&
            renderer.completeCount()==paths.size && renderer.leafStats().first && renderer.leafMetrics().pending==0 &&
            renderer.leafStats().second==renderer.leafStats().third
        fun close() {
            inst.runOnMainSync {
                val resources=models(root).mapNotNull { it.meshInstances }
                renderer.close();renderer.close();root.destroy()
                assertTrue(resources.all { !it.valid })
                assertEquals(0,IvyStemRenderer.liveOwners.get());assertEquals(0,IvyLeafRenderer.liveOwners.get())
            }
        }
    }
    @Test fun restoredSourcesAreFullSizedAtFrozenTimeAndRetainReverseAnimation() {
        val f=Fixture(restore=true)
        try {
            f.paths=(1L..2).map(::path)
            f.until("Restored stems and leaves mature without any growth time",advance=0) {f.settled()}
            var before=emptyMap<String,Float>();var other=emptyMap<String,Float>();var uploads=0
            inst.runOnMainSync {
                assertEquals(0L,f.now);assertEquals(2,f.renderer.uploads);uploads=f.renderer.uploads
                f.renderer.sources().forEach {s ->
                    assertEquals(IvyStrokePhase.MATURE,f.renderer.phases()[s.path.id])
                    val scales=f.renderer.instanceScales(s.path.id)
                    IvyLeafPlan.create(s).forEachIndexed {i,p->assertEquals(p.scale,scales.getValue("${s.path.id}_$i"),.00001f)}
                }
                before=f.renderer.instanceScales(1);other=f.renderer.instanceScales(2)
            }
            repeat(5) {f.tick(0)}
            inst.runOnMainSync {
                assertEquals(uploads,f.renderer.uploads)
                assertTrue(f.renderer.retract(1,f.now));assertFalse(f.renderer.retract(1,f.now))
            }
            repeat(16) {f.tick()}
            inst.runOnMainSync {
                assertTrue(f.renderer.instanceScales(1).any {it.value<before.getValue(it.key)})
                assertEquals(other,f.renderer.instanceScales(2))
            }
            f.until("Original reverse-growth cleanup completes") {f.renderer.retractingIds().isEmpty()}
            inst.runOnMainSync {assertEquals(listOf(2L),f.renderer.retainedIds())}
        } finally {f.close()}
    }
    @Test fun replayedDeletedSourceCannotRegrowOrEvictOtherNativeOwners() {
        val f=Fixture(restore=true,limit=3)
        try {
            f.paths=(1L..3).map(::path);f.until("Three mature restored sources",advance=0) {f.settled()}
            var generated=0
            inst.runOnMainSync {assertTrue(f.renderer.retract(2,f.now));assertFalse(f.renderer.retract(2,f.now));generated=f.renderer.generated}
            f.until("Selected source reverse cleanup") {f.renderer.retractingIds().isEmpty()}
            f.paths=f.paths+path(4);f.until("Fresh drawing fills freed slot",advance=0) {f.settled()}
            inst.runOnMainSync {generated=f.renderer.generated}
            f.paths=f.paths+path(2) // Simulate a stale wall-resolution result after native cleanup.
            repeat(12) {f.tick()}
            inst.runOnMainSync {
                assertEquals(listOf(1L,3L,4L),f.renderer.retainedIds())
                assertEquals(generated,f.renderer.generated)
                assertEquals(setOf(1L,3L,4L),f.renderer.phases().keys)
            }
            Log.i("MagicGardenQa","IVY_STALE_RENDER_PLAN_REJECTED removed=2 fifo=[1,3,4] capacity=3 noNewUpload=true noFifoVictim=true")
        } finally {f.close()}
    }
    @Test fun tenRestoredStrokesRespectCapacityLodBudgetsAndFifo() {
        val f=Fixture(restore=true)
        try {
            f.paths=(1L..10).map(::path)
            f.until("Ten mature restored sources at a frozen clock",advance=0) {f.settled()}
            inst.runOnMainSync {assertEquals(10,f.renderer.uploads);assertTrue(f.renderer.leafMetrics().triangles>0)}
            f.paths=f.paths+path(11)
            f.until("Restore FIFO settles under original budgets") {f.settled()}
            inst.runOnMainSync {
                assertEquals((2L..11).toList(),f.renderer.retainedIds())
                assertTrue(f.maxRetractions<=2);assertEquals(0,f.renderer.leafMetrics().failed)
                assertEquals(f.renderer.leafMetrics().planned-f.renderer.leafMetrics().retired,f.renderer.leafMetrics().active)
            }
        } finally {f.close()}
    }
    @Test fun lateRestoredSourceAtFullCapacityDoesNotEvictAnyNativeOwner() {
        val f=Fixture(restore=true)
        try {
            f.paths=(2L..11).map(::path);f.until("Initial active owners mature") {f.settled()}
            f.paths=listOf(path(1))+f.paths
            repeat(12) {f.tick()}
            inst.runOnMainSync {
                assertEquals((2L..11).toList(),f.renderer.retainedIds())
                assertTrue(f.renderer.retractingIds().isEmpty());assertEquals(10,f.renderer.sources().size)
                assertTrue(f.renderer.retract(2,f.now))
            }
            f.until("Late localization fills only a genuinely free slot") {
                f.renderer.retainedIds()==listOf(1L)+(3L..11).toList() && f.renderer.retractingIds().isEmpty()
            }
        } finally {f.close()}
    }
    @Test fun matureEraseShrinksExistingInstancesAndRetiresOnlyItsOwnMesh() {
        val f=Fixture()
        try {
            f.paths=(1L..3).map(::path);f.until("Three complete curved objects") { f.settled() }
            var before=emptyMap<String,Float>();var stable=emptyMap<String,Float>()
            var mesh:com.pico.spatial.core.ecs.resource.MeshResource?=null
            var initialRings=0
            inst.runOnMainSync {
                val hit=IvyErasePicker.pick(SurfaceRay(SurfacePoint(1f,.08f*kotlin.math.sin(2f)+.02f,0f),SurfacePoint(0f,0f,-1f)),
                    f.walls,f.renderer.eraseCandidates())
                assertEquals(2L,hit!!.id)
                before=f.renderer.instanceScales(2);stable=f.renderer.instanceScales(1)
                initialRings=f.renderer.ringCounts().getValue(2)
                mesh=f.root.getChildren().first { it.getName()=="IvyAuthoredStem_2" }.components[ModelComponent::class.java]!!.mesh
                assertTrue(f.renderer.retract(2,f.now));assertFalse(f.renderer.retract(2,f.now))
                assertEquals(listOf(1L,3L),f.renderer.retainedIds())
                assertTrue(mesh!!.valid);assertEquals(before,f.renderer.instanceScales(2))
                assertFalse(f.renderer.eraseCandidates().any { it.path.id==2L })
            }
            // Source-arc ceil deliberately holds the first ring until both the leaf lead-in
            // and its geometric span have passed. Inspect mid-animation, not at that boundary.
            repeat(16) { f.tick() }
            inst.runOnMainSync {
                assertTrue(mesh!!.valid)
                assertTrue(f.renderer.ringCounts().getValue(2)<initialRings)
                val current=f.renderer.instanceScales(2)
                assertTrue(current.any { it.value<before.getValue(it.key) })
                assertTrue(current.all { it.value<=before.getValue(it.key) })
                assertEquals(stable,f.renderer.instanceScales(1))
            }
            f.until("Retraction finishes and all owned native instances are gone") { f.renderer.retractingIds().isEmpty() }
            inst.runOnMainSync {
                assertFalse(mesh!!.valid);assertEquals(listOf(1L,3L),f.renderer.retainedIds())
                assertTrue(f.renderer.instanceScales(2).isEmpty())
                assertFalse(models(f.root).flatMap { it.meshInstances?.getAllIds().orEmpty() }.any { it.startsWith("2_") })
                assertEquals(stable,f.renderer.instanceScales(1))
            }
        } finally { f.close() }
    }
    @Test fun rapidFifoAndManualRequestsUseTwoSlotsAndEventuallyKeepAllNewFoliage() {
        val f=Fixture()
        try {
            f.paths=(1L..10).map(::path);f.until("Ten complete objects") { f.settled() }
            inst.runOnMainSync {
                assertTrue(f.renderer.retract(1,f.now));assertTrue(f.renderer.retract(2,f.now))
                assertFalse(f.renderer.retract(3,f.now));assertEquals(8,f.renderer.retainedIds().size)
            }
            f.paths=f.paths+(11L..20).map(::path)
            f.until("Bounded queue drains all rapid completions with complete retained foliage") {
                f.renderer.retainedIds()==(11L..20).toList() && f.settled()
            }
            inst.runOnMainSync {
                val expected=f.paths.sumOf { IvyLeafPlan.create(IvyStemSource(it,f.w.normal)).size }
                assertEquals(expected,f.renderer.leafMetrics().visible)
                assertEquals(expected,f.renderer.leafMetrics().retainedLeaves)
                assertEquals(0,f.renderer.leafMetrics().pending)
                val timings=f.retractionMicros.sorted()
                Log.i(RoomIvySession.TAG,"IVY_RETRACTION_STRESS retained=${f.renderer.retainedIds()} leaves=$expected maxVisual=${f.maxVisual} maxRetractions=${f.maxRetractions} maxTickMicros=${f.maxTickMicros} reverseMedianMicros=${timings[timings.size/2]} reverseP95Micros=${timings[timings.size*95/100]} reverseMaxMicros=${timings.last()} leafTriangles=${f.renderer.leafMetrics().triangles} stemTriangles=${f.renderer.submittedTriangles()} offscreenFixture=true")
            }
        } finally { f.close() }
    }
    @Test fun growingEraseNeverAddsUnrevealedLeavesAndRepeatedTeardownCancelsRetractions() {
        repeat(3) { cycle ->
            val f=Fixture()
            try {
                val id=50L+cycle;f.paths=listOf(path(id))
                f.until("Leaf templates and growing stroke accepted",0) { f.renderer.leafStats().first && id in f.renderer.retainedIds() }
                f.until("Actual partly grown mesh and foliage",33) { f.renderer.leafStats().second>0 && f.renderer.completeCount()==0 }
                var before=emptyMap<String,Float>()
                inst.runOnMainSync { before=f.renderer.instanceScales(id);assertTrue(f.renderer.retract(id,f.now)) }
                repeat(8) { f.tick() }
                inst.runOnMainSync {
                    val after=f.renderer.instanceScales(id)
                    assertTrue(after.keys.all { it in before });assertTrue(after.all { it.value<=before.getValue(it.key) })
                    assertTrue(f.renderer.retractingIds().contains(id))
                }
                // Hiding pauses the clock, and re-showing never resurrects unrevealed foliage.
                f.tick(5000,false);f.tick(0,false)
                inst.runOnMainSync { assertTrue(f.renderer.retractingIds().contains(id)) }
                if(cycle==0) f.until("Growing-stroke retraction finishes after visibility resumes") { f.renderer.sources().isEmpty() }
                if(cycle==1) {
                    // No longer supported on its old wall: hidden retraction must not block the queue forever.
                    repeat(50) {
                        inst.runOnMainSync {
                            val retired=f.renderer.render(f.paths,emptyMap(),true,f.now)
                            f.paths=f.paths.filterNot { it.id in retired }
                        }
                        f.now+=33;SystemClock.sleep(5)
                    }
                    inst.runOnMainSync { assertTrue(f.renderer.sources().isEmpty()) }
                }
                // Last cycle deliberately closes while retraction is still active.
            } finally { f.close() }
        }
    }
}
