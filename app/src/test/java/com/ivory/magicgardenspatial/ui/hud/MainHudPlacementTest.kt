package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.data.repository.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class MainHudPlacementTest {
    @Test fun restoredPoseFitsEveryPanelCornerAndRearColliderWithoutResettingValidPose() {
        val half=PotVector(.384f,.384f,.384f)
        val saved=PotVector(.236f,.27648002f,.31488f)
        assertEquals(saved,MainHudPlacement.constrain(saved,half))
        val clamped=MainHudPlacement.constrain(PotVector(9f,9f,-9f),half)!!
        assertTrue(clamped.x+MainHudPlacement.WIDTH/2<=half.x)
        assertTrue(clamped.y+MainHudPlacement.HEIGHT/2<=half.y)
        assertTrue(clamped.z-MainHudPlacement.DEPTH*1.5f>=-half.z)
    }
    @Test fun upperRightDefaultIsBoundedAndAvoidsPlants() {
        val half = PotVector(.4f,.4f,.4f)
        val plants = listOf(HudBox(PotVector(-.15f,-.2f,-.15f), PotVector(.15f,.15f,.15f)))
        val position = MainHudPlacement.initial(PotVector(.3f,.3f,.3f),half,plants)!!
        assertTrue(position.x>0 && position.y>0 && position.z>0)
        assertEquals(position,MainHudPlacement.constrain(position,half))
        assertFalse(MainHudPlacement.overlaps(position,plants.single()))
        assertNull(MainHudPlacement.initial(PotVector(),PotVector(.05f,.05f,.05f),emptyList()))
        assertNull(MainHudPlacement.constrain(PotVector(Float.NaN,0f,0f),half))
    }

    @Test fun noFitDoesNotDisplaceProductionPlants() {
        val half = PotVector(.4f,.4f,.4f)
        val obstacle = HudBox(PotVector(-1f,-1f,-1f),PotVector(1f,1f,1f))
        assertNull(MainHudPlacement.initial(PotVector(),half,listOf(obstacle)))
    }

    @Test fun savedTransformRestoresInSeparateAtomicFile() = runBlocking {
        val directory = Files.createTempDirectory("hud-test").toFile()
        try {
            val plantFile = java.io.File(directory,"garden-layout-v1.properties").apply { writeText("preserve me") }
            val file = java.io.File(directory,"main-hud-layout-v1.properties")
            val store = MainHudPlacementStore(FileLayoutRepository(file),Dispatchers.Unconfined)
            store.initialize()
            assertNull(store.state.value.transform)
            val pose = PotTransform(PotVector(.15f,.2f,.25f))
            store.enqueue(pose); store.flush()
            val restored = MainHudPlacementStore(FileLayoutRepository(file),Dispatchers.Unconfined)
            restored.initialize()
            assertEquals(pose,restored.state.value.transform)
            assertEquals("preserve me",plantFile.readText())
        } finally { directory.deleteRecursively() }
    }

    @Test fun corruptSaveBlocksWritesAndPreservesBytes() = runBlocking {
        val directory = Files.createTempDirectory("hud-corrupt").toFile()
        try {
            val file = java.io.File(directory,"hud.properties").apply { writeText("broken") }
            val store = MainHudPlacementStore(FileLayoutRepository(file),Dispatchers.Unconfined)
            store.initialize(); store.save(PotTransform())
            assertFalse(store.state.value.writable)
            assertNotNull(store.state.value.error)
            assertEquals("broken",file.readText())
        } finally { directory.deleteRecursively() }
    }
}
