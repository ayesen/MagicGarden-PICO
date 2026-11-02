package com.ivory.magicgardenspatial

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Measures Android CPU image decoding only; does not claim native importer/GPU upload timing. */
@RunWith(AndroidJUnit4::class)
class TextureDecodeTimingInstrumentedTest {
    @Test fun recordOriginalAndRuntimeEmbeddedTextureDecodeCost() {
        val app=InstrumentationRegistry.getInstrumentation().targetContext
        val results=JSONArray()
        for(asset in listOf(SpatialAssetCatalog.TripoClockPotato,SpatialAssetCatalog.TripoClockPotatoRuntime)) {
            val bytes=app.assets.open(asset.assetPath).use { it.readBytes() }
            val jsonSize=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
            val json=JSONObject(String(bytes,20,jsonSize,Charsets.UTF_8).trimEnd(' ','\u0000'))
            val images=json.getJSONArray("images"); val views=json.getJSONArray("bufferViews")
            for(i in 0 until images.length()) {
                val image=images.getJSONObject(i); val view=views.getJSONObject(image.getInt("bufferView"))
                val begin=SystemClock.elapsedRealtimeNanos()
                val bitmap=BitmapFactory.decodeByteArray(bytes,28+jsonSize+view.optInt("byteOffset"),view.getInt("byteLength"))
                val decodeMs=(SystemClock.elapsedRealtimeNanos()-begin)/1_000_000.0
                assertNotNull("Embedded PBR map failed Android decode",bitmap)
                results.put(JSONObject().put("asset",asset.id).put("image",image.optString("name"))
                    .put("width",bitmap!!.width).put("height",bitmap.height).put("androidCpuDecodeMs",decodeMs))
                bitmap.recycle()
            }
        }
        File(app.getExternalFilesDir(null),"texture-decode-timings.json").writeText(JSONObject()
            .put("scope","Android BitmapFactory CPU decode; excludes GLB parsing and GPU upload")
            .put("samples",results).toString(2))
    }
}
