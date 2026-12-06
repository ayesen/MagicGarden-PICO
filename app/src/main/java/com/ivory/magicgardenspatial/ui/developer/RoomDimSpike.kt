package com.ivory.magicgardenspatial.ui.developer

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.pico.spatial.ui.foundation.dsl.Brightness
import java.io.File

/**
 * v1.1 feasibility spike (DEV only, debug builds only): can the real room be dimmed behind the garden on
 * SDK 6.2.8 without the virtual environment? Record: V1.1-ROOM-DIM-SPIKE.md.
 *
 * - The documented dimming API (`SpatialNavigator.openStage(..., surroundingsEffect)`,
 *   `StageSurroundingsEffectManager.updateSurroundingsEffect`) is **not in the 6.2.8 binary**. The functions
 *   that carry a dimming value in 6.2.8 (`SUISpatialContainerManager.openStage`,
 *   `SpatialContainerManager.openStageForResult`) are SDK-internal: the compiler refuses them. Not usable.
 * - What 6.2.8 does offer publicly is the Stage declaration's `brightness` (Automatic, Bright, Dim, Dark).
 *   The documentation only calls it "Stage's brightness"; whether it darkens the real room is not stated.
 *   It is fixed when the app declares its Stage, at app start. This spike lets a DEV choice pick it, so the
 *   effect can be looked at on a headset.
 *
 * The choice is one small marker file in the app's files (`dev-room-dim-spike.txt`), read once per app start.
 * No marker, an unknown value or a release build = [Choice.Off] = the unchanged Stage declaration. The style
 * stays Mixed; walls, Ivy and saves are not involved.
 */
object RoomDimSpike {
    enum class Choice(val label: String) {
        Off("off (normal)"), Bright("Bright"), Dim("Dim"), Dark("Dark");
        val brightness: Brightness? get() = when (this) { Off -> null; Bright -> Brightness.Bright; Dim -> Brightness.Dim; Dark -> Brightness.Dark }
    }

    const val FILE = "dev-room-dim-spike.txt"
    const val TAG = "MagicGardenRoomDim"

    /** What this app run declared its garden Stage with. Set once by [start] before the Stage is declared. */
    @Volatile var applied: Choice = Choice.Off; private set

    private fun debug(context: Context) = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    fun parse(text: String?): Choice = Choice.entries.firstOrNull { it.name == text?.trim() } ?: Choice.Off

    /** The saved DEV choice; Off in a release build and whenever the marker cannot be read. */
    fun read(context: Context): Choice = if (!debug(context)) Choice.Off else try {
        File(context.filesDir, FILE).takeIf { it.isFile }?.readText(Charsets.UTF_8).let(::parse)
    } catch (e: Exception) { Choice.Off }

    /** Called once at app start, before the Stage is declared. Never throws. */
    fun start(context: Context) {
        applied = read(context)
        val value = try { applied.brightness?.value } catch (e: Throwable) { null }
        Log.i(TAG, "ROOM_DIM_START choice=${applied.name} frameworkValue=$value")
    }

    /** Stores the next choice for the next app start. Off removes the marker. */
    fun next(context: Context): Choice {
        if (!debug(context)) return Choice.Off
        val next = Choice.entries[(read(context).ordinal + 1) % Choice.entries.size]
        try {
            val file = File(context.filesDir, FILE)
            if (next == Choice.Off) file.delete() else file.writeText(next.name, Charsets.UTF_8)
        } catch (e: Exception) { Log.w(TAG, "ROOM_DIM_SELECT_FAILED", e) }
        Log.i(TAG, "ROOM_DIM_SELECT next=${read(context).name} appliedNow=${applied.name}")
        return read(context)
    }
}
