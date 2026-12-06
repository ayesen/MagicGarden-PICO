package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotVector
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CourtyardModelsTest {
    private val L = ImmersiveGardenLayout
    private val M = CourtyardModels
    private fun near(a: Float, b: Float) = assertEquals(a, b, 1e-4f)

    /** A model point after the holder and the place: garden coordinates. */
    private fun world(p: PotVector, h: CourtyardModels.Holder, place: CourtyardModels.Place): PotVector {
        val x = p.x * h.scale.x + h.offset.x; val y = p.y * h.scale.y + h.offset.y; val z = p.z * h.scale.z + h.offset.z
        val c = cos(place.yaw); val s = sin(place.yaw)
        return PotVector(place.x + x * c + z * s, y, place.z - x * s + z * c)
    }
    // An awkward model: off-centre pivot, not on the ground, arbitrary size.
    private val min = PotVector(-3f, 2f, 1f); private val max = PotVector(5f, 6f, 3f)
    private fun place(piece: String) = M.places.first { it.piece == piece }

    @Test fun everyPlaceholderPieceHasAFileAndEveryFixedPlaceIsAPiece() {
        assertEquals(M.pieceFiles.keys - "fence", M.places.map { it.piece }.toSet())
        M.places.forEach { assertEquals(M.pieceFiles[it.piece], it.file) }
        assertEquals(2, M.places.count { it.file == M.CHAIR }); assertEquals(2 * L.SIDE_SEGMENTS, M.places.count { it.file == M.SIDE_WALL })
    }

    // The supplied models' own bounds (ImmersiveGardenLayout.Native).
    private val N = ImmersiveGardenLayout.Native
    private fun box(w: Float, h: Float, d: Float) = PotVector(-w / 2, 0f, -d / 2) to PotVector(w / 2, h, d / 2)
    private val sideBox = box(N.SIDE_W, N.SIDE_H, N.SIDE_D); private val houseBox = box(N.HOUSE_W, N.HOUSE_H, N.HOUSE_D); private val fenceBox = box(N.FENCE_W, N.FENCE_H, N.FENCE_D)

    @Test fun aWallModelFillsItsWallWithItsFrontFaceOnTheWallLineAndTheOtherSideIsMirrored() {
        val (lo, hi) = sideBox
        for ((piece, side) in listOf("side_wall_left" to -1f, "side_wall_right" to 1f)) {
            val p = place(piece); val h = M.holder(lo, hi, p)!!
            // The flat stone face is on the wall line; the body is outside it, the pillars stand out into the yard.
            near(side * L.SIDE_FACE_X, world(PotVector(0f, 0.2f, hi.z - N.SIDE_FACE_TO_FRONT), h, p).x)
            assertTrue(abs(world(PotVector(0f, 0.2f, lo.z), h, p).x) > L.SIDE_FACE_X)
            near(side * (L.SIDE_FACE_X - L.SIDE_PILLAR_OUT), world(PotVector(0f, 0.2f, hi.z), h, p).x)
            // Bottom on the ground, top at the wall height, from the side fence's end to the house wall: no gap.
            near(0f, world(lo, h, p).y); near(L.SIDE_HEIGHT, world(hi, h, p).y)
            val ends = listOf(world(PotVector(lo.x, 0f, 0f), h, p).z, world(PotVector(hi.x, 0f, 0f), h, p).z)
            // The front segment is whole: from the side fence's end, one native segment long.
            near(L.SIDE_MIN_Z, ends.min()); near(L.SIDE_MIN_Z + L.SIDE_LENGTH, ends.max())
            // The back segment follows without a gap, is whole too, and ends behind the house wall's face (unseen there).
            val q = place(piece + "_back"); val hq = M.holder(lo, hi, q)!!
            val back = listOf(world(PotVector(lo.x, 0f, 0f), hq, q).z, world(PotVector(hi.x, 0f, 0f), hq, q).z)
            near(ends.max(), back.min()); near(L.SIDE_BACK_Z, back.max()); assertTrue(back.max() > L.HOUSE_Z && back.min() < L.HOUSE_Z)
            assertEquals(h.scale, hq.scale)
            assertTrue("hidden inside the house wall's depth", L.SIDE_BACK_Z <= L.HOUSE_Z + L.HOUSE_WIDTH * (N.HOUSE_D - N.HOUSE_FACE_TO_FRONT))
        }
        val left = place("side_wall_left"); val right = place("side_wall_right")
        near(world(PotVector(lo.x, 0f, 0f), M.holder(lo, hi, left)!!, left).z, world(PotVector(lo.x, 0f, 0f), M.holder(lo, hi, right)!!, right).z)
        assertTrue(M.holder(lo, hi, right)!!.scale.x < 0f); assertTrue(M.holder(lo, hi, left)!!.scale.x > 0f)
    }

    /** 2026-12-04: no segment is stretched. Each supplied model gets ONE scale on all three axes. */
    @Test fun everySuppliedModelKeepsItsNativeProportions() {
        fun uniform(name: String, s: PotVector) { assertEquals("$name x/y", abs(s.x), s.y, 0.004f * s.y); assertEquals("$name z/y", s.z, s.y, 0.004f * s.y) }
        val boxes = mapOf(M.SIDE_WALL to sideBox, M.HOUSE_WALL to houseBox, M.SOFA to box(N.SOFA_W, N.SOFA_H, N.SOFA_D), M.COFFEE_TABLE to box(N.COFFEE_W, N.COFFEE_H, N.COFFEE_D),
            M.TABLE to box(N.TABLE_W, N.TABLE_H, N.TABLE_D), M.CHAIR to box(N.CHAIR_W, N.CHAIR_H, N.CHAIR_D))
        for (p in M.places) { val (lo, hi) = boxes.getValue(p.file); uniform(p.piece, M.holder(lo, hi, p)!!.scale) }
        val fence = M.fence(fenceBox.first, fenceBox.second)
        assertEquals("three segments in front, one on each side", L.FRONT_SEGMENTS + 2 * L.SIDE_FENCE_SEGMENTS, fence.size)
        for (p in fence) uniform("fence", M.holder(fenceBox.first, fenceBox.second, p)!!.scale)
        // Natural sizes: pickets 0.8 m, stone walls 1.2 m, the house door about 2.1 m tall and 1 m wide.
        near(0.8f, L.FENCE_HEIGHT); near(1.5f, L.SIDE_HEIGHT)
        assertTrue("door height ${L.DOOR_HEIGHT}", L.DOOR_HEIGHT in 2.0f..2.25f); assertTrue("door width ${L.DOOR_WIDTH}", L.DOOR_WIDTH in 0.9f..1.1f)
        // The yard the owner asked for: fence about 3.5 m ahead and 2.8 m to each side, house about 2.5 m behind, side walls about 2.5 m long.
        assertEquals(-3.5f, L.FENCE_Z, 0.15f); assertEquals(2.8f, L.HALF_WIDTH, 0.1f); assertEquals(2.5f, L.HOUSE_Z, 0.2f)
        // The side walls (evening round): 1.5 m tall, two whole segments, seen from 1.6 m in front of the standing spot back to the house wall, ending well before the fence corners.
        assertEquals(2, L.SIDE_SEGMENTS); assertTrue(L.SIDE_MIN_Z < -1.4f && L.SIDE_MIN_Z - L.FENCE_Z > 1.5f); near(L.HOUSE_Z, L.SIDE_MAX_Z)
        // Furniture at real sizes.
        near(1.6f, L.sofa.sizeZ); assertEquals(0.75f, L.table.height, 1e-3f); assertEquals(0.9f, L.chairs.first().height, 1e-3f)
    }

    @Test fun theHouseWallFacesThePlayerOnTheHouseLine() {
        val p = place("house_wall"); val h = M.holder(min, max, p)!!
        near(L.HOUSE_Z, world(PotVector(1f, 3f, 3f - M.HOUSE_FACE_INSET * 2f), h, p).z)
        assertTrue("the roof edge stands out toward the player", world(PotVector(1f, 3f, 3f), h, p).z < L.HOUSE_Z)
        assertTrue(world(PotVector(1f, 3f, 1f), h, p).z > L.HOUSE_Z)
        // The model's left (min x) is at the player's right when they face the wall: garden -x... seen from the front, model +x is the viewer's right.
        near(L.HOUSE_WIDTH / 2, world(PotVector(-3f, 2f, 3f), h, p).x); near(-L.HOUSE_WIDTH / 2, world(PotVector(5f, 2f, 3f), h, p).x)
        near(L.HOUSE_HEIGHT, world(max, h, p).y)
    }

    @Test fun theTableTopsArePlantSurfacesAtTheModelsRealTopHeights() {
        val c = place("coffee_table"); val (clo, chi) = box(N.COFFEE_W, N.COFFEE_H, N.COFFEE_D); val hc = M.holder(clo, chi, c)!!
        near(L.COFFEE_TOP_HEIGHT, world(PotVector(0f, N.COFFEE_TOP, 0f), hc, c).y)
        assertTrue(L.coffeeTableTop.vertices.all { it.y == L.COFFEE_TOP_HEIGHT })
        assertEquals("a coffee table's height", 0.40f, L.COFFEE_TOP_HEIGHT, 0.03f)
        val t = place("table"); val (tlo, thi) = box(N.TABLE_W, N.TABLE_H, N.TABLE_D); val ht = M.holder(tlo, thi, t)!!
        near(L.TABLE_HEIGHT, world(PotVector(0f, N.TABLE_TOP, 0f), ht, t).y); near(0.75f, world(thi, ht, t).y)
        assertTrue(L.tableTop.vertices.all { it.y == L.TABLE_HEIGHT })
        // Final fix 2026-12-06: the tops are at the packaged models' measured top surfaces, so a Flower Patch's painted
        // ground (at least 4 mm above the surface) is above the table and not inside it.
        assertEquals(0.798f, N.TABLE_TOP, 0f); assertEquals(0.4525f, N.COFFEE_TOP, 0f)
        assertTrue("above the round table's flat top", L.TABLE_HEIGHT + com.ivory.magicgardenspatial.content.GrassPatchTuning.LIFT_M > 0.7981f * L.TABLE_SIZE)
        assertTrue("above 99 of 100 parts of the coffee table's uneven top", L.COFFEE_TOP_HEIGHT + com.ivory.magicgardenspatial.content.GrassPatchTuning.LIFT_M > 0.4568f * L.COFFEE_SIZE)
        // A patch saved on a top at the old height is shown on the top; anything else is left where it is.
        val oldTable = L.TABLE_SIZE * 0.791f; val oldCoffee = L.COFFEE_SIZE * 0.445f
        assertEquals(L.TABLE_HEIGHT, L.reseated(L.TABLE_X + 0.1f, L.TABLE_Z, oldTable), 0f)
        assertEquals(L.COFFEE_TOP_HEIGHT, L.reseated(L.coffeeTable.x, L.coffeeTable.z - 0.1f, oldCoffee), 0f)
        assertEquals(L.TABLE_HEIGHT, L.reseated(L.TABLE_X, L.TABLE_Z, L.TABLE_HEIGHT), 0f)
        assertEquals("on the lawn", 0f, L.reseated(1.5f, 1.5f, 0f), 0f); assertEquals("held above", L.TABLE_HEIGHT + 0.2f, L.reseated(L.TABLE_X, L.TABLE_Z, L.TABLE_HEIGHT + 0.2f), 0f)
        assertEquals("far under the top", oldTable - 0.05f, L.reseated(L.TABLE_X, L.TABLE_Z, oldTable - 0.05f), 0f)
        assertEquals("beside the table", oldTable, L.reseated(L.TABLE_X + L.TABLE_RADIUS + 0.05f, L.TABLE_Z, oldTable), 0f)
        // Each surface lies inside its round top.
        assertTrue(L.COFFEE_TOP_RADIUS < L.COFFEE_SIZE / 2 - 0.05f); assertTrue(L.TABLE_RADIUS < L.TABLE_SIZE / 2 - 0.05f)
        near(L.TABLE_X + L.TABLE_SIZE / 2, world(thi, ht, t).x); near(L.TABLE_Z - L.TABLE_SIZE / 2, world(tlo, ht, t).z)
    }

    @Test fun theSofaAndChairsKeepTheirProportionsInsideTheirBoxesAndFaceTheRightWay() {
        val s = place("sofa"); val h = M.holder(min, max, s)!!
        assertEquals(h.scale.x, h.scale.y, 0f); assertEquals(h.scale.y, h.scale.z, 0f)
        val a = world(min, h, s); val b = world(max, h, s)
        assertTrue(abs(a.x - b.x) <= L.sofa.sizeX + 1e-4f && abs(a.z - b.z) <= L.sofa.sizeZ + 1e-4f && maxOf(a.y, b.y) <= L.sofa.height + 1e-4f)
        near(0f, minOf(a.y, b.y)); near(L.sofa.x, (a.x + b.x) / 2); near(L.sofa.z, (a.z + b.z) / 2)
        // Front (+z of the model) toward the middle of the balcony.
        assertTrue(world(PotVector(1f, 2f, 3f), h, s).x > world(PotVector(1f, 2f, 1f), h, s).x)
        for (chair in L.chairs) {
            val p = place(chair.name); val hc = M.holder(min, max, p)!!
            val front = world(PotVector(1f, 2f, 3f), hc, p).z; val back = world(PotVector(1f, 2f, 1f), hc, p).z
            // The front of each chair is the side nearer the table.
            assertTrue(abs(front - L.TABLE_Z) < abs(back - L.TABLE_Z))
        }
    }

    @Test fun theFenceIsRepeatedAlongTheFrontAndTheTwoSidesWithoutGapsAndIsNeverAWall() {
        val places = M.fence(fenceBox.first, fenceBox.second)
        val front = places.filter { it.yaw == 0f }.sortedBy { it.x }
        assertEquals(L.FRONT_SEGMENTS, front.size)
        front.forEach { near(L.FENCE_Z, it.z); near(L.FENCE_HEIGHT, it.height); near(L.FENCE_UNIT, it.width) }
        near(-L.HALF_WIDTH + L.FENCE_UNIT / 2, front.first().x); near(L.HALF_WIDTH - L.FENCE_UNIT / 2, front.last().x)
        front.zipWithNext().forEach { (a, b) -> near(a.width, b.x - a.x) }
        for (side in listOf(-1f, 1f)) {
            val run = places.filter { it.yaw != 0f && it.x * side > 0 }.sortedBy { it.z }
            assertEquals(L.SIDE_FENCE_SEGMENTS, run.size)
            run.forEach { near(side * L.SIDE_X, it.x); near(L.FENCE_UNIT, it.width) }
            // From just behind the front fence back to the side wall's end: the front half, no gap.
            near(L.SIDE_FENCE_MIN_Z, run.first().z - L.FENCE_UNIT / 2); near(L.SIDE_MIN_Z, run.last().z + L.FENCE_UNIT / 2)
            run.zipWithNext().forEach { (a, b) -> near(a.width, b.z - a.z) }
        }
        // Another model's segment: a whole number still fits each run exactly (stretched by the little that needs).
        val other = M.fence(PotVector(0f, 0f, 0f), PotVector(1f, 1.6f, 0.1f))
        assertEquals(11, other.count { it.yaw == 0f }); other.filter { it.yaw == 0f }.forEach { near(2 * L.HALF_WIDTH / 11, it.width) }
        assertTrue(M.fence(PotVector(0f, 0f, 0f), PotVector(0f, 1f, 1f)).isEmpty())
        // A segment so small that it would need hundreds of copies is refused (the placeholder stays).
        assertTrue(M.fence(PotVector(0f, 0f, 0f), PotVector(0.01f, 1f, 0.01f)).isEmpty())
        assertTrue(L.walls.none { it.id.contains("fence") })
    }

    @Test fun potsStandAlongTheWallBasesAndTheFenceClearOfEverything() {
        assertTrue(M.pots(listOf("sofa.glb", "potty.glb")).isEmpty())
        val pots = M.pots(listOf("pot_b.glb", "sofa.glb", "pot_a.glb"))
        assertEquals(8, pots.size)
        assertEquals(List(8) { if (it % 2 == 0) "pot_a.glb" else "pot_b.glb" }, pots.map { it.file })
        val half = M.POT_WIDTH / 2
        for (p in pots) for (o in L.furniture + L.structures + L.magicTreeSolid)
            assertTrue("${p.piece} and ${o.name}", p.x + half <= o.minX || p.x - half >= o.maxX || p.z + half <= o.minZ || p.z - half >= o.maxZ)
        for (p in pots) assertTrue(kotlin.math.hypot(p.x - L.PATCH_X, p.z - L.PATCH_Z) > L.PATCH_RADIUS + half)
    }

    /** 2026-12-04: no model may intersect another, the fence or the walls; everything stands well inside the fence. */
    @Test fun nothingInTheYardIntersectsAnythingElse() {
        val solids = L.furniture + L.structures + L.magicTreeSolid
        fun overlap(a: ImmersiveGardenLayout.Solid, b: ImmersiveGardenLayout.Solid) =
            minOf(minOf(a.maxX, b.maxX) - maxOf(a.minX, b.minX), minOf(a.maxZ, b.maxZ) - maxOf(a.minZ, b.minZ))
        // Parts that are meant to meet: the fence runs at their corners, fence and wall end to end, the walls at the house, the step on the house.
        val joined = setOf(setOf("fence_front", "fence_left"), setOf("fence_front", "fence_right"), setOf("fence_left", "side_wall_left"), setOf("fence_right", "side_wall_right"),
            setOf("side_wall_left", "house_wall"), setOf("side_wall_right", "house_wall"), setOf("house_step", "house_wall"))
        for (i in solids.indices) for (j in i + 1 until solids.size) {
            val a = solids[i]; val b = solids[j]; val o = overlap(a, b)
            if (setOf(a.name, b.name) in joined) assertTrue("${a.name} and ${b.name} meet without a gap and without overlapping: $o", o in -1e-3f..1e-3f)
            else assertTrue("${a.name} and ${b.name} are ${-o} m apart", o <= -0.05f)
        }
        // Furniture and the Magic Tree: room around them, well inside the fence and the walls.
        val innerX = L.SIDE_X - L.FENCE_DEPTH / 2; val innerZ = L.FENCE_Z + L.FENCE_DEPTH / 2
        for (f in L.furniture + L.magicTreeSolid) {
            assertTrue("${f.name} inside the side fences", f.minX >= -innerX + 0.10f && f.maxX <= innerX - 0.10f)
            assertTrue("${f.name} inside the front fence", f.minZ >= innerZ + 0.10f)
            assertTrue("${f.name} clear of the doorstep", f.maxZ <= L.HOUSE_Z - L.HOUSE_STEP_OUT - 0.10f)
        }
        // The round tables against the round stone patch and the standing spot (boxes would be too strict / too loose).
        for (f in L.furniture + L.magicTreeSolid) {
            val nearest = kotlin.math.hypot(maxOf(f.minX - L.PATCH_X, 0f, L.PATCH_X - f.maxX), maxOf(f.minZ - L.PATCH_Z, 0f, L.PATCH_Z - f.maxZ))
            // The 2.6 m stone patch: a thing stands wholly on it (the coffee table) or wholly off it, never across its edge.
            val farthest = listOf(f.minX to f.minZ, f.minX to f.maxZ, f.maxX to f.minZ, f.maxX to f.maxZ).maxOf { (x, z) -> kotlin.math.hypot(x - L.PATCH_X, z - L.PATCH_Z) }
            val round = f.name == "coffee_table" || f.name == "table"
            val reach = if (round) kotlin.math.hypot((f.minX + f.maxX) / 2 - L.PATCH_X, (f.minZ + f.maxZ) / 2 - L.PATCH_Z) + (f.maxX - f.minX) / 2 else farthest
            val away = if (round) kotlin.math.hypot((f.minX + f.maxX) / 2 - L.PATCH_X, (f.minZ + f.maxZ) / 2 - L.PATCH_Z) - (f.maxX - f.minX) / 2 else nearest
            if (f.name == "coffee_table") assertTrue("coffee table wholly on the stone patch", reach <= L.PATCH_RADIUS)
            else assertTrue("${f.name} off the stone patch", away >= L.PATCH_RADIUS)
            assertTrue("${f.name} leaves the standing spot free", kotlin.math.hypot(maxOf(f.minX, 0f, -f.maxX), maxOf(f.minZ, 0f, -f.maxZ)) >= 0.6f)
        }
        // The concept: sofa and coffee table front-left with the Magic Tree a little in front of the sofa; table and chairs front-right.
        assertTrue(L.sofa.x < 0 && L.coffeeTable.x < 0 && L.sofa.z < 0 && L.MAGIC_TREE_X < 0 && L.MAGIC_TREE_Z < L.sofa.minZ)
        assertTrue(L.TABLE_X > 0 && L.TABLE_Z < 0 && L.chairs.all { it.x > 0 && it.z < 0 })
    }

    @Test fun theMagicTreeHasADefaultPoseAndKeepsThePlayersOwnInTheImmersiveGarden() {
        val old = com.ivory.magicgardenspatial.domain.model.PotTransform(PotVector(0.4f, 0.3f, -1.1f), com.ivory.magicgardenspatial.domain.model.PotRotation(0f, 1f, 0f, 0f))
        val base = com.ivory.magicgardenspatial.domain.model.PotTransform()
        val fixed = L.magicTree(base)
        assertEquals("its base on the ground (its origin is at half its height)", PotVector(L.MAGIC_TREE_X, 2.2f * com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullHeight / 2, L.MAGIC_TREE_Z), fixed.position)
        assertEquals(PotVector(2.2f, 2.2f, 2.2f), fixed.scale)
        // Nothing saved, or a pose of an earlier build (another size): the default spot.
        assertEquals(fixed, L.magicTree(null, base)); assertEquals(fixed, L.magicTree(old, base))
        assertEquals(fixed, L.magicTree(fixed.copy(scale = PotVector(1.6f, 1.6f, 1.6f), position = PotVector(-1f, 0.84f, -2.5f)), base))
        // The player's own drag and turn at today's size are kept exactly.
        val moved = fixed.copy(position = PotVector(0.8f, fixed.position.y, 0.5f), rotation = com.ivory.magicgardenspatial.domain.model.PotRotation(0f, 0.6f, 0f, 0.8f))
        assertEquals(moved, L.magicTree(moved, base))
        // A pose outside the yard is not kept.
        assertEquals(fixed, L.magicTree(moved.copy(position = PotVector(9f, fixed.position.y, 0f)), base))
        // It faces the standing spot: its front (+z) turned towards the origin.
        val q = fixed.rotation; val fx = 2 * (q.x * q.z + q.w * q.y); val fz = 1 - 2 * (q.x * q.x + q.y * q.y)
        val d = kotlin.math.hypot(L.MAGIC_TREE_X, L.MAGIC_TREE_Z)
        assertEquals(-L.MAGIC_TREE_X / d, fx, 1e-4f); assertEquals(-L.MAGIC_TREE_Z / d, fz, 1e-4f)
        com.ivory.magicgardenspatial.domain.model.LayoutValidation.validate(listOf(com.ivory.magicgardenspatial.domain.model.FlowerpotData(com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullId, fixed)))
        assertTrue("within reach of a ray, in front of the player on the left", d in 2.0f..3.5f && L.MAGIC_TREE_X < 0 && L.MAGIC_TREE_Z < L.sofa.minZ)
    }

    @Test fun theSkyPictureIsSeenTheSameWayRoundWithItsMiddleStraightAhead() {
        fun at(u: Float, v: Float) = L.skyDirection(u, v)
        at(0.5f, 0.5f).let { near(0f, it.x); near(0f, it.y); near(-1f, it.z) }      // the middle: straight ahead
        at(0.75f, 0.5f).let { near(1f, it.x); near(0f, it.z) }                      // right in the picture: to the player's right
        at(0.25f, 0.5f).let { near(-1f, it.x) }
        at(0f, 0.5f).let { near(1f, it.z) }; at(1f, 0.5f).let { near(1f, it.z) }    // both edges: behind the player
        near(1f, at(0.3f, 0f).y); near(-1f, at(0.3f, 1f).y)                         // top row up, bottom row down
        assertTrue(at(0.5f, 0.4f).y > 0f)
    }

    @Test fun unusableBoundsGiveNoFit() {
        val p = place("sofa")
        assertNull(M.holder(PotVector(0f, 0f, 0f), PotVector(1f, 0f, 1f), p))
        assertNull(M.holder(PotVector(0f, 0f, 0f), PotVector(Float.NaN, 1f, 1f), p))
        assertNull(M.holder(PotVector(0f, 0f, 0f), PotVector(Float.POSITIVE_INFINITY, 1f, 1f), p))
        assertNotNull(M.holder(PotVector(0f, 0f, 0f), PotVector(1f, 1f, 1f), p))
    }

    @Test fun theManifestIsStrictAndAnUnknownVersionListsNothing() {
        val sha = "a".repeat(64)
        val m = M.manifest("# note\nversion=1\nsofa.glb=$sha,1234\npot_blue_1.glb=$sha,7\nstone_patch.png=$sha,9\nChair.glb=$sha,5\ntable.glb=$sha,0\nfence.glb=xyz,5\n../x.glb=$sha,5\n")
        assertEquals(setOf("sofa.glb", "pot_blue_1.glb", "stone_patch.png"), m.keys)
        assertEquals(CourtyardModels.Packaged("sofa.glb", sha, 1234), m["sofa.glb"]); assertEquals("courtyard_sofa", m.getValue("sofa.glb").id)
        assertTrue(M.manifest("version=2\nsofa.glb=$sha,1234\n").isEmpty()); assertTrue(M.manifest("sofa.glb=$sha,1234\n").isEmpty()); assertTrue(M.manifest("").isEmpty())
        assertTrue(M.isPot("pot_1.glb")); assertTrue(!M.isPot("pot_.glb")); assertTrue(!M.isPot("pot_A.glb"))
    }

    @Test fun aWallModelsMainFaceIsOnTheWallLineAndItsStepOrPillarsStandOutInFront() {
        val house = M.places.first { it.piece == "house_wall" }
        val h = M.holder(houseBox.first, houseBox.second, house)!!
        // Under the place's point and yaw, a model point z lands at offset.z + z * scale.z: the face at 0, the doorstep in front.
        assertEquals("wall face on the line", 0f, h.offset.z + (N.HOUSE_D / 2 - N.HOUSE_FACE_TO_FRONT) * h.scale.z, 1e-3f)
        assertEquals("doorstep in front", L.HOUSE_STEP_OUT, h.offset.z + N.HOUSE_D / 2 * h.scale.z, 1e-3f)
        val side = M.places.first { it.piece == "side_wall_left" }
        val s = M.holder(sideBox.first, sideBox.second, side)!!
        assertEquals("stone face on the line", 0f, s.offset.z + (N.SIDE_D / 2 - N.SIDE_FACE_TO_FRONT) * s.scale.z, 1e-3f)
        assertEquals("pillars stand out", L.SIDE_PILLAR_OUT, s.offset.z + N.SIDE_D / 2 * s.scale.z, 1e-3f)
        // Without an inset the front-most point is on the line.
        val plain = M.holder(sideBox.first, sideBox.second, side.copy(faceInset = 0f))!!
        assertEquals(0f, plain.offset.z + N.SIDE_D / 2 * plain.scale.z, 1e-4f)
        // The house wall is as wide as the outer faces of the two side walls: the corners are closed.
        near(L.HOUSE_WIDTH / 2, L.SIDE_X + L.SIDE_SCALE * N.SIDE_D / 2)
    }

    @Test fun theRocksLieClearOfEverythingAndTheTuftsStandInsideTheYard() {
        assertTrue(M.rocks(listOf("sofa.glb", "rocky.glb")).isEmpty())
        val rocks = M.rocks(listOf("rock_b.glb", "rock_a.glb"))
        assertEquals(4, rocks.size)
        val half = M.ROCK_WIDTH / 2
        val pots = M.pots(listOf("pot_a.glb"))
        for (r in rocks) {
            for (o in L.furniture + L.structures + L.magicTreeSolid)
                assertTrue("${r.piece} meets ${o.name}", !(r.x + half > o.minX && r.x - half < o.maxX && r.z + half > o.minZ && r.z - half < o.maxZ))
            for (p in pots) assertTrue("${r.piece} meets ${p.piece}", kotlin.math.abs(r.x - p.x) >= half + M.POT_WIDTH / 2 || kotlin.math.abs(r.z - p.z) >= half + M.POT_WIDTH / 2)
            assertTrue(kotlin.math.hypot(r.x - L.PATCH_X, r.z - L.PATCH_Z) > L.PATCH_RADIUS + half)
        }
        assertEquals("eight posts, five along each wall side, the sofa's two back feet, the table's foot, eight on the stone patch's rim", 29, M.tuftSpots.size)
        for ((x, z) in M.tuftSpots) assertTrue("$x,$z", kotlin.math.abs(x) <= L.HALF_WIDTH + 0.01f && z >= L.FENCE_Z - 0.01f && z <= L.HOUSE_Z + 0.01f)
    }

    @Test fun theStonePatchHasAnIrregularGrassyEdgeAndStaysWhereItWas() {
        val pi = Math.PI.toFloat()
        val edge = (0 until 720).map { L.patchEdge(it * 2 * pi / 720) }
        // Never beyond the old circle, never much inside it: still about 2.4 m across, centred where it was.
        assertTrue(edge.all { it in 0.78f..0.95f })
        assertEquals(0.90f, edge.average().toFloat(), 0.02f)
        // Not a circle: it waves by more than 10 cm, and at each of the four gaps (a rim stone missing) it dips in.
        assertTrue(L.PATCH_RADIUS * (edge.max() - edge.min()) > 0.10f)
        assertEquals(4, L.PATCH_GAPS.size)
        for (gap in L.PATCH_GAPS) assertTrue("gap at $gap", L.patchEdge(gap) < L.patchEdge(gap + 0.35f) - 0.04f && L.patchEdge(gap) < L.patchEdge(gap - 0.35f) - 0.04f)
        // Closed and smooth: no step between neighbouring points.
        for (i in edge.indices) assertTrue(kotlin.math.abs(edge[i] - edge[(i + 1) % edge.size]) < 0.02f)
        // Grass grows over the rim: a clump in each gap and four more, each on the edge itself, clear of the furniture.
        assertEquals(8, L.patchRimTufts.size)
        for ((x, z) in L.patchRimTufts) {
            val a = kotlin.math.atan2(z - L.PATCH_Z, x - L.PATCH_X)
            assertEquals(L.PATCH_RADIUS * L.patchEdge(a), kotlin.math.hypot(x - L.PATCH_X, z - L.PATCH_Z), 1e-3f)
            assertTrue(M.tuftSpots.any { it.first == x && it.second == z })
            for (f in L.furniture) assertTrue("rim grass under ${f.name}", !(x > f.minX && x < f.maxX && z > f.minZ && z < f.maxZ))
        }
        // The round coffee table still stands wholly on the stones: every point of its rim is inside the edge.
        val t = L.furniture.first { it.name == "coffee_table" }
        val cx = (t.minX + t.maxX) / 2; val cz = (t.minZ + t.maxZ) / 2; val radius = (t.maxX - t.minX) / 2
        for (k in 0 until 32) {
            val x = cx + radius * kotlin.math.cos(k * pi / 16); val z = cz + radius * kotlin.math.sin(k * pi / 16)
            val a = kotlin.math.atan2(z - L.PATCH_Z, x - L.PATCH_X)
            assertTrue("table rim point $x,$z", kotlin.math.hypot(x - L.PATCH_X, z - L.PATCH_Z) <= L.PATCH_RADIUS * L.patchEdge(a))
        }
    }

    @Test fun aContactShadowLiesOnTheTableTopUnderAnItemOrOnTheGround() {
        // On a table top: the top's height. The item's own underside (a pot a little sunk or raised) does not matter.
        for (under in listOf(L.COFFEE_TOP_HEIGHT - 0.03f, L.COFFEE_TOP_HEIGHT, L.COFFEE_TOP_HEIGHT + 0.2f))
            assertEquals(L.COFFEE_TOP_HEIGHT, L.shadowSurface(L.coffeeTable.x + 0.1f, L.coffeeTable.z - 0.1f, under), 0f)
        assertEquals(L.TABLE_HEIGHT, L.shadowSurface(L.TABLE_X, L.TABLE_Z, L.TABLE_HEIGHT + 0.01f), 0f)
        // Beside a table, or on the ground under its top: the ground.
        assertEquals(0f, L.shadowSurface(L.TABLE_X + L.TABLE_RADIUS + 0.05f, L.TABLE_Z, L.TABLE_HEIGHT), 0f)
        assertEquals(0f, L.shadowSurface(L.TABLE_X, L.TABLE_Z, 0f), 0f)
        assertEquals(0f, L.shadowSurface(0f, -2f, 0.02f), 0f)
        assertTrue(L.COFFEE_TOP_HEIGHT > 0.2f && L.TABLE_HEIGHT > L.COFFEE_TOP_HEIGHT)
    }
}
