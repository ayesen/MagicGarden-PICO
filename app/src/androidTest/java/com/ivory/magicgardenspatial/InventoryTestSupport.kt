package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession

/**
 * v1.1: at rest the Full Space bar is one "Inventory" button; Draw and Erase are on its Magic Ivy card and make
 * the calls the old "Plant Ivy" / "Erase Ivy" buttons made. Inside an Ivy mode the toolbar is unchanged.
 */
internal object InventoryRoute {
    /** The controls to press, in order, for an old idle-toolbar label. */
    fun via(label: String): List<String> = if (RoomIvySession.current?.editing == true) listOf(label) else when (label) {
        "Plant Ivy" -> listOf("Inventory", "Draw")
        "Erase Ivy" -> listOf("Inventory", "Erase")
        else -> listOf(label)
    }
}
