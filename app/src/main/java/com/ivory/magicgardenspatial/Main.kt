package com.ivory.magicgardenspatial

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

import com.ivory.magicgardenspatial.content.HomeVolume
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenSpec

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultWindowContainer {
            PicoTheme {
                // Keep existing saved owner-local poses; grow the same volume around them.
                Box(Modifier.windowConstraints(minWidth=2500.dp,minHeight=2400.dp,minDepth=1600.dp)) {
                    HomeVolume()
                }
            }
        }
        Stage(id=RoomGardenSpec.StageId) {
            PicoTheme {
                com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenHost()
            }
        }
    }
