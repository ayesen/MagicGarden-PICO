package com.ivory.magicgardenspatial.domain.model

import com.ivory.magicgardenspatial.data.repository.PanelOffsetsFile
import com.ivory.magicgardenspatial.ui.designsystem.GardenCheck
import com.ivory.magicgardenspatial.ui.hud.MainHudLayout
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

/** v1.1 movable panels: offsets, their file, the Workspace bounds rule and the popup's place. */
class PanelLayoutTest {
    private fun dir(): File = Files.createTempDirectory("panel-offsets").toFile()
    private fun store(dir: File) = PanelOffsetsFile(File(dir, PanelOffsetsFile.FILE))
    private val moved = PanelOffsets()
        .with(PanelSpace.Full, PanelKey.Magic, PanelOffset(0.25f, -0.1f, 0.3f))
        .with(PanelSpace.Full, PanelKey.Todo, PanelOffset(-0.4f, 0f, 0f))
        .with(PanelSpace.Shared, PanelKey.Timer, PanelOffset(0.05f, 0.02f, -0.03f))

    @Test fun aMissingEntryIsTheDefaultPlaceAndEachSpaceHasItsOwn() {
        assertEquals(PanelOffset.Zero, PanelOffsets()[PanelSpace.Full, PanelKey.Magic])
        assertEquals(PanelOffset(0.25f, -0.1f, 0.3f), moved[PanelSpace.Full, PanelKey.Magic])
        assertEquals("the same plant in the other space is untouched", PanelOffset.Zero, moved[PanelSpace.Shared, PanelKey.Magic])
        assertEquals(PanelOffset.Zero, moved[PanelSpace.Full, PanelKey.Timer])
    }

    @Test fun resetLayoutClearsOneSpaceOnly() {
        val reset = moved.reset(PanelSpace.Full)
        for (key in PanelKey.entries) assertEquals(PanelOffset.Zero, reset[PanelSpace.Full, key])
        assertEquals(PanelOffset(0.05f, 0.02f, -0.03f), reset[PanelSpace.Shared, PanelKey.Timer])
        assertEquals(PanelOffsets(), reset.reset(PanelSpace.Shared))
    }

    @Test fun anOffsetIsLimitedAndABrokenOneBecomesTheDefault() {
        val far = PanelOffsets().with(PanelSpace.Full, PanelKey.Todo, PanelOffset(9f, -9f, 0.2f))
        assertEquals(PanelOffset(PanelOffset.LIMIT, -PanelOffset.LIMIT, 0.2f), far[PanelSpace.Full, PanelKey.Todo])
        assertEquals(PanelOffsets(), PanelOffsets().with(PanelSpace.Full, PanelKey.Todo, PanelOffset(Float.NaN, 0f, 0f)))
        assertEquals("a zero offset is not stored", PanelOffsets(), moved.with(PanelSpace.Full, PanelKey.Magic, PanelOffset.Zero).reset(PanelSpace.Full).reset(PanelSpace.Shared))
    }

    @Test fun everyCorePlantHasAPanelKey() {
        assertEquals(PanelKey.Magic, PanelKey.of(SpatialObjectType.MAGIC_TREE))
        assertEquals(PanelKey.Todo, PanelKey.of(SpatialObjectType.TODO_TREE))
        assertEquals(PanelKey.Timer, PanelKey.of(SpatialObjectType.TOMATO_CLOCK))
        assertNull(PanelKey.of(SpatialObjectType.FLOWERPOT))
    }

    @Test fun offsetsSurviveARestart() {
        val dir = dir()
        assertEquals(PanelOffsetsFile.Loaded.Missing, store(dir).load())
        assertTrue("reading does not create the file", dir.listFiles()!!.isEmpty())
        assertTrue(store(dir).save(moved))
        assertEquals(PanelOffsetsFile.Loaded.Saved(moved), store(dir).load())
        assertEquals(listOf(PanelOffsetsFile.FILE), dir.list()!!.toList())
        assertTrue(store(dir).save(moved.reset(PanelSpace.Full)))
        assertEquals(moved.reset(PanelSpace.Full), store(dir).load().offsets)
    }

    @Test fun theFileHoldsOnlyPanelOffsetsInMillimetres() {
        assertEquals("version=1\nshared.timer=50,20,-30\nfull.magic=250,-100,300\nfull.todo=-400,0,0\n", PanelOffsetsFile.encode(moved))
        assertEquals("version=1\n", PanelOffsetsFile.encode(PanelOffsets()))
        assertEquals(moved, PanelOffsetsFile.decode(PanelOffsetsFile.encode(moved)))
    }

    @Test fun anUnreadableFileIsKeptAndNeverOverwritten() {
        for (text in listOf("", "version=2\n", "version=1\nfull.menu=1,2,3\n", "version=1\nfull.magic=1,2\n", "version=1\nfull.magic=a,b,c\n",
            "version=1\nfull.magic=1,2,9999\n", "version=1\nroom.magic=1,2,3\n", "version=1\nfull.magic=1,2,3\nfull.magic=4,5,6\n", "full.magic=1,2,3\n", "version=1\nnonsense\n")) {
            val dir = dir(); val file = File(dir, PanelOffsetsFile.FILE); file.writeText(text)
            val s = store(dir); val loaded = s.load()
            assertTrue("'$text' must be unreadable", loaded is PanelOffsetsFile.Loaded.Unreadable)
            assertEquals(PanelOffsets(), loaded.offsets)
            assertFalse(s.save(moved))
            assertEquals(text, file.readText())
        }
    }

    @Test fun aMovedPanelIsKeptInsideTheWorkspaceVolume() {
        assertEquals(0f, PanelBounds.correction(0.1f, 0.1f, 0.4f), 0f)
        assertEquals(-0.108f, PanelBounds.correction(0.4f, 0.1f, 0.4f), 1e-6f)
        assertEquals(0.108f, PanelBounds.correction(-0.4f, 0.1f, 0.4f), 1e-6f)
        assertEquals("a panel wider than the volume is centred", -0.2f, PanelBounds.correction(0.2f, 0.5f, 0.4f), 1e-6f)
        for (centre in listOf(-1f, -0.3f, 0f, 0.29f, 2f)) {
            val after = centre + PanelBounds.correction(centre, 0.1f, 0.4f)
            assertTrue(after - 0.1f >= -0.4f + 0.008f - 1e-6f && after + 0.1f <= 0.4f - 0.008f + 1e-6f)
        }
    }

    @Test fun thePopupAppearsInFrontOfWhereThePlayerLooksAndFacesThem() {
        val head = PotVector(0.4f, 1.5f, 0.2f)
        // Looking straight ahead (-z): the old place, no turn.
        val ahead = PopupPlacement.inFront(head, PotVector(0f, 0f, -1f), 1f, 0.05f)
        assertEquals(0.4f, ahead.x, 1e-5f); assertEquals(1.45f, ahead.y, 1e-5f); assertEquals(-0.8f, ahead.z, 1e-5f); assertEquals(0f, ahead.yaw, 1e-5f)
        // Looking to the right (+x): the popup is to the right and its face (+z at no turn) points back along -x.
        val right = PopupPlacement.inFront(head, PotVector(1f, 0f, 0f), 1f, 0.05f)
        assertEquals(1.4f, right.x, 1e-5f); assertEquals(0.2f, right.z, 1e-5f); assertEquals((-PI / 2).toFloat(), right.yaw, 1e-5f)
        // Looking behind (+z): half a turn.
        assertEquals(PI.toFloat(), abs(PopupPlacement.inFront(head, PotVector(0f, 0f, 1f), 1f, 0.05f).yaw), 1e-5f)
        // Looking down at a desk: the height and the distance do not change.
        val down = PopupPlacement.inFront(head, PotVector(0.3f, -0.9f, -0.3f), 1f, 0.05f)
        assertEquals(1.45f, down.y, 1e-5f)
        assertEquals(1f, kotlin.math.hypot(down.x - head.x, down.z - head.z), 1e-5f)
        // No usable direction: straight ahead.
        for (bad in listOf(null, PotVector(0f, -1f, 0f), PotVector(Float.NaN, 0f, 0f), PotVector(0.01f, 1f, 0.01f)))
            assertEquals(ahead, PopupPlacement.inFront(head, bad, 1f, 0.05f))
        // The face always points at the player: face direction = (sin yaw, cos yaw) = -looking.
        for ((fx, fz) in listOf(0.6f to -0.8f, -0.6f to -0.8f, 0.8f to 0.6f)) {
            val pose = PopupPlacement.inFront(head, PotVector(fx, 0.2f, fz), 1f, 0.05f)
            assertEquals(-fx, kotlin.math.sin(pose.yaw), 1e-5f); assertEquals(-fz, kotlin.math.cos(pose.yaw), 1e-5f)
        }
    }

    @Test fun theGuideRingFitsBetweenTheCheckCircleAndTheEdgeOfItsTarget() {
        // The ring is drawn inside the target edge and is 4 glow bands wide at most (guideTargetGlow, inside = true).
        assertTrue(4 * GuideAttentionTuning.TARGET_GLOW_DP <= GardenCheck.RING_ROOM_DP)
        assertTrue("comfortable target", GardenCheck.TARGET_DP >= 60)
        assertEquals(GardenCheck.TARGET_DP, GardenCheck.CIRCLE_DP + 2 * GardenCheck.RING_ROOM_DP)
    }

    @Test fun theResetButtonSaysWhatItDoesNotTouch() {
        assertEquals("Reset layout", MainHudLayout.RESET_LABEL)
        assertTrue(MainHudLayout.RESET_DESCRIPTION.contains("Plants and progress do not change"))
    }
}
