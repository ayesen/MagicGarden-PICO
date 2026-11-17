package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import com.ivory.magicgardenspatial.ui.todo.TodoTreeTapPolicy

/** Visibility only; never issues task/timer commands. */
data class RoomPlantPanels(val timerExpanded:Boolean=false,val todoExpanded:Boolean=false,val magicExpanded:Boolean=false) {
    fun tap(type:SpatialObjectType,gate:TomatoTapGate):RoomPlantPanels = when(type) {
        SpatialObjectType.TOMATO_CLOCK -> if(gate.acceptTap()) copy(timerExpanded=!timerExpanded) else this
        SpatialObjectType.TODO_TREE -> {
            val next=TodoTreeTapPolicy.treeTap(todoExpanded,gate)
            if(next!=todoExpanded) copy(todoExpanded=next) else this
        }
        SpatialObjectType.MAGIC_TREE -> if(gate.acceptTap()) copy(magicExpanded=!magicExpanded) else this
        else -> this
    }
}

/** Independent IDs, with the proven expanded/compact dimensions unchanged. */
internal fun roomAttachmentId(id:String)="room-$id"
