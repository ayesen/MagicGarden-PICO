package com.ivory.magicgardenspatial.content

import android.util.Log
import com.pico.spatial.ui.foundation.gesture.data.InteractionKind
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Round 7 (2026-12-05), hands and eyes: what the system reports, and one small rule.
 *
 * The system sends the same pointer events whatever the player uses; [InteractionKind] says which: a controller's
 * ray (RayBasedPinch), eyes and a pinch (GazePinch), a pinch at the object itself (DirectPinch), a finger's touch
 * (Poke). The app's own "a press began" observers counted only the controller's ray; [press] counts all four, so a
 * plant, an item or a door is tapped with a hand as with a controller. Painting Ivy is not changed: it still takes
 * the controller's ray only (it needs the ray's path; see the handoff for the plan).
 *
 * [seen] and [support] are log-only evidence for the next headset check; nothing here asks for a permission or
 * starts hand or eye tracking.
 */
internal object InputProbe {
    private const val TAG = "MagicGardenInput"
    private val kinds = ConcurrentHashMap<String, Int>()
    private val reported = AtomicBoolean(false)

    /** A press of any kind the player can make: controller ray, eyes and pinch, pinch at the object, finger touch. */
    fun press(kind: InteractionKind): Boolean =
        kind == InteractionKind.RayBasedPinch || kind == InteractionKind.GazePinch || kind == InteractionKind.DirectPinch || kind == InteractionKind.Poke

    /** Counts a press by its kind; the first of each kind in an app run is logged. */
    fun seen(kind: InteractionKind, space: String, target: String?) {
        if (kinds.merge(kind.name, 1) { a, b -> a + b } == 1) Log.i(TAG, "INPUT_KIND_FIRST kind=${kind.name} space=$space target=$target")
    }
    /** Tests / diagnostics: presses seen by kind since the app started. */
    fun counts(): Map<String, Int> = kinds.toMap()

    /** Once per app run, in the garden: whether the headset says it supports hand and eye tracking. Read-only. */
    fun support() {
        if (!reported.compareAndSet(false, true)) return
        val hand = try { com.pico.spatial.tracking.hand.HandTrackingProvider().supportState.toString() } catch (e: Throwable) { "unavailable:${e.javaClass.simpleName}" }
        val eye = try { com.pico.spatial.tracking.eye.EyeTrackingProvider().supportState.toString() } catch (e: Throwable) { "unavailable:${e.javaClass.simpleName}" }
        Log.i(TAG, "INPUT_SUPPORT hand=$hand eye=$eye model=${android.os.Build.MODEL} device=${android.os.Build.DEVICE}")
    }
}
