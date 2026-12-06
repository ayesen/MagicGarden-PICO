package com.ivory.magicgardenspatial.platform

import android.util.Log

/**
 * v1.1: which garden the next entry opens. Nothing is saved: the player chooses each time, with the Workspace
 * menu's two buttons ("Enter Garden" = the real-room garden, "Immersive Garden"), with the garden menu's switch
 * button, or with a Magic Door. (The first build had a saved On/Off switch; its file
 * `immersive-garden-v1.properties` is no longer read or written and is left where it is.)
 *
 * The Stage style cannot change while a Stage is open: [latch] is called once per entry, before the Stage opens,
 * and [active] then holds the mode of the open garden until the next entry. A switch inside the Full Space
 * closes the Stage and opens it again in the other style ([switchTo]).
 */
object ImmersiveGarden {
    private const val TAG = "MagicGardenImmersive"
    @Volatile private var next = false
    /** True while the open (or last opened) garden was opened as the Immersive Garden. */
    @Volatile var active = false; private set
    /** The garden the next entry opens. */
    val chosen: Boolean get() = next
    /**
     * A switch inside the Full Space: the garden to open as soon as this Stage has closed. Null = no switch is
     * in progress (a plain "Back to Workspace"). Read and cleared by the Workspace, which opens the Stage again.
     */
    @Volatile var switchTo: Boolean? = null
    /** The next entry is the second half of a switch (the Workspace window is still minimized). */
    @Volatile var reopening = false

    fun choose(immersive: Boolean) {
        next = immersive
        Log.i(TAG, "GARDEN_CHOSEN immersive=$immersive")
    }

    /** Once per entry, before the Stage opens. @return the mode of this entry. */
    fun latch(): Boolean { active = next; return active }
    /** The Stage did not open: nothing is in immersive mode. */
    fun openFailed() { active = false }
}
