package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.pico.spatial.tracking.controller.ControllerTrackingProvider
import com.pico.spatial.tracking.DataProvider

/**
 * v1.1 edit mode: A (right controller) or X (left) cancels the edit of a decoration, like it leaves an Ivy
 * mode. A read-only observer of the controller buttons that runs only while an item is being edited (edit
 * mode and the Ivy modes are exclusive, so it never runs next to the Ivy session's own observer). It reports
 * the rising edge through [pressed], which the host reads on the main thread; it changes nothing itself.
 * Unsupported or failing controller tracking leaves the shortcut off; the HUD's Cancel still works.
 */
internal class EditShortcut {
    private var provider: ControllerTrackingProvider? = null
    private var listener: ControllerTrackingProvider.ControllerActionListener? = null
    @Volatile private var down = false
    @Volatile private var edge = false

    fun start() {
        if (provider != null) return
        try {
            val input = ControllerTrackingProvider()
            val observer = ControllerTrackingProvider.ControllerActionListener { data ->
                val now = data.right.aButtonPressed || data.left.xButtonPressed
                if (now && !down) edge = true
                down = now
            }
            input.addControllerActionListener(observer)
            input.start()
            provider = input; listener = observer; down = false; edge = false
            Log.i(TAG, "EDIT_SHORTCUT_START support=${input.supportState}")
        } catch (e: Exception) { Log.w(TAG, "EDIT_SHORTCUT_UNAVAILABLE", e); provider = null; listener = null }
    }

    /** True once per press of A or X since the last call. */
    fun pressed(): Boolean { val p = edge; if (p) edge = false; return p }

    fun stop() {
        val input = provider ?: return
        provider = null
        runCatching { listener?.let(input::removeControllerActionListener) }
        runCatching { input.stop() }
        listener = null; down = false; edge = false
        Log.i(TAG, "EDIT_SHORTCUT_STOP")
    }

    private companion object { const val TAG = "MagicGardenInput" }
}
