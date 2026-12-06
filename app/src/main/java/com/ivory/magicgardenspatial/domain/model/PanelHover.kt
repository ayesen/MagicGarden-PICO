package com.ivory.magicgardenspatial.domain.model

import java.util.concurrent.ConcurrentHashMap

/**
 * v1.1 drag bars: which movable panel the controller ray is pointing at, as far as the system tells the app.
 *
 * A panel's 2D canvas reports the pointer events it receives. A pointer event without a press is a hover. The
 * first hover ever seen proves that this device reports hovers; from then on a bar is shown only while its
 * panel is pointed at (and a moment longer, so the ray can travel from the panel to the bar). Until a hover is
 * proven, every bar of a visible panel stays shown, so a panel can always be moved.
 *
 * Display only. Pure: the caller supplies the time.
 */
object PanelHover {
    /** A bar stays this long after the ray left its panel, in milliseconds. */
    const val LINGER_MS = 1500L
    /** A hover with no further event is forgotten after this long (a missed exit never leaves a bar shown). */
    const val STALE_MS = 4000L
    /** Time of the bar's fade in or out, in milliseconds. */
    const val FADE_MS = 180L

    private class Entry(@Volatile var inside: Boolean, @Volatile var at: Long)
    private val entries = ConcurrentHashMap<String, Entry>()
    /** True once a pointer event without a press has been seen: this device reports hovers. */
    @Volatile var proven = false; private set

    /** A pointer event inside panel [key]. [pressed] is false for a hover. */
    fun moved(key: String, pressed: Boolean, now: Long) {
        if (!pressed) proven = true
        entries.getOrPut(key) { Entry(true, now) }.let { it.inside = true; it.at = now }
    }
    fun left(key: String, now: Long) { entries[key]?.let { it.inside = false; it.at = now } }

    fun pointedAt(key: String, now: Long): Boolean {
        val e = entries[key] ?: return false
        return now - e.at < if (e.inside) STALE_MS else LINGER_MS
    }

    /** Whether the bar of panel [key] is shown. [held] is true while the bar is in the player's hand. */
    fun barShown(key: String, held: Boolean, now: Long): Boolean = held || !proven || pointedAt(key, now)

    /** Test only. */
    fun reset() { entries.clear(); proven = false }
}
