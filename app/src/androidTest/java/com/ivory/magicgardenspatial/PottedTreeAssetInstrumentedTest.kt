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
class PottedTreeAssetInstrumentedTest {
    @Test fun replacementHasVerifiedCacheCoreGeometryAndOpaqueEmbeddedPbr() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val definition=SpatialAssetCatalog.TodoTreeOriginal
        val directory=File(app.cacheDir,"potted-tree-test-${UUID.randomUUID()}")
        try {
            val file=AssetCache(directory).prepare(definition) { app.assets.open(definition.assetPath) }
            assertEquals(definition.byteSize,file.length())
            val bytes=file.readBytes(); val header=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(0x46546c67,header.int); assertEquals(2,header.int); assertEquals(bytes.size,header.int)
            val jsonSize=header.int; assertEquals(0x4e4f534a,header.int)
            val json=JSONObject(String(bytes,20,jsonSize,Charsets.UTF_8).trimEnd(' ','\u0000'))
            assertFalse(json.has("extensionsUsed")); assertFalse(json.has("extensionsRequired"))
            assertEquals("39a156f5434e2eec55ff11917520bc6772afbe6926e8aea49d0ba15023afb2a3",
                json.getJSONObject("extras").getString("sourceSha256"))
            assertEquals(1,json.getJSONArray("nodes").length())
            val primitive=json.getJSONArray("meshes").getJSONObject(0).getJSONArray("primitives").getJSONObject(0)
            assertEquals(57572,json.getJSONArray("accessors").getJSONObject(primitive.getInt("indices")).getInt("count")/3)
            val material=json.getJSONArray("materials").getJSONObject(0)
            assertEquals("OPAQUE",material.optString("alphaMode","OPAQUE"))
            assertTrue(material.getJSONObject("pbrMetallicRoughness").has("baseColorTexture"))
            assertTrue(material.getJSONObject("pbrMetallicRoughness").has("metallicRoughnessTexture"))
            assertTrue(material.has("normalTexture"))
            assertEquals(3,json.getJSONArray("images").length())
            for(i in 0..2) {
                val image=json.getJSONArray("images").getJSONObject(i)
                assertFalse(image.has("uri"))
                val view=json.getJSONArray("bufferViews").getJSONObject(image.getInt("bufferView"))
                val options=android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                android.graphics.BitmapFactory.decodeByteArray(bytes,28+jsonSize+view.optInt("byteOffset"),view.getInt("byteLength"),options)
                assertEquals(if(i==0) 2048 else 1024,options.outWidth)
                assertEquals(options.outWidth,options.outHeight)
            }
            var reopened=false
            AssetCache(directory).prepare(definition) { reopened=true; app.assets.open(definition.assetPath) }
            assertFalse("A valid cache must not re-extract",reopened)
        } finally { directory.deleteRecursively() }
    }
}
