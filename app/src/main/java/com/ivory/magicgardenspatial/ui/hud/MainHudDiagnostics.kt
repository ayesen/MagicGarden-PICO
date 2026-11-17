package com.ivory.magicgardenspatial.ui.hud

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PotVector

/** Numeric native/render evidence; never holds an Entity, View or Activity. */
internal data class HudNativeStatus(
    val created: Boolean = false, val attached: Boolean = false, val inScene: Boolean = false,
    val enabled: Boolean = false, val insideVolume: Boolean = false,
    val correctScale: Boolean = false, val forwardFacing: Boolean = false,
    val synchronized: Boolean = false,
    val position: PotVector = PotVector(), val half: PotVector = PotVector(),
    val widthMeters: Float = 0f, val heightMeters: Float = 0f,
)

internal object MainHudDiagnostics {
    @Volatile var scene:java.lang.ref.WeakReference<com.ivory.magicgardenspatial.content.MainHudScene>?=null
    @Volatile var native = HudNativeStatus()
    @Volatile var canvasWidth = 0
    @Volatile var canvasHeight = 0
    @Volatile var painted = false
    @Volatile var titleRayHit = false
    @Volatile var buttonRayBlocked = false
    @Volatile var dragStarts = 0
    @Volatile var dragUpdates = 0
    @Volatile var transformMoves = 0

    fun measured(width: Int, height: Int) {
        canvasWidth = width; canvasHeight = height
        Log.i("MagicGardenInput", "HUD_CANVAS measured=${width}x$height")
    }
    fun painted() {
        if (!painted) Log.i("MagicGardenInput", "HUD_CANVAS painted=true size=${canvasWidth}x$canvasHeight")
        painted = true
    }
}
