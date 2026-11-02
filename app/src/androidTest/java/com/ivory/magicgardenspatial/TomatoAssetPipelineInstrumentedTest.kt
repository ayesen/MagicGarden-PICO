package com.ivory.magicgardenspatial

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.assets.AssetCache
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TomatoAssetPipelineInstrumentedTest {
    @Test fun optimizedTripoIsCoreGltfWithBoundedGeometryAndEmbeddedPbrMaps() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val definition=SpatialAssetCatalog.TripoClockPotatoRuntime
        val directory=File(app.cacheDir,"tripo-runtime-test-"+UUID.randomUUID())
        try {
            val file=AssetCache(directory).prepare(definition) { app.assets.open(definition.assetPath) }
            assertEquals(definition.byteSize,file.length())
            val bytes=file.readBytes()
            val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int); assertEquals(2,header.int); assertEquals(bytes.size,header.int)
            val size=header.int; assertEquals(0x4e4f534a,header.int)
            val json=JSONObject(String(bytes,20,size,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertFalse(json.has("extensionsRequired")); assertFalse(json.has("extensionsUsed"))
            assertEquals(SpatialAssetCatalog.TripoClockPotato.sha256,json.getJSONObject("extras").getString("sourceSha256"))
            assertEquals(1,json.getJSONArray("nodes").length()); assertEquals(1,json.getJSONArray("meshes").length())
            assertEquals(1,json.getJSONArray("materials").length()); assertEquals(3,json.getJSONArray("images").length())
            val primitive=json.getJSONArray("meshes").getJSONObject(0).getJSONArray("primitives").getJSONObject(0)
            assertEquals(117791,json.getJSONArray("accessors").getJSONObject(primitive.getInt("indices")).getInt("count")/3)
            for(i in 0..2) {
                val image=json.getJSONArray("images").getJSONObject(i)
                assertFalse(image.has("uri"))
                val view=json.getJSONArray("bufferViews").getJSONObject(image.getInt("bufferView"))
                val binStart=28+size
                val options=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                android.graphics.BitmapFactory.decodeByteArray(bytes,binStart+view.optInt("byteOffset"),view.getInt("byteLength"),options)
                assertEquals(if(i==0) 2048 else 1024,options.outWidth)
                assertEquals(options.outWidth,options.outHeight)
            }
        } finally { directory.deleteRecursively() }
    }
    @Test fun packagedTripoRetainsEmbeddedTexturesAndGeometry() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val definition=SpatialAssetCatalog.TripoClockPotato
        val directory=File(app.cacheDir,"tripo-test-"+UUID.randomUUID())
        try {
            val file=AssetCache(directory).prepare(definition) { app.assets.open(definition.assetPath) }
            assertEquals(definition.byteSize,file.length())
            val bytes=file.readBytes()
            val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int); assertEquals(2,header.int); assertEquals(bytes.size,header.int)
            val jsonSize=header.int; assertEquals(0x4e4f534a,header.int)
            val json=JSONObject(String(bytes,20,jsonSize,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertEquals(1,json.getJSONArray("meshes").length())
            assertEquals(1,json.getJSONArray("materials").length())
            assertEquals(3,json.getJSONArray("images").length())
            assertEquals(3,json.getJSONArray("textures").length())
            for(i in 0..2) {
                val image=json.getJSONArray("images").getJSONObject(i)
                assertTrue(image.has("bufferView")); assertFalse(image.has("uri"))
            }
            val primitive=json.getJSONArray("meshes").getJSONObject(0).getJSONArray("primitives").getJSONObject(0)
            assertEquals(1963184,json.getJSONArray("accessors").getJSONObject(primitive.getInt("indices")).getInt("count")/3)
            val material=json.getJSONArray("materials").getJSONObject(0)
            assertTrue(material.getJSONObject("pbrMetallicRoughness").has("baseColorTexture"))
            assertTrue(material.getJSONObject("pbrMetallicRoughness").has("metallicRoughnessTexture"))
            assertTrue(material.has("normalTexture"))
        } finally { directory.deleteRecursively() }
    }
    @Test fun packagedGlbExtractsWithExpectedGeometryAndMaterialContract() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val definition=SpatialAssetCatalog.TomatoClock
        val directory=File(app.cacheDir,"asset-test-${UUID.randomUUID()}")
        try {
            val file=AssetCache(directory).prepare(definition) { app.assets.open(definition.assetPath) }
            assertEquals(definition.byteSize,file.length())
            val bytes=file.readBytes(); val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int); assertEquals(2,header.int); assertEquals(bytes.size,header.int)
            val jsonSize=header.int; assertEquals(0x4e4f534a,header.int)
            val json=JSONObject(String(bytes,20,jsonSize,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertEquals(95,json.getJSONArray("meshes").length())
            assertEquals(11,json.getJSONArray("materials").length())
            assertFalse(json.has("images")); assertFalse(json.has("textures")); assertFalse(json.has("animations"))
            val buffer=json.getJSONArray("buffers").getJSONObject(0)
            assertFalse(buffer.has("uri"))
        } finally { directory.deleteRecursively() }
    }
    @Test fun packagedRuntimeBatchKeepsMaterialAndTriangleContract() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val definition=SpatialAssetCatalog.TomatoClockRuntime
        val directory=File(app.cacheDir,"runtime-test-"+UUID.randomUUID())
        try {
            val file=AssetCache(directory).prepare(definition) { app.assets.open(definition.assetPath) }
            val bytes=file.readBytes(); val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int); assertEquals(2,header.int); assertEquals(bytes.size,header.int)
            val jsonSize=header.int; assertEquals(0x4e4f534a,header.int)
            val json=JSONObject(String(bytes,20,jsonSize,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertEquals(1,json.getJSONArray("nodes").length()); assertEquals(1,json.getJSONArray("meshes").length())
            assertEquals(11,json.getJSONArray("materials").length())
            assertEquals(SpatialAssetCatalog.TomatoClock.sha256,json.getJSONObject("extras").getString("sourceSha256"))
            val primitives=json.getJSONArray("meshes").getJSONObject(0).getJSONArray("primitives")
            val accessors=json.getJSONArray("accessors"); var triangles=0
            for(i in 0 until primitives.length()) triangles+=accessors.getJSONObject(primitives.getJSONObject(i).getInt("indices")).getInt("count")/3
            assertEquals(53076,triangles)
        } finally { directory.deleteRecursively() }
    }
}
