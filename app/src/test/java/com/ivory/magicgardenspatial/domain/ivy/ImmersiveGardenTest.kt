package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.surface.*
import java.io.File
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

/** v1.1 Immersive Garden: the pure layout (planes, supports, area), the restore rule and the saved switch. */
class ImmersiveGardenTest {
    private val L = ImmersiveGardenLayout
    private val left = L.walls.first()
    private fun stroke(id: Long = 1, plane: String = left.id, y: Float = 0.6f) = IvySavedStroke(
        IvyPath(id, plane, (0..50).map { SurfacePoint(-0.2f + it * .006f, y, 0f) }), id, left.wall().copy(id = plane, local = left.local.copy(id = plane)), "session")

    @Test fun theFixedPlanesAreFlatUprightAndFaceIntoTheGarden() {
        assertEquals(listOf("immersive:wall-left", "immersive:wall-right", "immersive:wall-left-back", "immersive:wall-right-back", "immersive:wall-house-right", "immersive:wall-house-left"), L.walls.map { it.id })
        val inward = mapOf("immersive:wall-left" to SurfacePoint(1f, 0f, 0f), "immersive:wall-right" to SurfacePoint(-1f, 0f, 0f), "immersive:wall-left-back" to SurfacePoint(1f, 0f, 0f), "immersive:wall-right-back" to SurfacePoint(-1f, 0f, 0f),
            "immersive:wall-house-right" to SurfacePoint(0f, 0f, -1f), "immersive:wall-house-left" to SurfacePoint(0f, 0f, -1f))
        for (w in L.walls) {
            val wall = w.wall()
            assertTrue(w.id, wall.valid)
            val n = wall.pose.directionToStage(wall.normal)
            assertEquals("exactly upright: the normal is level", 0f, n.y, 1e-6f)
            assertTrue("faces into the garden", n.dot(inward.getValue(w.id)) > 0.9999f)
            val corners = wall.local.vertices.map(wall.pose::toStage)
            // Exactly flat: every corner is in one plane; exactly vertical: bottom on the ground, sides plumb.
            assertTrue(corners.all { abs((it - corners.first()).dot(n)) < 1e-5f })
            assertEquals(w.bottom, corners.minOf { it.y }, 1e-6f); assertEquals(w.height, corners.maxOf { it.y }, 1e-6f)
            assertEquals(0f, (corners[3] - corners[0]).let { abs(it.x) + abs(it.z) }, 1e-5f)
        }
    }

    @Test fun everyPlaneLiesOnItsWallsMeasuredFlatFaceOneCentimetreInFront() {
        fun xs(w: ImmersiveGardenLayout.Wall) = w.wall().let { wall -> wall.local.vertices.map(wall.pose::toStage) }
        val N = ImmersiveGardenLayout.Native
        for ((i, w) in L.walls.filter { "house" !in it.id }.withIndex()) {
            val c = xs(w); val segment = i / 2
            assertEquals("1 cm in front of the stone face", L.SIDE_FACE_X - L.SURFACE_FRONT, abs(c.first().x), 1e-5f)
            // Between the two pillars of its own segment, above the base and below the cap, and in front of the house wall.
            val from = L.SIDE_MIN_Z + segment * L.SIDE_LENGTH
            assertTrue(c.minOf { it.z } >= from + L.SIDE_LENGTH * N.SIDE_PILLAR && c.maxOf { it.z } <= minOf(from + L.SIDE_LENGTH * (1 - N.SIDE_PILLAR), L.HOUSE_Z - 0.04f))
            assertTrue(c.minOf { it.y } >= L.SIDE_SCALE * N.SIDE_FACE_BOTTOM && c.maxOf { it.y } <= L.SIDE_SCALE * N.SIDE_FACE_TOP)
            if (segment == 0) assertTrue("a large plane reaching about 1.2 m up", c.maxOf { it.z } - c.minOf { it.z } > 1.9f && c.maxOf { it.y } > 1.15f)
            else assertTrue("a usable strip", c.maxOf { it.z } - c.minOf { it.z } > 0.6f)
        }
        // 2026-12-05: the house wall's flat face on both sides of the door, 1 cm in front of it; beside the step,
        // above the ground, under the eave, between the door and the side walls. More than 1.5 m wide and 2 m high.
        val house = L.walls.filter { "house" in it.id }
        assertEquals(listOf("immersive:wall-house-right", "immersive:wall-house-left"), house.map { it.id })
        for (w in house) {
            val c = xs(w)
            assertTrue(c.all { abs(it.z - (L.HOUSE_Z - L.SURFACE_FRONT)) < 1e-5f })
            assertTrue(c.minOf { abs(it.x) } >= L.HOUSE_STEP_HALF + 0.04f && c.minOf { abs(it.x) } > L.DOOR_ZONE_HALF && c.maxOf { abs(it.x) } <= L.SIDE_FACE_X - 0.04f)
            assertTrue(c.minOf { it.y } >= 0.04f && c.maxOf { it.y } <= L.HOUSE_EAVE_Y - 0.04f)
            assertTrue("wide and tall enough: $w", c.maxOf { it.x } - c.minOf { it.x } > 1.5f && c.maxOf { it.y } > 2.0f)
        }
        assertTrue(xs(house[0]).all { it.x < 0 } && xs(house[1]).all { it.x > 0 })
    }

    @Test fun aWallItemFindsAPlaneWhenThePlayerLooksAtIt() {
        val head = SurfacePoint(0f, 1.6f, 0f)
        val faces = L.ivyWalls().values.mapNotNull { WallMount.face(it, head) }
        assertEquals(6, faces.size)
        for ((id, direction) in listOf("immersive:wall-left" to SurfacePoint(-1f, 0f, 0f), "immersive:wall-right" to SurfacePoint(1f, 0f, 0f))) {
            val spot = WallMount.spot(faces, head, direction)
            assertEquals(id, spot?.face?.id)
            val w = L.walls.first { it.id == id }
            assertTrue("on the wall, as high as it goes: ${spot!!.point.y}", spot.point.y in w.bottom..w.height)
        }
        // Looking back at the house wall beside the door: the item goes on the house wall there, never on the door.
        for ((x, id) in listOf(-0.75f to "immersive:wall-house-right", 0.75f to "immersive:wall-house-left")) {
            val spot = WallMount.spot(faces, head, SurfacePoint(x, 0f, 1f))
            assertEquals(id, spot?.face?.id)
            assertTrue("beside the step: ${spot!!.point}", abs(spot.point.x) > L.HOUSE_STEP_HALF && abs(spot.point.z - L.HOUSE_Z) < 0.03f)
        }
        // Straight ahead there is only the fence, which is not a surface: the item goes to a side wall, never in front.
        val ahead = WallMount.spot(faces, head, SurfacePoint(0f, 0f, -1f))
        assertTrue(ahead == null || ahead.face.id in setOf("immersive:wall-left", "immersive:wall-right"))
    }

    @Test fun aSavedStrokeRestoresByItsFixedPlaneId() {
        val saved = stroke()
        assertNotNull(IvySnapshot(2, listOf(saved)).validate())
        val bound = L.bind(saved, L.ivyWalls())
        assertEquals("immersive-plane", bound!!.reference)
        assertEquals("ivy-restored-1", bound.path.planeId)
        assertEquals(left.pose, bound.wall.pose)
    }

    @Test fun round7TheIvyGetsThePlanesWhereTheYardIsAndAnOlderStrokeStaysWhereItWasPainted() {
        // The scene's root is 0.256 m behind the Stage's origin: the planes handed to the Ivy are moved by that.
        fun moved(w: IvyWall) = w.copy(pose = w.pose.copy(position = w.pose.position + SurfacePoint(0f, 0f, 0.256f)))
        val stage = L.ivyWalls().mapValues { moved(it.value) }
        // A point on the house wall as the pointer reports it (Stage coordinates) is on the moved plane, not on the old one.
        val house = L.walls.first { it.id == "immersive:wall-house-right" }
        val seen = house.wall().pose.toStage(SurfacePoint(0f, 1.2f, 0f)) + SurfacePoint(0f, 0f, 0.256f)
        assertTrue("on the plane the Ivy gets", abs(stage.getValue(house.id).pose.toLocal(seen).z) < 1e-4f)
        assertEquals("0.256 m behind the plane as it was handed over before", 0.256f, abs(house.wall().pose.toLocal(seen).z), 1e-3f)
        // A stroke saved before (with the yard's own pose) is bound with that pose: it is shown where it was painted.
        val old = stroke()
        assertEquals(left.pose, L.bind(old, stage)!!.wall.pose)
        // A stroke saved from now on (with the Stage pose) is on today's plane.
        val new = old.copy(wall = moved(old.wall))
        assertEquals(stage.getValue(left.id).pose, L.bind(new, stage)!!.wall.pose)
        // Where the root is at the origin nothing differs.
        assertEquals(left.pose, L.restoredPose(old, left.wall()))
    }

    @Test fun restoreRejectsUnknownChangedOrRealSurfaces() {
        val walls = L.ivyWalls()
        assertNull(L.bind(stroke(plane = "immersive:missing"), walls))
        val uuid = "11111111-2222-3333-4444-555555555555"
        assertNull(L.bind(stroke(plane = uuid), walls + (uuid to left.wall())))
        assertNull("shape changed", L.bind(stroke(), mapOf(left.id to left.copy(width = 1.2f).wall())))
        val off = stroke().let { it.copy(path = it.path.copy(points = it.path.points.map { p -> p.copy(y = p.y + 1.5f) })) }
        assertNull("path off the plane", L.bind(off, walls))
        // The real-room rule is unchanged: a plane ID alone is not evidence for it.
        assertNull(IvySpatialBinding.bind(stroke(), walls, "another-session", null, null))
    }

    @Test fun theDoorIsInTheCentreAndTheHouseWallTakesIvyOnBothSidesOfItOnly() {
        assertEquals(0f, (L.DOOR_MIN_X + L.DOOR_MAX_X) / 2, 1e-6f)
        val at = SurfacePoint(0f, 1.5f, 0f)
        fun hits(x: Float, y: Float) = L.ivyWalls().filter { it.value.hit(SurfaceRay(at, SurfacePoint(x, y, L.HOUSE_Z) - at)) != null }.keys
        // Beside the door, on the flat face: the house plane of that side.
        for (y in listOf(0.5f, 1.0f, 1.8f, 2.3f)) {
            for (x in listOf(-2.4f, -1.2f)) assertEquals(setOf("immersive:wall-house-right"), hits(x, y))
            for (x in listOf(1.2f, 2.4f)) assertEquals(setOf("immersive:wall-house-left"), hits(x, y))
        }
        // The step (beside the door leaf), the eave and above: nothing.
        for (x in listOf(-L.HOUSE_STEP_HALF + 0.02f, L.HOUSE_STEP_HALF - 0.02f)) for (y in listOf(0.03f, 1f)) assertTrue(hits(x, y).isEmpty())
        for (x in listOf(-2f, 2f)) for (y in listOf(L.HOUSE_EAVE_Y + 0.01f, L.HOUSE_EAVE_Y + 0.5f)) assertTrue(hits(x, y).isEmpty())
        // A ray at the door from the standing spot hits no Ivy plane.
        val eye = SurfacePoint(0f, 1.5f, 0f)
        for (x in listOf(L.DOOR_MIN_X + 0.01f, 0f, L.DOOR_MAX_X - 0.01f)) for (y in listOf(0.2f, 1f, 1.9f))
            assertTrue(L.ivyWalls().values.none { it.hit(SurfaceRay(eye, SurfacePoint(x, y, L.HOUSE_Z) - eye)) != null })
    }

    @Test fun aStrokeOfAnEarlierYardIsKeptInTheFileAndNotShownInMidAir() {
        // The first build's single house plane stood 2.0 m behind the standing spot; today's wall is further back.
        val old = ImmersiveGardenLayout.Wall(L.LEGACY_HOUSE, (-1.7f + 0.4f) / 2, 2.0f - L.SURFACE_FRONT, Math.PI.toFloat(), 2.1f, 1.8f)
        fun saved(id: Long, fromX: Float, toX: Float, y: Float) = IvySavedStroke(IvyPath(id, old.id, (0..40).map { i ->
            old.pose.toLocal(SurfacePoint(fromX + (toX - fromX) * i / 40f, y, old.z)) }), id, old.wall(), "session")
        val walls = L.ivyWalls()
        val beside = saved(1, -1.5f, -0.9f, 1.2f)
        assertNull("not shown where no wall stands any more", L.bind(beside, walls))
        // A stroke of the last yard's side plane (another size) is not shown either.
        val lastYard = ImmersiveGardenLayout.Wall(left.id, -1.79f, -0.1f, Math.PI.toFloat() / 2, 3.0f, 1.8f)
        val onIt = IvySavedStroke(IvyPath(2, left.id, (0..20).map { SurfacePoint(-0.2f + it * .01f, 1f, 0f) }), 2, lastYard.wall(), "session")
        assertNull(L.bind(onIt, walls))
        // Nothing is rewritten: the saved strokes are the same objects, and a snapshot with them is still valid.
        assertEquals(L.LEGACY_HOUSE, beside.path.planeId)
        assertNotNull(IvySnapshot(5, listOf(beside, onIt)).validate())
    }

    @Test fun theSkyBandNumbersAreTheScriptsNumbers() {
        val script = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "Tools/Immersive/make_sky_band.py") }.first { it.isFile }.readText()
        fun number(name: String) = Regex("(?m)^" + name + " = ([0-9.]+)").find(script)!!.groupValues[1].toFloat()
        val b = ImmersiveGardenLayout.SkyBand
        assertEquals(number("BAND_TOP"), b.TOP_V, 1e-6f); assertEquals(number("BAND_BOTTOM"), b.BOTTOM_V, 1e-6f)
        assertEquals(number("HALF_WIDTH").toInt(), b.HALF_WIDTH_PX); assertEquals(number("GUTTER").toInt(), b.GUTTER_PX); assertEquals(number("BAND_HEIGHT").toInt(), b.HEIGHT_PX)
        // The two halves meet: the end of one is the start of the other, and each shows its gutter-free part.
        assertEquals(b.GUTTER_PX / 4096f, b.pictureU(b.FRONT_U, b.FRONT_U), 1e-7f)
        assertEquals(1 - b.GUTTER_PX / 4096f, b.pictureU(b.BACK_U, b.FRONT_U), 1e-7f)
        assertEquals(0f, b.pictureV(b.TOP_V), 1e-6f); assertEquals(1f, b.pictureV(b.BOTTOM_V), 1e-6f)
        // The band is a cylinder inside the sky sphere, seen in the same direction as the panorama's own point.
        for (u in listOf(0.25f, 0.5f, 0.9f, 1.25f)) for (v in listOf(b.TOP_V, 0.5f, b.BOTTOM_V)) {
            val p = b.point(u, v); val d = L.skyDirection(u, v)
            val length = kotlin.math.sqrt(p.x * p.x + p.y * p.y + p.z * p.z)
            assertEquals(b.RADIUS, kotlin.math.sqrt(p.x * p.x + p.z * p.z), 1e-3f)
            assertTrue(length < L.SKY_RADIUS - 1f)
            assertEquals(d.x, p.x / length, 1e-5f); assertEquals(d.y, p.y / length, 1e-5f); assertEquals(d.z, p.z / length, 1e-5f)
        }
        assertTrue("straight ahead is in the middle of the front half", abs(b.pictureU(0.5f, b.FRONT_U) - 0.5f) < 1e-6f)
    }
}
