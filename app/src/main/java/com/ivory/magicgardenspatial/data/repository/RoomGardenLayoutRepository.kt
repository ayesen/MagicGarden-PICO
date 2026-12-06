package com.ivory.magicgardenspatial.data.repository

import com.ivory.magicgardenspatial.domain.model.*
import java.io.File

interface RoomGardenLayoutRepository {
    fun load(): RoomGardenLayout?
    fun save(layout: RoomGardenLayout)
}

/** Same atomic/checksummed storage as plant layouts, with a strictly separate file and identities. */
class FileRoomGardenLayoutRepository(directory: File, fileName: String = FileName): RoomGardenLayoutRepository {
    private val storage=FileLayoutRepository(File(directory,fileName))
    override fun load(): RoomGardenLayout? {
        val records=storage.load() ?: return null
        require(records.size==2 && records.map { it.id }.toSet()==setOf(RoomGardenLayout.ClockId,RoomGardenLayout.TreeId)) {
            "Room layout must contain exactly its clock and tree"
        }
        return RoomGardenLayout(
            records.single { it.id==RoomGardenLayout.ClockId }.let { TomatoClockData(it.id,it.transform) },
            records.single { it.id==RoomGardenLayout.TreeId }.let { TodoTreeData(it.id,it.transform) },
        )
    }
    override fun save(layout: RoomGardenLayout) {
        require(layout.clock.id==RoomGardenLayout.ClockId && layout.tree.id==RoomGardenLayout.TreeId)
        storage.save(layout.records())
    }
    companion object { const val FileName="room-garden-layout-v1.properties"
        /** v1.1 Immersive Garden: a separate file in the same format. The real-room file is never read or written in that mode. */
        const val ImmersiveFileName="immersive-garden-layout-v1.properties" }
}
