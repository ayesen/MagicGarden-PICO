package com.ivory.magicgardenspatial

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.data.assets.AssetCache
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.simulation.*
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LowPolyPlantInstrumentedTest {
    /** Explicit opt-in capture probe only; holds the real isolated app, not a rendered mockup. */
    @Test fun captureSharedAndFullForManualReview() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        if(InstrumentationRegistry.getArguments().getString("plantCapture")!="true") return
        fun await(message:String,condition:()->Boolean) {
            val end=SystemClock.elapsedRealtime()+90_000
            while(SystemClock.elapsedRealtime()<end) {if(condition()) return;SystemClock.sleep(100)}
            fail(message)
        }
        fun click(label:String) {
            await("Capture navigation $label") {
                var clicked=false
                inst.runOnMainSync {
                    fun node(n:SemanticsNode):Boolean {
                        val match=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label}
                        if(match && n.config.contains(SemanticsActions.OnClick)) return n.config[SemanticsActions.OnClick].action?.invoke()==true
                        return n.children.any(::node)
                    }
                    fun view(v:View):Boolean {
                        if(v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                        return v is ViewGroup && (0 until v.childCount).any {view(v.getChildAt(it))}
                    }
                    clicked=WindowInspector.getGlobalWindowViews().any(::view)
                }
                clicked
            }
        }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        await("Shared plants") {GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.TODO_TREE)!=null}
        SystemClock.sleep(2000)
        android.util.Log.i("MagicGardenBenchmark","PLANT_CAPTURE_SHARED_READY")
        SystemClock.sleep(40_000)
        click("Enter Garden")
        await("Full plants") {com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene.livePlants.get()>=2}
        SystemClock.sleep(2000)
        android.util.Log.i("MagicGardenBenchmark","PLANT_CAPTURE_FULL_READY")
        SystemClock.sleep(40_000)
        click("Back to Workspace")
    }

    /** CPU decoder comparison only: native importer and GPU uploads are measured together elsewhere. */
    @Test fun compareAndroidTextureDecodeAndDecodedStorage() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        for(asset in listOf(SpatialAssetCatalog.TodoTreeOriginal,SpatialAssetCatalog.TodoTree,
            SpatialAssetCatalog.TripoClockPotatoRuntime,SpatialAssetCatalog.PomodoroPlant)) {
            val bytes=app.assets.open(asset.assetPath).use {it.readBytes()}
            val length=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            val g=JSONObject(String(bytes,20,length,Charsets.UTF_8).trimEnd(' ','\u0000'))
            val images=g.getJSONArray("images");val samples=mutableListOf<Double>();var decodedBytes=0L
            repeat(5) {
                val start=SystemClock.elapsedRealtimeNanos();var count=0L
                for(i in 0 until images.length()) {
                    val v=g.getJSONArray("bufferViews").getJSONObject(images.getJSONObject(i).getInt("bufferView"))
                    val bitmap=checkNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes,28+length+v.optInt("byteOffset"),v.getInt("byteLength")))
                    count+=bitmap.byteCount;bitmap.recycle()
                }
                decodedBytes=count;samples+=(SystemClock.elapsedRealtimeNanos()-start)/1_000_000.0
            }
            assertEquals(if(images.length()==1) 16L*1024*1024 else 24L*1024*1024,decodedBytes)
            println("PLANT_TEXTURE_RESULT "+JSONObject().put("asset",asset.id).put("decodedBytes",decodedBytes)
                .put("medianCpuDecodeMs",samples.sorted()[2]).put("samplesMs",org.json.JSONArray(samples)))
        }
    }

    @Test fun suppliedRetopologyHasVerifiedCoreGeometryAndSingleEmbeddedColorMap() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        for((asset,triangles,vertices) in listOf(Triple(SpatialAssetCatalog.TodoTree,9162,12966),Triple(SpatialAssetCatalog.PomodoroPlant,11178,13307))) {
            val directory=File(app.cacheDir,"lowpoly-contract-${UUID.randomUUID()}")
            val cache=AssetCache(directory)
            val file=cache.prepare(asset) {app.assets.open(asset.assetPath)}
            val bytes=file.readBytes();val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int);assertEquals(2,header.int);assertEquals(bytes.size,header.int)
            val length=header.int;assertEquals(0x4e4f534a,header.int)
            val g=JSONObject(String(bytes,20,length,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertEquals(1,g.getJSONArray("nodes").length());assertEquals(1,g.getJSONArray("meshes").length())
            assertEquals(1,g.getJSONArray("materials").length());assertEquals(1,g.getJSONArray("images").length())
            assertEquals(1,g.getJSONArray("textures").length());assertEquals(0,g.optJSONArray("extensionsRequired")?.length() ?: 0)
            val primitives=g.getJSONArray("meshes").getJSONObject(0).getJSONArray("primitives")
            assertEquals(1,primitives.length());val p=primitives.getJSONObject(0)
            val accessors=g.getJSONArray("accessors")
            assertEquals(triangles,accessors.getJSONObject(p.getInt("indices")).getInt("count")/3)
            assertEquals(vertices,accessors.getJSONObject(p.getJSONObject("attributes").getInt("POSITION")).getInt("count"))
            val material=g.getJSONArray("materials").getJSONObject(0)
            assertEquals("OPAQUE",material.optString("alphaMode","OPAQUE"));assertFalse(material.has("normalTexture"))
            val image=g.getJSONArray("images").getJSONObject(0);assertFalse(image.has("uri"))
            val view=g.getJSONArray("bufferViews").getJSONObject(image.getInt("bufferView"))
            val options=android.graphics.BitmapFactory.Options().apply {inJustDecodeBounds=true}
            android.graphics.BitmapFactory.decodeByteArray(bytes,28+length+view.optInt("byteOffset"),view.getInt("byteLength"),options)
            assertEquals(2048,options.outWidth);assertEquals(2048,options.outHeight)
            var reopened=false
            assertEquals(file,cache.prepare(asset) {reopened=true;app.assets.open(asset.assetPath)})
            assertFalse(reopened)
        }
    }

    @Test fun productionModelsKeepEnvelopeRayTargetsAndIndependentDrag() {
        val inst=InstrumentationRegistry.getInstrumentation();val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val deadline=SystemClock.elapsedRealtime()+90_000
        while(SystemClock.elapsedRealtime()<deadline) {
            var ready=false
            inst.runOnMainSync {ready=GardenInputDiagnostics.scene?.get()?.let {
                it.plantRoot(SpatialObjectType.TODO_TREE)!=null && it.plantRoot(SpatialObjectType.TOMATO_CLOCK)!=null
            }==true}
            if(ready) break
            SystemClock.sleep(50)
        }
        // Native physics registration follows entity insertion by several frames.
        SystemClock.sleep(1000)
        // v1.1 review round 2: Workspace plants grow in from a small size; measure them at rest.
        val grown=SystemClock.elapsedRealtime()+30_000
        while(SystemClock.elapsedRealtime()<grown && com.ivory.magicgardenspatial.content.GardenArrivalDiagnostics.arriving.isNotEmpty()) SystemClock.sleep(50)
        SystemClock.sleep(300)
        inst.runOnMainSync {
            val scene=checkNotNull(GardenInputDiagnostics.scene?.get())
            val roots=listOf(checkNotNull(scene.plantRoot(SpatialObjectType.TODO_TREE)),checkNotNull(scene.plantRoot(SpatialObjectType.TOMATO_CLOCK)))
            val expected=listOf(PottedTreeColliderGeometry.envelope,checkNotNull(SpatialAssetCatalog.PomodoroPlant.displayEnvelopeMeters))
            for(i in roots.indices) {
                val root=roots[i];val other=roots[1-i];val pose=root.snapshotObjectForTest();val otherPose=other.snapshotObjectForTest()
                assertTrue(root.enabled);assertNotNull(root.components[CollisionComponent::class.java]);assertNotNull(root.components[InteractableComponent::class.java])
                // v1.1 review round 2: after the Workspace grow-in the visual sits under a growth pivot (scale 1 at rest).
                val model=root.getChildren().firstOrNull {it.getName().startsWith("PlantArrivalPivot_")}?.getChildren()?.first() ?: root.getChildren().first();val bounds=model.getVisualBounds(root,true,true)
                assertEquals(expected[i].x,bounds.size.x,.001f);assertEquals(expected[i].y,bounds.size.y,.001f);assertEquals(expected[i].z,bounds.size.z,.001f)
                assertEquals(0f,bounds.center.x,.001f);assertEquals(0f,bounds.center.y,.001f);assertEquals(0f,bounds.center.z,.001f)
                var slots=0
                fun materials(e:Entity) {e.components[ModelComponent::class.java]?.let {slots+=it.materials.size};e.getChildren().forEach(::materials)}
                materials(model);assertEquals(1,slots)
                val parent=checkNotNull(root.getParent());val b=model.getVisualBounds(parent,true,true)
                val hits=checkNotNull(parent.scene).rayCast(Vector3(b.center.x,b.center.y,b.max.z+.1f),Vector3(0f,0f,-1f),1f,CollisionCastHitMode.ALL,CollisionGroup(),parent).results
                assertTrue("Body ray must resolve the same plant",hits.any {scene.resolve(it.entity)?.root===root})
                val drag=PotDragHandler(scene,{}, {})
                try {
                    drag.start(root);assertEquals(scene.resolve(root)!!.id,drag.activeId)
                    drag.drag(Offset3D(if(pose.position.x>0) -24f else 24f,0f,0f),root)
                    assertNotEquals(pose.position,root.snapshotObjectForTest().position)
                    assertEquals(otherPose,other.snapshotObjectForTest())
                    drag.release("LOWPOLY_TEST_RELEASE");assertNull(drag.activeId)
                } finally {drag.release("LOWPOLY_TEST_CLEANUP");root.applyTransform(pose)}
                assertEquals(pose,root.snapshotObjectForTest())
            }
        }
    }

    private fun Entity.snapshotObjectForTest():PotTransform {
        val t=transform();val p=t.position;val q=t.quaternion;val s=t.scaleVector
        return PotTransform(PotVector(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w),PotVector(s.x,s.y,s.z))
    }
}
