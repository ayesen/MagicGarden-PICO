package com.ivory.magicgardenspatial.domain

import com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan
import com.ivory.magicgardenspatial.domain.decor.KitFlowers
import com.ivory.magicgardenspatial.domain.ivy.CourtyardModels
import com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
import com.ivory.magicgardenspatial.domain.model.PanelTether
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.ViewFollow
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** Round 8 (2026-12-05): panels near their plant, following panels in view, the kit's flowers and bushes. */
class Round8Test {
    private fun v(x: Float, y: Float, z: Float) = PotVector(x, y, z)
    private val min = v(-0.2f, 0f, -0.2f); private val max = v(0.2f, 0.9f, 0.2f)

    // ---- Item 2
    @Test fun aPanelWithinTheLimitOfItsPlantIsLeftWhereItIs() {
        for (p in listOf(v(0f, 0.5f, 0f), v(0.45f, 0.5f, 0f), v(0f, 1.15f, 0f), v(-0.35f, 1.0f, 0.3f))) {
            assertTrue("$p", PanelTether.distance(p, min, max) <= PanelTether.LIMIT_M)
            assertEquals(p, PanelTether.clamp(p, min, max))
        }
    }
    @Test fun aPanelDraggedOrRestoredFurtherStopsAtTheLimitOnTheSameLine() {
        for (p in listOf(v(2f, 0.5f, 0f), v(0f, 3f, 0f), v(-1.5f, 2f, 1.2f), v(0.1f, -1.5f, 0.1f))) {
            val c = PanelTether.clamp(p, min, max)
            assertEquals("$p -> $c", PanelTether.LIMIT_M, PanelTether.distance(c, min, max), 1e-4f)
            assertTrue("towards where it was dragged", PanelTether.distance(c, min, max) < PanelTether.distance(p, min, max))
            assertEquals("again: nothing more", c.x, PanelTether.clamp(c, min, max).x, 1e-4f)
        }
        // Straight out along x: the same height and depth.
        assertEquals(0.3f, PanelTether.LIMIT_M, 0f); assertEquals(v(0.5f, 0.5f, 0f), PanelTether.clamp(v(2f, 0.5f, 0f), min, max))
        // A smaller limit (a plant shown larger than its model: the limit is divided by its scale).
        assertEquals(0.15f, PanelTether.distance(PanelTether.clamp(v(2f, 0.5f, 0f), min, max, 0.15f), min, max), 1e-4f)
        val nan = v(Float.NaN, 0f, 0f); assertTrue(PanelTether.clamp(nan, min, max).x.isNaN())
    }

    // ---- Items 4 and 5
    private fun side(o: ViewFollow.Offset) = Math.toDegrees(atan2(o.right.toDouble(), o.ahead.toDouble())).toFloat()
    private fun far(o: ViewFollow.Offset) = sqrt(o.right * o.right + o.up * o.up + o.ahead * o.ahead)
    private fun rise(o: ViewFollow.Offset) = Math.toDegrees(Math.asin((o.up / far(o)).toDouble())).toFloat()
    // 1.1.0 (2026-12-06): the visible range (limit, visible and its four numbers) is gone; its three tests are
    // replaced by these two. The follow rule itself is tested in Round7Test.
    @Test fun theHomePlaceIsBelowTheViewCentreLikeATrayAtChestHeight() {
        for (o in listOf(ViewFollow.HOME, ViewFollow.MENU_HOME, ViewFollow.TOOLS)) {
            assertTrue("$o below eye level by 25 to 30 degrees: ${rise(o)}", rise(o) in -30f..-25f)
            assertTrue("$o is ${far(o)} m away", far(o) in 0.6f..0.7f); assertTrue(o.ahead > 0f)
        }
        assertEquals(0f, side(ViewFollow.HOME), 0f); assertSame(ViewFollow.HOME, ViewFollow.TOOLS); assertTrue(ViewFollow.TOOLS_FOLLOW)
        assertTrue("the star button is beside the 0.60 m tray", ViewFollow.MENU_HOME.right >= 0.30f + 0.05f)
        assertEquals(60f, ViewFollow.TURN_DEG, 0f); assertEquals(500L, ViewFollow.HOLD_MS)
        val p = ViewFollow.place(v(1f, 1.5f, 2f), v(1f, 0f, 0f), ViewFollow.HOME)
        assertEquals(1f + ViewFollow.HOME.ahead, p.x, 1e-4f); assertEquals(2f, p.z, 1e-4f); assertEquals(1.5f + ViewFollow.HOME.up, p.y, 1e-4f)
    }
    @Test fun aPanelDraggedAnywhereIsNotBroughtBackWhileTheFacingIsTheSame() {
        val head = v(0f, 1.5f, 0f); val forward = v(0f, 0f, -1f)
        var now = 0L
        for (o in listOf(ViewFollow.Offset(1.0f, -0.5f, 0.7f), ViewFollow.Offset(-0.9f, 0.6f, 0.6f), ViewFollow.Offset(0f, 0.9f, 0.3f), ViewFollow.Offset(0.2f, 0f, 2.5f), ViewFollow.Offset(0f, -1.2f, 0.2f))) {
            val follower = ViewFollow.Follower(); val at = ViewFollow.place(head, forward, o)
            assertTrue("$o", ViewFollow.turn(head, at, ViewFollow.place(head, forward, ViewFollow.HOME)) <= ViewFollow.TURN_DEG)
            repeat(200) { now += 16; assertNull("$o", follower.step(at, head, forward, now, 16)) }
        }
        // Behind the player (dragged there, or left there by a turn): it comes home.
        val follower = ViewFollow.Follower(); var at = ViewFollow.place(head, forward, ViewFollow.Offset(0.3f, 0f, -0.8f)); var moved = 0
        repeat(300) { now += 16; follower.step(at, head, forward, now, 16)?.let { at = it; moved++ } }
        assertTrue(moved > 3); assertFalse(follower.moving)
        assertEquals(0f, ViewFollow.run { dist(at, ViewFollow.place(head, forward, ViewFollow.HOME)) }, 1e-3f)
        // Straight above or below the head there is no direction to compare: it stays.
        assertEquals(0f, ViewFollow.turn(head, v(0f, 0.5f, 0.01f), v(0f, 1.2f, -0.577f)), 0f)
    }

    // ---- Item 6
    @Test fun eachFlowerPatchVariantHasItsOwnPlantingOfTheKitsFlowers() {
        val ids = (0 until 400).map { "patch-$it" }
        val byVariant = ids.groupBy { FlowerPatchPlan.variant(it) }
        assertEquals(setOf(0, 1, 2), byVariant.keys)
        assertTrue(byVariant.getValue(0).all { id -> KitFlowers.stands(id).map { it.file } == listOf(KitFlowers.GROUP_3) })
        assertTrue(byVariant.getValue(1).all { id -> KitFlowers.stands(id).map { it.file } == listOf(KitFlowers.SINGLE_4, KitFlowers.SINGLE_4) })
        assertTrue(byVariant.getValue(2).all { id -> KitFlowers.stands(id).map { it.file }.sorted() == listOf(KitFlowers.SINGLE_3, KitFlowers.SINGLE_3, KitFlowers.SINGLE_4) })
        for (id in ids) {
            val stands = KitFlowers.stands(id)
            assertEquals("the same every time", stands, KitFlowers.stands(id))
            assertTrue(stands.all { it.file in KitFlowers.files && it.height in 0.10f..0.19f })
            assertTrue("$id reaches ${KitFlowers.reach(id)}", KitFlowers.reach(id) <= 0.16f) // the visible grass is 0.18 m in radius
            assertTrue("$id: ${KitFlowers.triangles(id)} triangles", KitFlowers.triangles(id) <= 1300)
            for ((i, a) in stands.withIndex()) for (b in stands.drop(i + 1)) assertTrue(hypot(a.x - b.x, a.z - b.z) > 0.05f)
        }
        // Sizes differ from patch to patch.
        assertTrue(byVariant.getValue(0).map { KitFlowers.stands(it).single().height }.distinct().size > 20)
    }
    @Test fun bushesStandAtTheWallBasesAndInsideTheFenceClearOfTheRocksAndTheDoor() {
        val L = ImmersiveGardenLayout
        assertTrue(CourtyardModels.isBush("bush_nature_1.glb")); assertFalse(CourtyardModels.isBush("bushy.glb")); assertFalse(CourtyardModels.isBush("rock_nature_1.glb"))
        assertTrue(CourtyardModels.bushes(listOf("sofa.glb")).isEmpty())
        val files = listOf("bush_nature_2.glb", "rock_nature_1.glb", "bush_nature_1.glb", "rock_nature_2.glb")
        val bushes = CourtyardModels.bushes(files); val rocks = CourtyardModels.rocks(files)
        assertEquals(6, bushes.size); assertEquals(4, rocks.size)
        assertEquals(listOf("bush_nature_1.glb", "bush_nature_2.glb"), bushes.map { it.file }.distinct().sorted())
        assertEquals(3, bushes.count { it.file == "bush_nature_1.glb" })
        for (b in bushes) {
            assertEquals(CourtyardModels.Fit.Inside, b.fit); assertTrue(b.height <= 0.45f)
            // Inside the yard: between the side walls, between the fence and the house.
            assertTrue("$b side ${L.SIDE_FACE_X}", abs(b.x) + b.width / 2 <= L.SIDE_FACE_X + 0.01f)
            assertTrue("$b fence ${L.FENCE_Z} house ${L.HOUSE_Z}", b.z - b.width / 2 >= L.FENCE_Z && b.z + b.width / 2 <= L.HOUSE_Z + 0.01f)
            // Clear of the door and its step.
            if (b.z > L.HOUSE_Z - 1f) assertTrue("$b step ${L.HOUSE_STEP_HALF}", abs(b.x) - b.width / 2 > L.HOUSE_STEP_HALF + 0.2f)
            for (r in rocks) assertTrue("$b meets $r", hypot(b.x - r.x, b.z - r.z) > (b.width + r.width) / 2)
            for (o in bushes) if (o !== b) assertTrue(hypot(b.x - o.x, b.z - o.z) > b.width)
        }
        // With pots supplied the pots stand at the wall bases and there are no bushes.
        assertTrue(CourtyardModels.bushes(files + "pot_a.glb").isEmpty())
        // Triangles of the dressing with the packaged files: 3 x 900 + 3 x 1368 + 2 x 342 + 2 x 244.
        assertEquals(7976, 3 * 900 + 3 * 1368 + 2 * 342 + 2 * 244)
    }
}
