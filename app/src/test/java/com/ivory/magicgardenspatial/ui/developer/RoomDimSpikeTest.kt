package com.ivory.magicgardenspatial.ui.developer

import org.junit.Assert.*
import org.junit.Test

class RoomDimSpikeTest {
    @Test fun onlyAKnownMarkerSelectsABrightness() {
        assertEquals(RoomDimSpike.Choice.Dim, RoomDimSpike.parse("Dim"))
        assertEquals(RoomDimSpike.Choice.Dark, RoomDimSpike.parse(" Dark\n"))
        for (text in listOf(null, "", "dim", "0.5", "Off", "Dim Dark")) assertEquals(RoomDimSpike.Choice.Off, RoomDimSpike.parse(text))
    }

    @Test fun offDeclaresNoBrightness() {
        assertNull(RoomDimSpike.Choice.Off.brightness)
        assertEquals(RoomDimSpike.Choice.Off, RoomDimSpike.applied)
        assertEquals(4, RoomDimSpike.Choice.entries.size)
    }
}
