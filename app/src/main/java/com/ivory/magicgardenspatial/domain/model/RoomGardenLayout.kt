package com.ivory.magicgardenspatial.domain.model

import java.util.UUID

/** App-local Stage poses, never world anchors or Shared Space transforms. */
data class RoomGardenLayout(val clock: TomatoClockData, val tree: TodoTreeData) {
    companion object {
        val ClockId: String = UUID.nameUUIDFromBytes("magic-garden-room-clock-v1".toByteArray(Charsets.UTF_8)).toString()
        val TreeId: String = UUID.nameUUIDFromBytes("magic-garden-room-tree-v1".toByteArray(Charsets.UTF_8)).toString()
        fun initial() = RoomGardenLayout(
            TomatoClockData(ClockId,PotTransform(position=PotVector(-0.38f,1.05f,-1.5f))),
            TodoTreeData(TreeId,PotTransform(position=PotVector(0.38f,1.05f,-1.5f))),
        )
    }
    fun moved(value: SpatialObjectSnapshot): RoomGardenLayout = when {
        value.id==clock.id && value.type==SpatialObjectType.TOMATO_CLOCK -> copy(clock=clock.copy(transform=value.transform))
        value.id==tree.id && value.type==SpatialObjectType.TODO_TREE -> copy(tree=tree.copy(transform=value.transform))
        else -> error("Object does not belong to the room layout")
    }
    fun records() = listOf(FlowerpotData(clock.id,clock.transform),FlowerpotData(tree.id,tree.transform))
}
