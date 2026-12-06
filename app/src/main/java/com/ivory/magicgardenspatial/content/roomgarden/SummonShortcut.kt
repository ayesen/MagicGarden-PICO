package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.pico.spatial.tracking.controller.ControllerTrackingProvider

/**
 * Round 7 (2026-12-05): a click of a thumbstick (either controller) brings the star button and its menu in front
 * of the player. The thumbstick click is used for nothing else in the app (A / X leave an edit or an Ivy mode;
 * trigger and grip are the system's pointer).
 *
 * A read-only observer of the controller buttons, the same pattern as [EditShortcut]: it reports the rising edge
 * through [pressed], which the host reads on the main thread; it changes nothing itself. The host runs it only
 * while no item is edited and no Ivy mode is on, so it never runs next to their own controller observers.
 * Unsupported or failing controller tracking leaves the shortcut off; the star button still works.
 */
internal class SummonShortcut {
    private var provider: ControllerTrackingProvider? = null
    private var listener: ControllerTrackingProvider.ControllerActionListener? = null
    @Volatile private var down = false
    @Volatile private var edge = false

    fun start() {
        if (provider != null) return
        try {
            val input = ControllerTrackingProvider()
            val observer = ControllerTrackingProvider.ControllerActionListener { data ->
                val now = data.right.thumbstickPressed || data.left.thumbstickPressed
                if (now && !down) { edge = true; presses++ }
                down = now
            }
            input.addControllerActionListener(observer)
            input.start()
            provider = input; listener = observer; down = false; edge = false
            Log.i(TAG, "SUMMON_SHORTCUT_START support=${input.supportState}")
        } catch (e: Exception) { Log.w(TAG, "SUMMON_SHORTCUT_UNAVAILABLE", e); provider = null; listener = null }
    }

    /** True once per click since the last call. */
    fun pressed(): Boolean { val p = edge || testPress; if (p) { edge = false; testPress = false }; return p }

    fun stop() {
        val input = provider ?: return
        provider = null
        runCatching { listener?.let(input::removeControllerActionListener) }
        runCatching { input.stop() }
        listener = null; down = false; edge = false
        Log.i(TAG, "SUMMON_SHORTCUT_STOP")
    }

    companion object {
        private const val TAG = "MagicGardenInput"
        /** Diagnostics: clicks seen since the app started. */
        @Volatile var presses = 0; private set
        /** Tests only (no controller on the emulator): the next [pressed] reports one click. */
        @Volatile internal var testPress = false
    }
}
