package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import org.junit.Assert.*
import org.junit.Test

class RoomPlantPanelsTest {
    @Test fun eachPlantTogglesRepeatedlyAndDragNeverToggles() {
        for(type in listOf(SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)) {
            var panels=RoomPlantPanels()
            val gate=TomatoTapGate()
            repeat(6) { index ->
                gate.begin(); panels=panels.tap(type,gate)
                assertEquals(index%2==0,if(type==SpatialObjectType.TODO_TREE) panels.todoExpanded else panels.timerExpanded)
                assertEquals(panels,panels.tap(type,gate))
                gate.begin(); gate.dragRecognized()
                assertEquals(panels,panels.tap(type,gate))
                gate.begin(); gate.cancel()
                assertEquals(panels,panels.tap(type,gate))
            }
        }
    }
    @Test fun openingOtherPlantKeepsExistingEditorWithoutChangingData() {
        val gate=TomatoTapGate()
        gate.begin()
        val timer=RoomPlantPanels(todoExpanded=true).tap(SpatialObjectType.TOMATO_CLOCK,gate)
        assertTrue(timer.timerExpanded); assertTrue(timer.todoExpanded)
        gate.begin()
        val tree=timer.tap(SpatialObjectType.TODO_TREE,gate)
        assertFalse(tree.todoExpanded); assertTrue(tree.timerExpanded)
    }
    @Test fun canvasIdsAreModeAndSizeSpecific() {
        val shared=listOf("tomato-timer-760x520","tomato-timer-360x112","todo-tree-tasks-760x640","todo-tree-tasks-360x112")
        val room=shared.map(::roomAttachmentId)
        assertEquals(4,room.toSet().size)
        assertTrue(room.none { it in shared })
    }
}
