package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.content.HomeVolume
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenSpec
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenScreen

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultWindowContainer {
            PicoTheme {
                HomeVolume()
            }
        }
        Stage(id=RoomGardenSpec.StageId) {
            PicoTheme { RoomGardenScreen() }
        }
    }
