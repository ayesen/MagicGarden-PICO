package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.ui.roomgarden.RoomPlantPanels
import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import org.junit.Assert.*
import org.junit.Test

class MagicTreePolishTest {
    @Test fun newPresentationDefaultsToCompactAndUsesDistinctFixedCanvases() {
        assertFalse(RoomPlantPanels().magicExpanded)
        assertEquals(MagicTreePanels.Compact,MagicTreePanels.profile(false))
        assertTrue(MagicTreePanels.Compact.heightMeters<0.07f)
        assertTrue(MagicTreePanels.Expanded.heightMeters>MagicTreePanels.Compact.heightMeters)
        val ids=MagicTreePanels.all.flatMap {listOf(it.id(false),it.id(true))}
        assertEquals(4,ids.toSet().size)
    }
    @Test fun eachPlantTogglesOnlyItsOwnStateIncludingDuplicateDragAndCancelGuards() {
        val types=listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)
        val gate=TomatoTapGate()
        for(mask in 0..7) for(type in types) {
            val before=RoomPlantPanels(mask and 1!=0,mask and 2!=0,mask and 4!=0)
            gate.begin();val after=before.tap(type,gate)
            assertEquals(if(type==SpatialObjectType.MAGIC_TREE) !before.magicExpanded else before.magicExpanded,after.magicExpanded)
            assertEquals(if(type==SpatialObjectType.TODO_TREE) !before.todoExpanded else before.todoExpanded,after.todoExpanded)
            assertEquals(if(type==SpatialObjectType.TOMATO_CLOCK) !before.timerExpanded else before.timerExpanded,after.timerExpanded)
            assertEquals(after,after.tap(type,gate))
            gate.begin();gate.dragRecognized();assertEquals(before,before.tap(type,gate))
            gate.begin();gate.cancel();assertEquals(before,before.tap(type,gate))
        }
    }
    @Test fun redDotRequiresAReadyRewardAndACollapsedPresentation() {
        val ready=NourishmentUiState("2/2","Seed Ready","reward",true,kind=NourishmentStatus.SeedReady)
        assertTrue(ready.showReadyDot(false));assertFalse(ready.showReadyDot(true))
        assertFalse(ready.copy(status="Nourishing",kind=NourishmentStatus.Nourishing,claimStageId=null).showReadyDot(false))
        assertFalse(ready.copy(status="Progress unavailable",kind=NourishmentStatus.Unavailable).showReadyDot(false))
        assertFalse(ready.copy(exhausted=true).showReadyDot(false))
        assertFalse(ready.copy(claimStageId=null).showReadyDot(false))
    }
    @Test fun treeHeightIsThreeToFourTimesBothCorePlantsWithUniformModeSizing() {
        for(height in listOf(MagicTreeModel.SharedHeight,MagicTreeModel.FullHeight)) {
            assertTrue(height/SpatialAssetCatalog.TodoTree.displayHeightMeters in 3f..4f)
            assertTrue(height/SpatialAssetCatalog.PomodoroPlant.displayHeightMeters in 3f..4f)
        }
        assertEquals(MagicTreeModel.SharedHeight,MagicTreeModel.FullHeight,0f)
    }
}
