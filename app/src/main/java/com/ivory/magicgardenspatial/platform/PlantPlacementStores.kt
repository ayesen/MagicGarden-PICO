package com.ivory.magicgardenspatial.platform

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.MagicTreeModel
import com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenLayoutStore
import java.io.File

/** Owners are pinned to one directory; disposal writes can never cross a profile boundary. */
class PlantPlacementStores(val directory:File) {
    val sharedMagic=MainHudPlacementStore(FileLayoutRepository(File(directory,"magic-tree-shared-v1.properties")),recordId=MagicTreeModel.SharedId)
    val fullMagic=MainHudPlacementStore(FileLayoutRepository(File(directory,"magic-tree-full-v1.properties")),recordId=MagicTreeModel.FullId)
    val room=RoomGardenLayoutStore(FileRoomGardenLayoutRepository(directory))
}
