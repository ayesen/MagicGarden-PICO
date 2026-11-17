package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.data.repository.FileLayoutRepository
import com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class MagicTreeIntegrationTest {
    @Test fun separateModeFilesRestoreIndependentTransformsWithoutChangingOtherPlacements()=runBlocking {
        val dir=Files.createTempDirectory("magic-tree-mode-test").toFile()
        try {
            val old=java.io.File(dir,"room-garden-layout-v1.properties").apply {writeText("protected")}
            fun store(name:String,id:String)=MainHudPlacementStore(FileLayoutRepository(java.io.File(dir,name)),Dispatchers.Unconfined,id)
            val shared=store("shared",MagicTreeModel.SharedId);val full=store("full",MagicTreeModel.FullId)
            shared.initialize();full.initialize()
            val a=PotTransform(PotVector(-.15f,-.05f,-.25f));val b=MagicTreeModel.fullInitial
            shared.enqueue(a);full.enqueue(b);shared.flush();full.flush()
            val restartShared=store("shared",MagicTreeModel.SharedId);val restartFull=store("full",MagicTreeModel.FullId)
            restartShared.initialize();restartFull.initialize()
            assertEquals(a,restartShared.state.value.transform);assertEquals(b,restartFull.state.value.transform)
            assertEquals("protected",old.readText())
            val wrong=store("shared",MagicTreeModel.FullId);wrong.initialize();assertFalse(wrong.state.value.writable)
        } finally {dir.deleteRecursively()}
    }
    @Test fun corruptMagicPlacementIsPreservedAndCannotBeOverwritten()=runBlocking {
        val dir=Files.createTempDirectory("magic-tree-corrupt").toFile()
        try {
            val file=java.io.File(dir,"tree").apply {writeText("invalid")}
            val store=MainHudPlacementStore(FileLayoutRepository(file),Dispatchers.Unconfined,MagicTreeModel.SharedId)
            store.initialize();store.save(PotTransform());assertFalse(store.state.value.writable)
            assertEquals("invalid",file.readText())
        } finally {dir.deleteRecursively()}
    }
    @Test fun approvedAnchorContractAndScaleRemainIndependentOfProgression() {
        assertEquals(setOf("Hollow_Center","Rune_Ring_Center","UI_Anchor","Tree_Base_Center"),MagicTreeModel.anchors.keys)
        assertEquals(PotVector(-.041f,.39f,.13f),MagicTreeModel.anchors.getValue("UI_Anchor").position)
        assertEquals(PotVector(),MagicTreeModel.anchors.getValue("Tree_Base_Center").position)
        assertTrue(MagicTreeModel.SharedHeight>SpatialAssetCatalog.TodoTree.displayHeightMeters)
        assertTrue(MagicTreeModel.FullHeight==MagicTreeModel.SharedHeight)
        assertNotEquals(MagicTreeModel.SharedId,MagicTreeModel.FullId)
    }
}
