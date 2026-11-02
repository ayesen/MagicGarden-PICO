package com.ivory.magicgardenspatial

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.roomgarden.*
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.ivy.*
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.math.Vector3
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Offscreen native resource/profile fixture; no production controller, plane or save injection. */
@RunWith(AndroidJUnit4::class)
class IvyLeafAssetsInstrumentedTest {
    @Test fun sequentialStrokesShareFourInstanceBatchesAndRetireOnlyRenderFoliage() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        fun profile(phase:String) {
            val runtime=Runtime.getRuntime()
            Log.i(RoomIvySession.TAG,"IVY_LEAF_PROFILE phase=$phase javaBytes=${runtime.totalMemory()-runtime.freeMemory()} nativeBytes=${Debug.getNativeHeapAllocatedSize()} appPssKb=${Debug.getPss()}")
        }
        lateinit var root:Entity;lateinit var renderer:IvyLeafRenderer
        val parents=mutableListOf<Entity>();val sources=mutableListOf<IvyStemSource>()
        inst.runOnMainSync { profile("before_load");root=Entity();renderer=IvyLeafRenderer(app,root) }
        try {
            val end=SystemClock.uptimeMillis()+120_000
            var ready=false
            while(!ready && SystemClock.uptimeMillis()<end) { inst.runOnMainSync { ready=renderer.ready };SystemClock.sleep(100) }
            assertTrue("All four optimized assets and batches load",ready)
            inst.runOnMainSync {
                profile("templates_loaded")
                var now=0L
                val pose=IvyWallPose(SurfacePoint(0f,0f,0f))
                repeat(20) { i ->
                    val id=i.toLong();val parent=Entity();root.addChild(parent);parents.add(parent)
                    parent.transform().setPosition(Vector3(i*0.02f,0f,-1f))
                    val source=IvyStemSource(IvyPath(id,"test-only",(0..150).map { SurfacePoint(it*0.01f,0f,0f) }),SurfacePoint(0f,0f,1f))
                    sources.add(source);renderer.register(source)
                    val requestsBefore=renderer.metrics().requested
                    renderer.beginFrame();renderer.render(id,parent,true,0f,now,pose)
                    assertEquals("Unrevealed paths reserve no slots",requestsBefore,renderer.metrics().requested)
                    now+=33;renderer.beginFrame();renderer.render(id,parent,true,0.10f,now,pose)
                    assertTrue("Every later stroke receives a growing leaf",renderer.count()>0)
                    fun models(entity:Entity):List<ModelComponent> = listOfNotNull(entity.components[ModelComponent::class.java])+entity.getChildren().flatMap(::models)
                    val batches=models(root).filter { it.meshInstances!=null }
                    val first=batches.firstNotNullOfOrNull { it.meshInstances!!.get("${id}_0") }
                    assertNotNull("Newest stroke creates a leaf before stem completion",first)
                    assertTrue(first!!.transform.scale.x<1f)
                    repeat(7) { now+=33;renderer.beginFrame();renderer.render(id,parent,true,1.5f,now,pose) }
                    now+=1000;renderer.beginFrame();renderer.render(id,parent,true,1.5f,now,pose)
                    assertEquals(minOf((i+1)*6,24),renderer.count())
                    assertEquals(renderer.count(),renderer.matureCount())
                    assertEquals(0,renderer.metrics().failed)
                    assertEquals("Original authored points retained",151,source.path.points.size)
                    // Retired strokes still rendered by the stem loop must not reclaim slots.
                    if(i>=4) { renderer.beginFrame();renderer.render(id-4,parents[i-4],true,1.5f,now,pose);assertEquals(24,renderer.count()) }
                }
                fun models(entity:Entity):List<ModelComponent> = listOfNotNull(entity.components[ModelComponent::class.java])+entity.getChildren().flatMap(::models)
                val batches=models(root).filter { it.meshInstances!=null };val templates=models(root).filter { it.meshInstances==null }
                assertEquals(4,batches.size);assertEquals(0,templates.size)
                assertEquals(24,batches.sumOf { it.meshInstances!!.count })
                assertEquals("Only four shared mesh resources serve all 24 instances",4,batches.map { it.mesh }.toSet().size)
                assertEquals("Only four imported material resources",4,batches.map { it.materials[0] }.toSet().size)
                val stable=renderer.metrics().updates
                repeat(5) { now+=33;renderer.beginFrame();parents.forEachIndexed { i,p -> renderer.render(i.toLong(),p,true,1.5f,now,pose) } }
                assertEquals("Mature static leaves issue zero transform updates",stable,renderer.metrics().updates)
                val last=parents.last();last.transform().setPosition(Vector3(1f,2f,-3f))
                now+=33;renderer.beginFrame();renderer.render(19,last,true,1.5f,now,pose.copy(position=SurfacePoint(1f,2f,-3f)))
                val placement=IvyLeafPlan.create(sources.last()).first()
                val expected=last.convertPositionTo(Vector3(placement.point.x,placement.point.y,placement.point.z),root)
                val actual=batches.firstNotNullOfOrNull { it.meshInstances!!.get("19_0") }!!.transform.position
                assertEquals(expected.x,actual.x,0.00001f);assertEquals(expected.y,actual.y,0.00001f);assertEquals(expected.z,actual.z,0.00001f)
                now+=33;renderer.beginFrame();renderer.render(19,last,false,1.5f,now,pose)
                assertEquals(18,renderer.metrics().visible);assertEquals(24,renderer.count())
                repeat(7) { now+=33;renderer.beginFrame();renderer.render(19,last,true,1.5f,now,pose) }
                assertEquals(24,renderer.metrics().visible)
                assertEquals(120,renderer.metrics().created);assertEquals(96,renderer.metrics().retired)
                profile("twenty_strokes_24_resident")
                Log.i(RoomIvySession.TAG,"IVY_LEAF_OPT_NATIVE_PASS metrics=${renderer.metrics()} decodedModels=4 batches=4 noPerLeafEntity=true laterStroke19=true originalPaths=20")
                val resources=batches.map { it.meshInstances!! }
                renderer.close();renderer.close()
                assertEquals(0,IvyLeafRenderer.liveOwners.get())
                assertTrue("Explicit Stage instance resources released",resources.all { !it.valid })
                profile("after_cleanup")
            }
        } finally { inst.runOnMainSync { renderer.close();root.destroy();assertEquals(0,IvyLeafRenderer.liveOwners.get()) } }
    }
}
