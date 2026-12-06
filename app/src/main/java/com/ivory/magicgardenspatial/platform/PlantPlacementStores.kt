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
    // v1.1 Immersive Garden: separate files, created only when that mode is entered.
    private val immersiveUsed=java.util.concurrent.atomic.AtomicBoolean(false)
    val immersiveMagic by lazy {immersiveUsed.set(true);MainHudPlacementStore(FileLayoutRepository(File(directory,IMMERSIVE_MAGIC)),recordId=MagicTreeModel.FullId)}
    val immersiveRoom by lazy {immersiveUsed.set(true);RoomGardenLayoutStore(FileRoomGardenLayoutRepository(directory,FileRoomGardenLayoutRepository.ImmersiveFileName))}
    fun fullMagic(immersive:Boolean)=if(immersive) immersiveMagic else fullMagic
    fun room(immersive:Boolean)=if(immersive) immersiveRoom else room
    /** Exit flush for whichever Full Space layout stores this process has used. */
    suspend fun flushRoom() {room.flush();if(immersiveUsed.get()) immersiveRoom.flush()}
    companion object { const val IMMERSIVE_MAGIC="magic-tree-immersive-v1.properties" }
}
