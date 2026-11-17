package com.ivory.magicgardenspatial.data.developer

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.*
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class QaPlantPlacementTest {
    private fun hash(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString("") {"%02x".format(it)}
    private fun fixture(block:(File,String)->Unit) {
        val root=Files.createTempDirectory("qa-placement").toFile()
        try {
            val id="g-${UUID.randomUUID()}"
            val dir=File(root,"developer-profiles-v1/$id").apply {mkdirs()}
            File(dir,"ready-v1.txt").writeText("developer-generation-v1\n$id\n")
            val payload="developer-pointer-v1\n$id\n"
            File(root,"developer-active-profile-v1.txt").writeText(payload+hash(payload.toByteArray())+"\n")
            val old=PotTransform(PotVector(.11f,.22f,.33f))
            for(name in QaPlantPlacement.names.filterNot {it=="room-garden-layout-v1.properties"}) {
                val record=when(name) {
                    "magic-tree-shared-v1.properties"->MagicTreeModel.SharedId
                    "magic-tree-full-v1.properties"->MagicTreeModel.FullId
                    else->UUID.randomUUID().toString()
                }
                FileLayoutRepository(File(root,name)).save(listOf(FlowerpotData(record,old)))
            }
            FileRoomGardenLayoutRepository(root).save(RoomGardenLayout.initial().let {it.copy(clock=it.clock.copy(transform=old),tree=it.tree.copy(transform=old))})
            File(root,"progression-v1.bin").writeText("protected rewards")
            block(root,id)
        } finally {root.deleteRecursively()}
    }
    @Test fun explicitActiveQaOverlayHasVerifiedBackupAndNeverReplacesPlayerFiles()=fixture {root,id ->
        val originals=root.listFiles()!!.filter {it.isFile}.associate {it.name to it.readBytes()}
        assertEquals(root,QaPlantPlacement.directory(root,id,true))
        val result=QaPlantPlacement.recalibrate(root,id,true)
        assertTrue(result.applied);assertTrue(QaPlantPlacement.verifyBackup(result.backup!!))
        assertTrue(File(result.backup,"old-values.txt").readText().contains("x=0.11"))
        originals.forEach {(name,bytes)->assertArrayEquals(bytes,File(root,name).readBytes())}
        assertEquals(result.directory,QaPlantPlacement.directory(root,id,true))
        assertEquals(root,QaPlantPlacement.directory(root,"player",true))
        assertEquals(root,QaPlantPlacement.directory(root,id,false))
        assertEquals(CorePlantArrangement.pose(SpatialObjectType.MAGIC_TREE,false),FileLayoutRepository(File(result.directory,"magic-tree-shared-v1.properties")).load()!!.single().transform)
    }
    @Test fun restartAndRepeatKeepManualAdjustmentsInsteadOfRecalibratingAgain()=fixture {root,id ->
        val first=QaPlantPlacement.recalibrate(root,id,true)
        val repo=FileLayoutRepository(File(first.directory,"magic-tree-shared-v1.properties"))
        val moved=repo.load()!!.single().copy(transform=PotTransform(PotVector(-.4f,-.3f,.1f)))
        repo.save(listOf(moved))
        val again=QaPlantPlacement.recalibrate(root,id,true)
        assertFalse(again.applied);assertEquals(moved,FileLayoutRepository(File(QaPlantPlacement.directory(root,id,true),"magic-tree-shared-v1.properties")).load()!!.single())
    }
    @Test fun playerReleaseAndInactiveProfileCannotBeRecalibrated()=fixture {root,id ->
        for(pair in listOf("player" to true,id to false,("g-${UUID.randomUUID()}") to true)) {
            assertTrue(runCatching {QaPlantPlacement.recalibrate(root,pair.first,pair.second)}.isFailure)
        }
        assertFalse(File(DeveloperProfileFiles(root).directory(id),QaPlantPlacement.Overlay).exists())
    }
    @Test fun missingOrInvalidMarkerNeverRoutesBackToWritablePlayerSilently()=fixture {root,id ->
        val result=QaPlantPlacement.recalibrate(root,id,true)
        File(result.directory,"ready-v1.txt").writeText("bad marker")
        assertTrue(runCatching {QaPlantPlacement.directory(root,id,true)}.isFailure)
        assertEquals(root,QaPlantPlacement.directory(root,"player",true))
    }
}
