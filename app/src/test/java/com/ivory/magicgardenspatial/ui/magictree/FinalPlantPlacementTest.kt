package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class FinalPlantPlacementTest {
    @Test fun bothCanvasesOccupyUpperCanopyAndClearTheHollow() {
        val top=MagicTreeModel.SharedHeight/2
        val hollow=MagicTreeModel.anchors.getValue("Hollow_Center").position.y*MagicTreeModel.SharedHeight/MagicTreeModel.asset.sourceHeightMeters-top
        for(profile in MagicTreePanels.all) {
            val center=MagicTreePanels.centerY(top,profile)
            assertTrue(center+profile.heightMeters/2<=top)
            assertTrue(center-profile.heightMeters/2>hollow+.10f)
            assertTrue(center-profile.heightMeters/2>top*.45f)
            assertTrue(center<top+.024f+profile.heightMeters/2-.1f)
        }
    }
    @Test fun bothModesUseOneSupportLevelLeftToRightAndForwardFacing() {
        for(full in listOf(false,true)) {
            val types=listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TOMATO_CLOCK,SpatialObjectType.TODO_TREE)
            val poses=types.map {CorePlantArrangement.pose(it,full)}
            val heights=listOf(1.05f,.28f,.30f)
            val support=if(full) CorePlantArrangement.FullSupport else CorePlantArrangement.SharedSupport
            for(i in types.indices) {
                assertEquals(support,poses[i].position.y-heights[i]/2,.00001f)
                assertEquals(PotRotation(),poses[i].rotation);assertEquals(PotVector(1f,1f,1f),poses[i].scale)
            }
            assertTrue(poses[0].position.x<poses[1].position.x && poses[1].position.x<poses[2].position.x)
            assertTrue(poses[1].position.x-poses[0].position.x>(.915f+.232f)/2+.1f)
            assertTrue(poses[2].position.x-poses[1].position.x>.46f+.05f)
            assertEquals(poses[0].position.z,poses[2].position.z,0f)
        }
    }
    @Test fun trunkProxyIsCompactAndNeverIncludesCanopy() {
        val bands=MagicTreeInteractionGeometry.bands(PotVector(0f,-.525f,0f),PotVector(-.045f,-.228f,.042f),PotVector(-.045f,-.228f,.102f))
        assertEquals(2,bands.size)
        assertTrue(bands.all {it.size.x<=.18f && it.size.z<=.12f && it.center.y+it.size.y/2<0f})
        assertTrue(bands.any {-.228f in (it.center.y-it.size.y/2)..(it.center.y+it.size.y/2)})
        assertTrue(bands.any {-.425f in (it.center.y-it.size.y/2)..(it.center.y+it.size.y/2)})
    }
}
