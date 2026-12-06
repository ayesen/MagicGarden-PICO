package com.ivory.magicgardenspatial.domain

import com.ivory.magicgardenspatial.data.repository.RoomFrameCodec
import com.ivory.magicgardenspatial.data.repository.RoomFrameStore
import com.ivory.magicgardenspatial.domain.decor.WallFace
import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.model.PlantYaw
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.ViewFollow
import com.ivory.magicgardenspatial.domain.surface.RoomFrame
import com.ivory.magicgardenspatial.domain.surface.RoomFrameRecord
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import java.io.File
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 7 (2026-12-05): the room's own coordinates, a wall item that goes onto any wall, panels that follow the view. */
class Round7Test {
    private fun yaw(q: PotRotation) = RoomFrame.heading(q)!!
    private fun turn(a: Float) = PotRotation(0f, sin(a / 2), 0f, cos(a / 2))
    private fun near(a: PotVector, b: PotVector, eps: Float = 1e-4f) = abs(a.x - b.x) < eps && abs(a.y - b.y) < eps && abs(a.z - b.z) < eps

    // ---- Item 2: the room frame.

    @Test fun theIdentityFrameChangesNothingNotEvenTheObject() {
        val t = PotTransform(PotVector(1f, 0.5f, -2f), turn(0.7f))
        assertSame(t, RoomFrame.Identity.toStage(t)); assertSame(t, RoomFrame.Identity.toRoom(t))
        val mark = RoomFrame.Mark(0.3f, 0f, -0.4f, 0.2f)
        assertSame("the session that made the anchor", RoomFrame.Identity, RoomFrame.between(mark, mark))
        assertSame("a re-found anchor that has not moved by 1 mm", RoomFrame.Identity, RoomFrame.between(mark, mark.copy(x = 0.3004f, yaw = 0.2003f)))
        assertNull(RoomFrame.between(mark, mark.copy(x = Float.NaN)))
    }

    /**
     * The player looked behind them and stood 1.2 m to the side when the garden opened again: the Stage is turned by
     * 180 degrees and moved. Every saved pose is where it was in the room: at the same place and turn relative to
     * the room's anchor.
     */
    @Test fun aTurnedAndMovedStageShowsEverySavedPoseWhereItWasInTheRoom() {
        for (turned in listOf(PI.toFloat(), 0.5f, -2.2f, 3.1f)) {
            val room = RoomFrame.Mark(0.2f, 0.01f, -0.1f, 0.4f)                       // the anchor when it was made
            // The same anchor seen from the new Stage: any rigid upright change.
            val now = RoomFrame.Mark(1.2f, -0.02f, 0.7f, RoomFrame.wrap(0.4f + turned))
            val frame = RoomFrame.between(room, now)!!
            assertFalse(frame.identity)
            fun relative(anchor: RoomFrame.Mark, t: PotTransform): List<Float> {
                val dx = t.position.x - anchor.x; val dz = t.position.z - anchor.z
                val c = cos(anchor.yaw); val s = sin(anchor.yaw)
                return listOf(dx * c - dz * s, t.position.y - anchor.y, dx * s + dz * c, RoomFrame.wrap(yaw(t.rotation) - anchor.yaw))
            }
            for (saved in listOf(PotTransform(PotVector(0.6f, 0.02f, -1.3f), turn(1.1f)), PotTransform(PotVector(-1.4f, 0.8f, 0.3f), turn(-2.9f)), PotTransform(PotVector(0f, 1.5f, -2.4f)))) {
                val shown = frame.toStage(saved)
                val before = relative(room, saved); val after = relative(now, shown)
                for (i in 0..2) assertEquals("place relative to the anchor, turned $turned", before[i], after[i], 1e-3f)
                assertEquals("turn relative to the anchor", 0f, RoomFrame.wrap(before[3] - after[3]), 1e-3f)
                // What is saved when the player then moves it is the room's pose again.
                val back = frame.toRoom(shown)
                assertTrue(near(saved.position, back.position)); assertEquals(0f, RoomFrame.wrap(yaw(saved.rotation) - yaw(back.rotation)), 1e-4f)
                assertEquals("the size is never changed", saved.scale, shown.scale)
            }
            // The anchor itself is where it is seen.
            assertTrue(near(PotVector(now.x, now.y, now.z), frame.toStage(PotVector(room.x, room.y, room.z)), 1e-3f))
            val again = RoomFrame.markInRoom(frame, now)
            assertEquals(room.x, again.x, 1e-3f); assertEquals(room.z, again.z, 1e-3f); assertEquals(0f, RoomFrame.wrap(room.yaw - again.yaw), 1e-3f)
        }
    }

    @Test fun aLeaningRotationKeepsItsLeanAndOnlyTurnsAboutTheVerticalAxis() {
        val lean = PotRotation(0.2588f, 0f, 0f, 0.9659f) // 30 degrees about x
        val frame = RoomFrame(1.0f, 0.5f, 0f, -0.5f)
        val shown = frame.toStage(PotTransform(PotVector(), lean))
        assertEquals(WallMount.tilt(lean), WallMount.tilt(shown.rotation), 1e-4f)
        assertNull("straight up has no heading", RoomFrame.heading(PotRotation(-0.7071f, 0f, 0f, 0.7071f)))
    }

    @Test fun theRoomFrameFileIsStrictChecksummedAndNeverOverwrittenWhenUnreadable() {
        val record = RoomFrameRecord("0f8fad5b-d9cb-469f-a165-70867728950e", RoomFrame.Mark(0.25f, -0.01f, 1.5f, -2.75f))
        val bytes = RoomFrameCodec.encode(record)
        assertEquals(record, RoomFrameCodec.decode(bytes))
        val text = String(bytes)
        assertTrue(text.startsWith("magic-garden-room-frame-v1\n"))
        for (broken in listOf(text.replace("0.25", "0.26"), text.replace("v1", "v2"), text + "x", text.replace("anchor=0f8f", "anchor=0F8F"), ""))
            assertTrue("rejected: $broken", runCatching { RoomFrameCodec.decode(broken.toByteArray()) }.isFailure)
        assertTrue(runCatching { RoomFrameCodec.encode(record.copy(anchorId = "not-a-uuid")) }.isFailure)
        assertTrue(runCatching { RoomFrameCodec.encode(record.copy(mark = record.mark.copy(x = 80f))) }.isFailure)

        val dir = Files.createTempDirectory("room-frame").toFile()
        try {
            val file = File(dir, RoomFrameStore.NAME)
            val store = RoomFrameStore(file)
            assertNull(store.load()); assertNull(store.blocked)
            assertTrue(store.save(record)); assertEquals(record, RoomFrameStore(file).load())
            assertFalse(File(file.path + ".tmp").exists())
            // Unreadable: kept byte for byte, no save.
            file.writeText("something else")
            val blocked = RoomFrameStore(file)
            assertNull(blocked.load()); assertNotNull(blocked.blocked)
            assertFalse(blocked.save(record)); assertEquals("something else", file.readText())
            // A read-only profile never writes.
            val other = File(dir, "ro.properties")
            assertFalse(RoomFrameStore(other, readOnly = true).save(record)); assertFalse(other.exists())
        } finally { dir.deleteRecursively() }
    }

    // ---- Item 5: a wall item goes onto any wall.

    /** A room corner: wall A along x at z = -2 (facing +z), wall B along z at x = 2 (facing -x), both 0..2.4 m high. */
    private val a = WallFace("A", listOf(SurfacePoint(-2f, 0f, -2f), SurfacePoint(2f, 0f, -2f), SurfacePoint(2f, 2.4f, -2f), SurfacePoint(-2f, 2.4f, -2f)), listOf(0, 1, 2, 0, 2, 3), SurfacePoint(0f, 0f, 1f))
    private val b = WallFace("B", listOf(SurfacePoint(2f, 0f, -2f), SurfacePoint(2f, 0f, 2f), SurfacePoint(2f, 2.4f, 2f), SurfacePoint(2f, 2.4f, -2f)), listOf(0, 1, 2, 0, 2, 3), SurfacePoint(-1f, 0f, 0f))
    /** The wall across the room from A. */
    private val c = WallFace("C", listOf(SurfacePoint(-2f, 0f, 2f), SurfacePoint(2f, 0f, 2f), SurfacePoint(2f, 2.4f, 2f), SurfacePoint(-2f, 2.4f, 2f)), listOf(0, 1, 2, 0, 2, 3), SurfacePoint(0f, 0f, -1f))

    @Test fun aDraggedWallItemSlidesOnItsWallAndGoesRoundTheCornerOntoTheNextOne() {
        val faces = listOf(a, b, c)
        var face = a; var at = SurfacePoint(0f, 1.4f, -2f + WallMount.LIFT_M); var hand = at
        // Along A toward the corner: it stays on A, flush.
        repeat(18) {
            val g = WallMount.glide(faces, face, at, hand + SurfacePoint(0.1f, 0f, 0f)); face = g.face; at = g.point; hand = g.hand
        }
        assertEquals("A", face.id); assertEquals(1.8f, at.x, 1e-3f); assertEquals(WallMount.LIFT_M, WallMount.distance(a, at), 1e-4f)
        // Past the corner and out along B: it is on B, flush, at the same height, facing out of B.
        repeat(12) {
            val g = WallMount.glide(faces, face, at, hand + SurfacePoint(0.05f, 0f, 0.1f)); face = g.face; at = g.point; hand = g.hand
            assertTrue("always on a wall: $at", WallMount.on(face, at) && abs(WallMount.distance(face, at) - WallMount.LIFT_M) < 1e-3f)
        }
        assertEquals("B", face.id); assertEquals(1.4f, at.y, 1e-3f); assertTrue(at.z > -1.5f)
        val pose = WallMount.pose(face, at)
        assertEquals("faces out of B", -PI.toFloat() / 2, yaw(pose.rotation), 1e-3f); assertEquals(0f, WallMount.tilt(pose.rotation), 1e-5f)
    }

    @Test fun aDraggedWallItemCrossesTheRoomToTheOppositeWallAndStaysPutOverNoWall() {
        val faces = listOf(a, b, c)
        var face = a; var at = SurfacePoint(-1f, 1.2f, -2f + WallMount.LIFT_M); var hand = at
        val seen = mutableListOf<String>()
        repeat(40) {
            val g = WallMount.glide(faces, face, at, hand + SurfacePoint(0f, 0f, 0.1f)); face = g.face; at = g.point; hand = g.hand; seen += face.id
        }
        assertEquals("C", face.id); assertEquals(listOf("A", "C"), seen.distinct())
        assertEquals("it changes wall past the middle of the room, not at once", "A", seen[18])
        assertEquals(-1f, at.x, 1e-3f); assertEquals(1.2f, at.y, 1e-3f)
        // Far above every wall: it stays on its wall, at the wall's edge, and comes back as soon as the hand does.
        repeat(30) { val g = WallMount.glide(faces, face, at, hand + SurfacePoint(0f, 0.2f, 0f)); face = g.face; at = g.point; hand = g.hand }
        assertEquals("C", face.id); assertTrue(WallMount.on(c, at) && at.y <= 2.4f + 1e-4f)
        assertTrue("the hand point is held near the item", (hand - at).length() <= WallMount.OVERSHOOT_M + 1e-4f)
        val down = WallMount.glide(faces, face, at, hand + SurfacePoint(0f, -0.6f, 0f))
        assertTrue("it follows the hand back at once", down.point.y < at.y - 0.1f)
        // One wall only (as before round 7): never off it.
        val alone = WallMount.glide(listOf(a), a, SurfacePoint(1.9f, 1f, -2f), SurfacePoint(3.5f, 1f, 1f))
        assertEquals("A", alone.face.id); assertTrue(WallMount.on(a, alone.point))
        assertEquals("a point that is not a number moves nothing", a, WallMount.glide(faces, a, SurfacePoint(0f, 1f, -2f), SurfacePoint(Float.NaN, 0f, 0f)).face)
    }

    // ---- Item 8: panels that follow the view.

    // 1.1.0 (2026-12-06): rewritten for the new rule. A panel follows only a real change of facing (more than 60
    // degrees for 0.5 s) and then goes to its home place below the view; it no longer keeps an offset.
    @Test fun anOpenPanelStaysWhileThePlayerLooksAroundAndGoesHomeAfterARealTurn() {
        val head = PotVector(0f, 1.5f, 0f); val ahead = PotVector(0f, -0.3f, -1f)
        val start = ViewFollow.place(head, ahead, ViewFollow.HOME)
        assertTrue("home: below the view centre", near(PotVector(0f, 1.2f, -0.577f), start))
        val f = ViewFollow.Follower()
        var now = 0L; var at = start
        // Small head movements and looking around by up to 50 degrees: nothing moves.
        for (i in 1..300) { now += 16; val yaw = Math.toRadians(50.0 * sin(i / 20f)).toFloat()
            assertNull(f.step(at, PotVector(0.05f * sin(i / 5f), 1.5f + 0.02f * cos(i / 3f), 0f), PotVector(sin(yaw), 0.4f * cos(i / 7f), -cos(yaw)), now, 16)) }
        // A glance of 90 degrees shorter than the hold time: nothing moves, and the time does not add up.
        val right = PotVector(1f, 0f, 0f)
        repeat(3) { for (i in 1..25) { now += 16; assertNull(f.step(at, head, right, now, 16)) }; now += 16; assertNull(f.step(at, head, ahead, now, 16)) }
        // The player turns to the right by 90 degrees and stays: after the hold time the panel glides home there.
        val target = ViewFollow.place(head, right, ViewFollow.HOME)
        assertTrue(near(PotVector(0.577f, 1.2f, 0f), target))
        var moves = 0; var firstMove = -1L; val begun = now
        for (i in 1..250) {
            now += 16
            val next = f.step(at, head, right, now, 16) ?: continue
            if (firstMove < 0) firstMove = now - begun
            assertTrue("each step is small and toward the target", ViewFollow.run { val d0 = dist(at, target); val d1 = dist(next, target); d1 < d0 && dist(at, next) < 0.2f })
            at = next; moves++
        }
        assertTrue("after the hold time: $firstMove ms", firstMove in ViewFollow.HOLD_MS..(ViewFollow.HOLD_MS + 40))
        assertTrue(near(target, at)); assertFalse(f.moving); assertTrue(moves > 10)
        for (i in 1..60) { now += 16; assertNull(f.step(at, head, right, now, 16)) }
        // The player drags it anywhere (far to the side, high, 1.4 m away): it stays exactly there...
        f.reset()
        val dragged = ViewFollow.place(head, right, ViewFollow.Offset(1.0f, 0.5f, 1.0f))
        for (i in 1..200) { now += 16; assertNull(f.step(dragged, head, right, now, 16)) }
        // ...also while the player looks 30 degrees further away from it (75 degrees in all would move it; 45 + 10 does not).
        val alittle = PotVector(cos(Math.toRadians(10.0).toFloat()), 0f, -sin(Math.toRadians(10.0).toFloat()))
        for (i in 1..200) { now += 16; assertNull(f.step(dragged, head, alittle, now, 16)) }
        // ...until the next real change of facing: then it returns to the home place.
        val back = PotVector(-1f, 0f, 0f); at = dragged
        repeat(300) { now += 16; f.step(at, head, back, now, 16)?.let { at = it } }
        assertTrue(near(ViewFollow.place(head, back, ViewFollow.HOME), at)); assertFalse(f.moving)
        // Paused (the host resets on every frame of an Ivy mode or a drag): nothing moves however long.
        val paused = ViewFollow.Follower()
        repeat(200) { now += 16; paused.reset(); assertNull(paused.step(start, head, back, now, 16)) }
        // A view straight up or down has no facing: nothing moves.
        val none = ViewFollow.Follower()
        repeat(200) { now += 16; assertNull(none.step(start, head, PotVector(0.01f, -1f, 0.01f), now, 16)); assertNull(none.step(start, head, null, now, 16)) }
        // A long pause between frames does not make it jump.
        val g = ViewFollow.Follower(); g.step(start, head, right, 0, 16); val jump = g.step(start, head, right, 5000, 5000)!!
        assertTrue(ViewFollow.run { dist(start, jump) } < 0.6f * ViewFollow.run { dist(start, target) })
        // The star button's home is beside the tray's: the same height and distance, and it is judged against its own home.
        assertEquals(ViewFollow.HOME.up, ViewFollow.MENU_HOME.up, 0f)
        val menu = ViewFollow.place(head, ahead, ViewFollow.MENU_HOME); val m = ViewFollow.Follower()
        for (i in 1..200) { now += 16; val yaw = Math.toRadians(-50.0).toFloat(); assertNull(m.step(menu, head, PotVector(sin(yaw), 0f, -cos(yaw)), now, 16, ViewFollow.MENU_HOME)) }
    }

    @Test fun lookingStraightUpOrDownUsesStraightAhead() {
        assertEquals(0f to -1f, ViewFollow.level(PotVector(0.01f, -1f, 0.01f))); assertEquals(0f to -1f, ViewFollow.level(null))
        val o = ViewFollow.Offset(0.35f, 1.1f, 1.4f)
        assertTrue("the default star button place", near(PotVector(0.35f, 1.1f, -1.4f), ViewFollow.place(PotVector(0f, 0f, 0f), PotVector(0f, 0f, -1f), o)))
        assertTrue("turned round: on the player's right again", near(PotVector(-0.35f, 1.1f, 1.4f), ViewFollow.place(PotVector(0f, 0f, 0f), PotVector(0f, 0f, 1f), o)))
        assertEquals(o.right, ViewFollow.offset(PotVector(1f, 1f, 1f), PotVector(0.6f, 0f, 0.8f), ViewFollow.place(PotVector(1f, 1f, 1f), PotVector(0.6f, 0f, 0.8f), o)).right, 1e-5f)
    }

    // ---- Item 4 (pure part): a turn about the vertical axis survives the frame both ways.
    @Test fun aTurnedPlantKeepsItsTurnThroughTheRoomFrame() {
        val turned = PlantYaw.turned(PotRotation(), 3)
        val frame = RoomFrame(2.1f, 0.3f, 0f, 0.2f)
        assertEquals(0f, RoomFrame.wrap(yaw(turned) - yaw(frame.toRoom(frame.toStage(PotTransform(rotation = turned))).rotation)), 1e-4f)
    }
}
