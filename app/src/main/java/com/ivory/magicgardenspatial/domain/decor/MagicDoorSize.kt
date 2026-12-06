package com.ivory.magicgardenspatial.domain.decor

/** The Magic Door's size, for the pure rules (the content object MagicDoor builds the door from the same numbers). */
object MagicDoorSize {
    const val HEIGHT_M = 1.4f
    /** The root's height above the floor (half the height of the first, 2 m door; saved poses depend on it). */
    const val ROOT_ABOVE_FLOOR_M = 1.0f
    const val TOP_ABOVE_ROOT_M = HEIGHT_M - ROOT_ABOVE_FLOOR_M
}
