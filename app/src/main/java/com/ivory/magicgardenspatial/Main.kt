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
                // v1.1 DEV spike: a selected preset pins the volume to one size; null (always, outside DEV) = shipped rule.
                val spike=com.ivory.magicgardenspatial.ui.developer.VolumeSizeSpike.selected.value
                Box(if(spike==null) Modifier.windowConstraints(minWidth=2500.dp,minHeight=2400.dp,minDepth=1600.dp)
                    else Modifier.windowConstraints(width=spike.widthDp.dp,height=spike.heightDp.dp,depth=spike.depthDp.dp)) {
                    HomeVolume()
                }
            }
        }
        // v1.1 DEV spike (debug builds; off unless chosen in the DEV panel): declare the garden Stage with a
        // brightness. Off = the unchanged declaration.
        val dim=com.ivory.magicgardenspatial.ui.developer.RoomDimSpike.applied.brightness
        if(dim==null) Stage(id=RoomGardenSpec.StageId) {
            PicoTheme {
                com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenHost()
            }
        }
        else Stage(id=RoomGardenSpec.StageId,brightness=dim) {
            PicoTheme {
                com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenHost()
            }
        }
    }
