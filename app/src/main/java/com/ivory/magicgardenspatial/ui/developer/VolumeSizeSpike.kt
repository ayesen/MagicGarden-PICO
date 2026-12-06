package com.ivory.magicgardenspatial.ui.developer

import android.content.Context
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import com.pico.spatial.ui.platform.resize.SpatialContainerUtils

/**
 * v1.1 feasibility spike (DEV only, in memory only): can the Shared Space volume change size at runtime?
 * Nothing is saved; plants, panels and saved placements are not moved by it. While [selected] is null the
 * volume uses exactly the shipped constraints. Record: V1.1-FEASIBILITY.md section 1.
 */
object VolumeSizeSpike {
    /** Sizes in dp, the unit of the manifest default size (2500 x 2400 x 1600 dp). */
    data class Preset(val name: String, val widthDp: Int, val heightDp: Int, val depthDp: Int)
    val presets = listOf(
        Preset("Tree only", 1200, 1500, 1000),
        Preset("Two plants", 1900, 1900, 1300),
        Preset("Full", 2500, 2400, 1600),
    )
    /** null = shipped behaviour (minimum size only). */
    val selected = mutableStateOf<Preset?>(null)
    /** Set by the Shared scene: one line with the measured volume and where each plant is. */
    @Volatile var reporter: (() -> String)? = null

    fun next(): Preset? {
        val index = presets.indexOf(selected.value)
        selected.value = presets.getOrNull(index + 1)
        Log.i(TAG, "VOLUME_SPIKE_SELECT preset=${selected.value?.name ?: "off"}")
        return selected.value
    }

    /** Second mechanism: ask the system to resize the window directly (width and height in pixels; no depth). */
    fun forceResize(context: Context, preset: Preset): Boolean {
        val density = context.resources.displayMetrics.density
        val sent = SpatialContainerUtils.resizeCurrentWindowContainer(context,
            (preset.widthDp * density).toInt(), (preset.heightDp * density).toInt())
        Log.i(TAG, "VOLUME_SPIKE_FORCE preset=${preset.name} sent=$sent density=$density")
        return sent
    }

    fun report(reason: String): String = (reporter?.invoke() ?: "no Shared scene").also { Log.i(TAG, "VOLUME_SPIKE_REPORT reason=$reason $it") }

    private const val TAG = "MagicGardenVolume"
}
