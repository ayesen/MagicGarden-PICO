package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.ivory.magicgardenspatial.domain.surface.SurfaceOrientation
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import org.junit.Assert.*
import org.junit.Test

/** v1.1 Magic Meadow: pure size and floor rules. */
class MagicMeadowTest {
    private val t = MagicMeadowTuning
    private fun plane(id: String, y: Float, label: String, half: Float = 3f, cx: Float = 0f, cz: Float = 0f) = DetectedSurface(id,
        listOf(SurfacePoint(cx - half, y, cz - half), SurfacePoint(cx + half, y, cz - half), SurfacePoint(cx + half, y, cz + half), SurfacePoint(cx - half, y, cz + half)),
        listOf(0, 2, 1, 0, 3, 2), SurfaceOrientation.Up, label)
    private val floor = plane("floor", 0f, "FLOOR")
    private val table = plane("table", 0.72f, "TABLE", half = 0.5f, cx = 1f)
    private fun at(x: Float = 0f, y: Float = 0f, z: Float = 0f) = SurfacePoint(x, y, z)
    private fun target(base: SurfacePoint? = at(), supports: List<DetectedSurface> = listOf(floor, table), shown: Boolean = true,
        ready: Boolean = true, dragging: Boolean = false, eye: Float? = 1.5f, steps: Int = 0) =
        MagicMeadowPlan.target(shown, ready, dragging, base, supports, eye, steps)

    @Test fun radiusGrowsOneStepPerClaimedRewardUpToTheLargest() {
        assertEquals(t.RADIUS_MIN_M, MagicMeadowPlan.radius(0), 1e-5f)
        assertEquals(t.RADIUS_MAX_M, MagicMeadowPlan.radius(t.FULL_AT_STEPS), 1e-5f)
        val radii = (0..t.FULL_AT_STEPS).map(MagicMeadowPlan::radius)
        assertEquals(radii, radii.sorted()); assertEquals(radii.size, radii.toSet().size)
        assertEquals(t.RADIUS_MAX_M, MagicMeadowPlan.radius(t.FULL_AT_STEPS + 7), 1e-5f)
        assertEquals(t.RADIUS_MIN_M, MagicMeadowPlan.radius(-1), 1e-5f)
    }

    @Test fun theFirstGiftAndEveryClaimedStageAreOneStepEach() {
        assertEquals(0, MagicMeadowPlan.steps(giftDelivered = false, claimedStages = 0))
        assertEquals(1, MagicMeadowPlan.steps(giftDelivered = true, claimedStages = 0))
        assertEquals(5, MagicMeadowPlan.steps(giftDelivered = true, claimedStages = 4))
        assertEquals(1, MagicMeadowPlan.steps(giftDelivered = true, claimedStages = -2))
        // A new player's first claim already grows the meadow, and the last stage of today's table fills it.
        assertTrue(MagicMeadowPlan.radius(1) > MagicMeadowPlan.radius(0) + 0.07f)
        // Gift, Pomodoro, Magic Ivy, Mushroom Cluster, Ivy +1: the Mushroom claim still grows it, the last one fills it.
        assertTrue(MagicMeadowPlan.radius(MagicMeadowPlan.steps(true, 3)) > MagicMeadowPlan.radius(MagicMeadowPlan.steps(true, 2)) + 0.07f)
        assertTrue(MagicMeadowPlan.radius(MagicMeadowPlan.steps(true, 3)) < t.RADIUS_MAX_M - 0.07f)
        assertEquals(t.RADIUS_MAX_M, MagicMeadowPlan.radius(MagicMeadowPlan.steps(true, 4)), 1e-5f)
    }

    @Test fun aLabelledFloorIsTrustedAtAnyEyeHeightAndAnUnlabelledPlaneNeedsRoomBelowTheEyes() {
        // Seen on the emulator: eyes 0.68 m above the floor (a low camera, a seated player).
        assertEquals(0f, target(eye = 0.68f)!!.centre.y, 1e-5f)
        assertEquals(0f, target(eye = 0.20f)!!.centre.y, 1e-5f)
        val bare = plane("bare", 0f, "UNKNOWN")
        assertEquals(0f, target(supports = listOf(bare), eye = 0.68f)!!.centre.y, 1e-5f)
        assertNull(target(supports = listOf(bare), eye = 0.30f))
        assertEquals("floor_too_close_to_eyes", MagicMeadowPlan.reason(true, true, true, false, at(), listOf(bare), 0.30f))
        assertEquals("shown", MagicMeadowPlan.reason(true, true, true, false, at(), listOf(floor), 0.68f))
        assertEquals("no_floor_plane", MagicMeadowPlan.reason(true, true, true, false, at(), listOf(table), 1.5f))
        assertEquals("tree_not_on_floor", MagicMeadowPlan.reason(true, true, true, false, at(y = 0.72f), listOf(floor, table), 1.5f))
        assertEquals("no_spatial_access", MagicMeadowPlan.reason(true, false, true, false, at(), emptyList(), 1.5f))
    }

    @Test fun theStepsAreEvenFromHalfAMetreToTheLargest() {
        // 70 % of the first build's 0.50-1.15 m (2026-12-05).
        assertEquals(0.35f, t.RADIUS_MIN_M, 1e-5f); assertEquals(0.805f, t.RADIUS_MAX_M, 1e-5f)
        // The longer reward table changes nothing: the meadow is full after five steps, however many stages follow.
        assertEquals(t.RADIUS_MAX_M, MagicMeadowPlan.radius(MagicMeadowPlan.steps(true, 11)), 1e-5f)
        val gaps = (1..t.FULL_AT_STEPS).map { MagicMeadowPlan.radius(it) - MagicMeadowPlan.radius(it - 1) }
        gaps.forEach { assertEquals(gaps[0], it, 1e-4f) }
    }

    @Test fun tuftRingsFollowTheStepsUpToAllOfThem() {
        // Six sizes and five rings: the second claim widens the ground only; every other step adds a ring.
        assertEquals(5, t.RING_OUTER_M.size)
        assertEquals(listOf(1, 2, 2, 3, 4, 5), (0..t.FULL_AT_STEPS).map { MagicMeadowPlan.rings(MagicMeadowPlan.radius(it)) })
        assertEquals(0, MagicMeadowPlan.rings(0.2f))
    }

    @Test fun thePaintedEdgeOfTheGroundQuadIsAtTheRadius() {
        val size = MagicMeadowPlan.groundSize(1.5f)
        assertEquals(1.5f, size / 2 * t.TEXTURE_EDGE_FRACTION, 1e-5f)
    }

    @Test fun meadowLiesOnTheFloorUnderTheTree() {
        val result = target(base = at(0.4f, 0.01f, -1.2f), steps = 2)!!
        assertEquals(SurfacePoint(0.4f, 0f, -1.2f), result.centre)
        assertEquals(MagicMeadowPlan.radius(2), result.radius, 1e-5f)
    }

    @Test fun noFloorNoMeadow() {
        assertNull("no planes (spatial data refused)", target(supports = emptyList()))
        assertNull("only a table", target(base = at(1f, 0.72f, 0f), supports = listOf(table)))
        assertNull("tree beside the detected floor", target(base = at(5f, 0f, 0f)))
        assertNull("only a wall", target(supports = listOf(plane("w", 0f, "WALL"))))
    }

    @Test fun aTreeOnATableOrInTheAirHasNoMeadow() {
        assertNull(target(base = at(1f, 0.72f, 0f)))
        assertNull(target(base = at(0f, 0.6f, 0f)))
        assertNotNull(target(base = at(0f, t.TREE_ON_FLOOR_M - 0.02f, 0f)))
    }

    @Test fun hiddenWhileTheTreeIsHeldMissingOrTheGardenIsNotShown() {
        assertNull(target(dragging = true)); assertNull(target(ready = false)); assertNull(target(shown = false)); assertNull(target(base = null))
        assertNull(target(base = at(Float.NaN)))
    }

    @Test fun anUnlabelledLowPlaneCountsAsFloorButAPlaneNearEyeHeightDoesNot() {
        assertNotNull(target(supports = listOf(plane("p", 0f, "UNKNOWN"))))
        assertNull(target(base = at(0f, 1.0f, 0f), supports = listOf(plane("p", 1.0f, "UNKNOWN")), eye = 1.4f))
        // Without a measured eye height the lowest support plane is taken as the floor.
        assertNotNull(target(supports = listOf(plane("p", 0f, "UNKNOWN")), eye = null))
    }

    @Test fun aRaisedSupportIsNotFloorWhenAFloorIsKnown() {
        val step = plane("step", 0.4f, "UNKNOWN", half = 0.5f, cx = 2f)
        assertNull(target(base = at(2f, 0.4f, 0f), supports = listOf(floor.copy(vertices = floor.vertices.map { it.copy(x = it.x - 4f) }), step)))
    }

    @Test fun aBaseCountsAsMovedBeyondOneCentimetre() {
        assertFalse(MagicMeadowPlan.moved(at(), at(0.004f, 0f, 0.004f)))
        assertTrue(MagicMeadowPlan.moved(at(), at(0.02f)))
    }

    @Test fun previewStepsStayInRangeAndClear() {
        MagicMeadowPreview.clear()
        MagicMeadowPreview.step(1, actual = 1); assertEquals(2, MagicMeadowPreview.steps.value)
        repeat(9) { MagicMeadowPreview.step(1, 1) }; assertEquals(t.FULL_AT_STEPS, MagicMeadowPreview.steps.value)
        repeat(9) { MagicMeadowPreview.step(-1, 1) }; assertEquals(0, MagicMeadowPreview.steps.value)
        MagicMeadowPreview.clear(); assertNull(MagicMeadowPreview.steps.value)
    }

    // v1.1 final (2026-12-06): the meadow's own look. Tall grass near the tree, short at the edge; more flowers
    // near the tree; every flower inside its own ring's band, so it appears with that ring and never outside the meadow.
    @Test fun theMeadowsGrassIsTallNearTheTreeAndItsFlowersStandCloserThere() {
        val look = MagicMeadowLook; val t = MagicMeadowTuning
        assertEquals(t.RING_OUTER_M.size, look.RING_HEIGHT.size)
        assertTrue(look.RING_HEIGHT.toList().zipWithNext().all { (a, b) -> a > b })
        assertTrue("taller than the lawn's tufts near the tree, shorter at the edge", look.RING_HEIGHT.first() >= 1.5f && look.RING_HEIGHT.last() < 1f)
        for (counts in listOf(look.KIT_PER_RING, look.BUILT_PER_RING)) {
            assertEquals(t.RING_OUTER_M.size, counts.size)
            assertTrue(counts.toList().zipWithNext().all { (a, b) -> a > b })
            // Per square metre of its band, each ring has more flowers than the next one out.
            val density = counts.indices.map { i -> val (a, b) = look.band(i); counts[i] / (Math.PI * (b * b - a * a)) }
            assertTrue("$density", density.zipWithNext().all { (a, b) -> a > b })
        }
        assertEquals(look.KIT_PER_RING.sum(), look.kit.size); assertEquals(look.BUILT_PER_RING.sum(), look.built.size)
        for (i in t.RING_OUTER_M.indices) {
            val (inner, outer) = look.band(i)
            assertTrue(inner > 0.15f && outer > inner && outer <= t.RADIUS_MAX_M)
            for (k in look.kit.filter { it.ring == i }) { val d = kotlin.math.hypot(k.x, k.z); assertTrue("$k", d in inner..outer && k.height in 0.08f..0.24f) }
            for (b in look.built.filter { it.ring == i }) { val d = kotlin.math.hypot(b.x, b.z); assertTrue("$b", d in inner..outer && b.height in 0.03f..0.12f && b.petals in 5..6) }
            assertEquals(look.KIT_PER_RING[i], look.kit.count { it.ring == i }); assertEquals(look.BUILT_PER_RING[i], look.built.count { it.ring == i })
        }
        // The flower kinds are mixed and tallest near the tree; the built flowers have many colours.
        assertEquals(com.ivory.magicgardenspatial.domain.decor.KitFlowers.files.toSet(), look.kit.map { it.file }.toSet())
        assertTrue(look.kit.filter { it.ring == 0 }.minOf { it.height } > look.kit.filter { it.ring == 4 }.maxOf { it.height })
        assertTrue(look.RING_COLOURS.flatMap { listOf(it.first, it.second) }.toSet().size >= 5 && look.RING_COLOURS.all { it.first != it.second && it.first in look.COLOURS.indices && it.second in look.COLOURS.indices })
        // A ring shown by the size rule has its flowers inside the painted edge of that size.
        for (step in 0..t.FULL_AT_STEPS) { val radius = MagicMeadowPlan.radius(step); for (i in 0 until MagicMeadowPlan.rings(radius)) assertTrue(look.band(i).second <= radius) }
        assertEquals("the same every time", look.kit, MagicMeadowLook.kit)
    }
}
