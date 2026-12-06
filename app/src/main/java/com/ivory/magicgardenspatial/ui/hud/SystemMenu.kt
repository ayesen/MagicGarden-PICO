package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.model.PotVector

/**
 * v1.1: one small floating system button per space in place of the always-open main menu. A tap opens a
 * compact menu beside it; a grab moves the button. Sizes and copy are here. Positions only are saved; the menu
 * itself keeps no state between openings.
 */
object SystemButtonSpec {
    /** Fixed canvas of the button face, in dp. A different size needs a different attachment identity. */
    const val CANVAS_DP = 112
    const val SHARED_ID = "system-button-112x112"
    const val FULL_ID = "room-system-button-112x112"
    /** Diameter of the canvas in metres (the Workspace volume is about 2 m wide; the old menu was 0.28 m). */
    const val SHARED_M = 0.09f
    const val FULL_M = 0.10f
    /** The native grab and tap target sits this far in front of the face, and is this deep, in metres. */
    const val FRONT_M = 0.006f
    const val DEPTH_M = 0.008f
    /** Two taps closer together than this count as one (the face and its native target can both report a press). */
    const val TAP_DEBOUNCE_MS = 350L

    fun diameter(full: Boolean) = if (full) FULL_M else SHARED_M

    /** Unsaved place in the Workspace: where the menu used to open (right of the plants, a little above the middle, near the front). */
    fun sharedDefault(half: PotVector): PotVector = com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.sharedMenuReference(half)

    /** Unsaved place in the garden: a little right of straight ahead at [bottom] (the comfortable panel height). */
    fun fullDefault(bottom: Float): PotVector = PotVector(0.35f, bottom, -1.40f)

    /** The button stays inside the Workspace volume. Null when the volume is unknown or too small. */
    fun constrainShared(position: PotVector, half: PotVector): PotVector? {
        val r = SHARED_M / 2 + 0.004f
        val room = PotVector(half.x - r, half.y - r, half.z - DEPTH_M * 2)
        if (listOf(room.x, room.y, room.z).any { !it.isFinite() || it < 0f } ||
            listOf(position.x, position.y, position.z).any { !it.isFinite() }) return null
        return PotVector(position.x.coerceIn(-room.x, room.x), position.y.coerceIn(-room.y, room.y), position.z.coerceIn(-room.z, room.z))
    }

    /** The same reach as every other movable garden panel. */
    fun constrainFull(position: PotVector): PotVector? =
        if (listOf(position.x, position.y, position.z).any { !it.isFinite() }) null
        else PotVector(position.x.coerceIn(-3f, 3f), position.y.coerceIn(.3f, 2.6f), position.z.coerceIn(-4f, -.4f))
    /** Round 7: the garden's button may be anywhere round the player (the caller keeps it within their reach): only the height and the save range are held. */
    fun constrainRoaming(position: PotVector): PotVector? =
        if (listOf(position.x, position.y, position.z).any { !it.isFinite() }) null
        else PotVector(position.x.coerceIn(-9f, 9f), position.y.coerceIn(.3f, 2.6f), position.z.coerceIn(-9f, 9f))
}

object SystemMenuSpec {
    /**
     * v1.1 menu redesign (2026-12-04): 520 dp wide (was 440). Two buttons side by side must each hold "Back to
     * Workspace" on one line at the smallest text size; the SDK button keeps 16 dp free at each end of its label.
     */
    const val WIDTH_DP = 520
    const val HEIGHT_DP = 360
    /**
     * Every button of the menu is this wide (two side by side: 230 dp + 12 dp gap + 230 dp = the 472 dp content
     * width), and every label is one line.
     */
    const val BUTTON_DP = 230
    const val GEAR_DP = 48
    const val SHARED_ID = "system-menu-520x360"
    const val FULL_ID = "room-system-menu-520x360"
    /** Wider by the same 520 / 440, so text and buttons keep the size they had; the height is unchanged. */
    const val SHARED_WIDTH_M = 0.28f * 520 / 440
    const val FULL_WIDTH_M = 0.40f * 520 / 440
    /** Clear distance between the button and its menu, in metres. */
    const val GAP_M = 0.012f
    /** The menu sits this far in front of the button's plane, so it is never behind a plant panel there. */
    const val FRONT_M = 0.012f

    fun width(full: Boolean) = if (full) FULL_WIDTH_M else SHARED_WIDTH_M
    fun height(width: Float) = width * HEIGHT_DP / WIDTH_DP

    /**
     * Centre of the open menu for a button at [button] with [diameter]: above the button when there is room,
     * else below it, and inside the volume [half] when there is one (the Workspace). The menu never covers
     * the button, so the button can always close it.
     */
    fun centre(button: PotVector, diameter: Float, width: Float, half: PotVector?): PotVector {
        val height = height(width)
        val up = button.y + diameter / 2 + GAP_M + height / 2
        val down = button.y - diameter / 2 - GAP_M - height / 2
        val margin = 0.008f
        if (half == null) return PotVector(button.x, up, button.z + FRONT_M)
        val y = when {
            up + height / 2 <= half.y - margin -> up
            down - height / 2 >= -half.y + margin -> down
            else -> if (button.y <= 0f) up else down
        }
        val roomX = (half.x - width / 2 - margin).coerceAtLeast(0f)
        val roomZ = (half.z - margin).coerceAtLeast(0f)
        return PotVector(button.x.coerceIn(-roomX, roomX), y, (button.z + FRONT_M).coerceIn(-roomZ, roomZ))
    }
}

/** Copy of the system button and its menu. Draft copy (the user may replace it). */
object SystemMenuCopy {
    val TITLE: String get() = Str.APP_NAME.text()
    const val OPEN_DESCRIPTION = "Open garden menu"
    /** Test hook and accessibility label of the Language button; the same in every language. */
    const val LANGUAGE_DESCRIPTION = "Change language"
    const val ROOM_MEADOW_DESCRIPTION = "Show or hide the meadow in the room garden"
    const val CLOSE_DESCRIPTION = "Close garden menu"
    /** Test hooks and accessibility labels; the same in every language. */
    const val IMMERSIVE_DESCRIPTION = "Enter Immersive Garden"
    const val SWITCH_DESCRIPTION = "Switch garden"
    const val SETTINGS_DESCRIPTION = "Open settings"
    const val SETTINGS_CLOSE_DESCRIPTION = "Close settings"
    val IMMERSIVE: String get() = Str.IMMERSIVE_GARDEN.text()
    val ROOM: String get() = Str.ROOM_GARDEN.text()
    val SETTINGS: String get() = Str.SETTINGS.text()
    val CLOSE: String get() = Str.CLOSE.text()
    val INVENTORY: String get() = Str.INVENTORY.text()
    const val INVENTORY_DESCRIPTION = "Open Inventory"
    const val DEV_OPEN = "DEV"
    const val DEV_CLOSE = "DEV - close"
    const val NEW_ITEM_DESCRIPTION = "New item notification"
}

/** The menu's open state and the tap debounce. Pure: the caller supplies the time. */
class SystemMenuToggle {
    var open = false; private set
    private var lastTap = Long.MIN_VALUE / 2
    /** A tap on the button. Returns the new state; a second report of the same press changes nothing. */
    fun tap(now: Long): Boolean {
        if (now - lastTap >= SystemButtonSpec.TAP_DEBOUNCE_MS) { lastTap = now; open = !open }
        return open
    }
    fun close() { open = false }
}

/** Instrumentation-facing state of the live system buttons, by space name ("Shared", "Full"). */
object SystemMenuDiagnostics {
    class Entry(val shown: () -> Boolean, val position: () -> PotVector?, val menuShown: () -> Boolean, val menuCentre: () -> PotVector?,
        val open: () -> Boolean, val dot: () -> Boolean, val tap: () -> Unit, val dragBy: (PotVector) -> Unit, val native: () -> Boolean)
    val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    /**
     * Test only (set by the instrumentation runners, never by the app): every system menu is kept open, so the
     * emulator tests written for the always-open menu still find its entries; the settings page is then shown
     * under the main page instead of behind the gear. The system menu's own test turns it off.
     */
    @Volatile var pinOpen = false
    val taps = java.util.concurrent.atomic.AtomicInteger()
    val moves = java.util.concurrent.atomic.AtomicInteger()
}
