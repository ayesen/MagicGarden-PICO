package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.text.Str

/**
 * 1.1.0: the one routine line of the Ivy tool panel, in the player's language. The session's status line stays an
 * English diagnostic (DEV panel, logs, tests); this maps the lines a player meets while a tool is active to text
 * keys. A status that is not listed here is a diagnostic: the player then sees only how to leave the tool.
 * Read-only: it never gates or changes drawing, binding or saving.
 */
object IvyGuidance {
    private val lines = mapOf(
        "Waiting for wall tracking" to Str.IVY_TOOL_WAIT_WALLS,
        "Aim at a wall with a controller" to Str.IVY_TOOL_AIM_WALL,
        "Hold trigger to draw" to Str.IVY_TOOL_HOLD,
        "Aim at a wall; hold trigger to draw" to Str.IVY_TOOL_AIM_HOLD,
        "Completed Ivy is saved" to Str.IVY_TOOL_SAVED,
        "Aim at an ivy stem" to Str.IVY_TOOL_AIM_STEM,
        "Aim at an ivy stem; press trigger to erase" to Str.IVY_TOOL_AIM_ERASE,
        "Press trigger to erase this stroke" to Str.IVY_TOOL_PRESS_ERASE,
        "Retracting ivy" to Str.IVY_TOOL_RETRACTING,
        "Finishing removals; release and try again" to Str.IVY_TOOL_FINISHING,
        "Controller input unavailable" to Str.IVY_TOOL_NO_CONTROLLER,
    )
    fun key(status: String): Str? = lines[status]
    /** Every status has its key's English, so the English line is the one shown before 1.1.0. */
    val statuses: Set<String> get() = lines.keys
    fun line(status: String): String = key(status)?.let { Str.IVY_TOOL_LINE.text(it.text()) } ?: Str.IVY_TOOL_EXIT.text()
}
