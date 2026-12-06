package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.data.repository.FileWallAnchorRepository
import com.ivory.magicgardenspatial.data.repository.RewardTableCodec
import com.ivory.magicgardenspatial.data.repository.WallAnchorCodec
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.ivy.IvyWall
import com.ivory.magicgardenspatial.domain.ivy.IvyWallPose
import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.onboarding.RewardItem
import com.ivory.magicgardenspatial.domain.onboarding.RewardNotice
import com.ivory.magicgardenspatial.domain.progression.PlantReward
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.domain.progression.RewardRegistry
import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.ivory.magicgardenspatial.domain.surface.SurfaceOrientation
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.InventoryCard
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.ivory.magicgardenspatial.ui.inventory.InventoryPresentation
import com.ivory.magicgardenspatial.ui.reward.RewardCopy
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs
import kotlin.math.sqrt

/** v1.1 wall decorations and the Moonbell Lantern: pure rules. */
class WallDecorTest {
    @get:Rule val temp = TemporaryFolder()
    private val head = SurfacePoint(0f, 1.6f, 0f)
    private val ahead = SurfacePoint(0f, 0f, -1f)

    /** A wall 3 m wide and 2.5 m high in its own frame (the plane z = 0, its front towards +z), placed by [pose]. */
    private fun wall(id: String, pose: IvyWallPose, label: String = "WALL", orientation: SurfaceOrientation = SurfaceOrientation.Vertical,
        width: Float = 3f, height: Float = 2.5f) = IvyWall(id, DetectedSurface(id,
        listOf(SurfacePoint(-width / 2, 0f, 0f), SurfacePoint(width / 2, 0f, 0f), SurfacePoint(width / 2, height, 0f), SurfacePoint(-width / 2, height, 0f)),
        listOf(0, 1, 2, 0, 2, 3), orientation, label), pose)
    private fun yaw(deg: Float) = Math.toRadians(deg.toDouble()).let { PotRotation(0f, kotlin.math.sin(it / 2).toFloat(), 0f, kotlin.math.cos(it / 2).toFloat()) }
    private val front = wall("front", IvyWallPose(SurfacePoint(0f, 0f, -2f)))
    private fun face(w: IvyWall = front) = WallMount.face(w, head)!!
    private fun front(q: PotRotation): SurfacePoint { // where the item's +z points
        val x = 2f * (q.x * q.z + q.w * q.y); val y = 2f * (q.y * q.z - q.w * q.x); val z = 1f - 2f * (q.x * q.x + q.y * q.y)
        return SurfacePoint(x, y, z)
    }

    // ---- What is a mount

    @Test fun onlyADetectedWallIsAMount() {
        assertNotNull(WallMount.face(front, head))
        assertNotNull(WallMount.face(wall("unlabelled", IvyWallPose(SurfacePoint(0f, 0f, -2f)), label = "UNKNOWN"), head))
        for (label in listOf("DOOR", "WINDOW", "FLOOR", "TABLE", "CEILING"))
            assertNull(label, WallMount.face(wall(label, IvyWallPose(SurfacePoint(0f, 0f, -2f)), label = label), head))
        // A level plane is never a mount, whatever it is called.
        val q = PotRotation(-0.70710677f, 0f, 0f, 0.70710677f) // the wall laid flat
        assertNull(WallMount.face(wall("flat", IvyWallPose(SurfacePoint(0f, 0f, -2f), q), orientation = SurfaceOrientation.Up), head))
        assertNull(WallMount.face(wall("flat-wall", IvyWallPose(SurfacePoint(0f, 0f, -2f), q)), head))
        assertTrue(DecorType.MoonbellLantern.wall); assertTrue(SpatialObjectType.MOONBELL_LANTERN.wallMounted)
        assertFalse(DecorType.MushroomCluster.wall); assertFalse(DecorType.GrassPatch.wall)
        assertEquals(listOf(SpatialObjectType.MOONBELL_LANTERN), SpatialObjectType.entries.filter { it.wallMounted })
    }

    @Test fun theFrozenWallFacesThePlayerAndIsACopy() {
        val f = face()
        assertEquals(0f, f.normal.x, 1e-5f); assertEquals(0f, f.normal.y, 0f); assertEquals(1f, f.normal.z, 1e-5f)
        assertEquals(-2f, f.vertices.first().z, 1e-5f)
        // Seen from behind, the same wall faces the other way.
        val behind = WallMount.face(front, SurfacePoint(0f, 1.6f, -4f))!!
        assertEquals(-1f, behind.normal.z, 1e-5f)
        // A wall that leans a little still gives a level normal: the item is upright.
        val leaning = WallMount.face(wall("lean", IvyWallPose(SurfacePoint(0f, 0f, -2f), PotRotation(0.0436f, 0f, 0f, 0.99905f))), head)!!
        assertEquals(0f, leaning.normal.y, 0f); assertEquals(1f, leaning.normal.length(), 1e-4f)
    }

    // ---- Pose: flush, upright, facing out

    @Test fun anItemIsFlushUprightAndFacesOutOfTheWall() {
        for (deg in listOf(0f, 90f, -90f, 37f, 180f)) {
            val q = yaw(deg)
            val origin = IvyWallPose(SurfacePoint(0f, 0f, 0f), q).toStage(SurfacePoint(0f, 0f, -2f))
            val w = wall("w$deg", IvyWallPose(origin, q))
            val f = WallMount.face(w, SurfacePoint(0f, 1.6f, 0f))!!
            val on = f.vertices[0] + (f.vertices[2] - f.vertices[0]) * 0.5f
            val pose = WallMount.pose(f, on + f.normal * 0.4f) // a point in the room is taken onto the wall
            val p = SurfacePoint(pose.position.x, pose.position.y, pose.position.z)
            assertEquals("flush", WallMount.LIFT_M, WallMount.distance(f, p), 1e-4f)
            assertEquals("upright", 0f, WallMount.tilt(pose.rotation), 1e-5f)
            val out = front(pose.rotation)
            assertEquals(f.normal.x, out.x, 1e-4f); assertEquals(0f, out.y, 1e-5f); assertEquals(f.normal.z, out.z, 1e-4f)
            assertEquals(PotVector(1f, 1f, 1f), pose.scale)
        }
    }

    // ---- Sliding

    @Test fun aDragSlidesAlongTheWallAndNeverLeavesIt() {
        val f = face()
        val start = SurfacePoint(0f, 1.5f, -2f)
        // Towards the player and sideways: only the sideways part counts.
        val a = WallMount.slide(f, start, SurfacePoint(0.30f, 0.10f, 0.80f))
        assertEquals(0.30f, a.x, 1e-4f); assertEquals(1.60f, a.y, 1e-4f); assertEquals(-2f + WallMount.LIFT_M, a.z, 1e-4f)
        // Past the side edge: the vertical part alone still moves it; it stays on the wall.
        val b = WallMount.slide(f, SurfacePoint(1.45f, 1.5f, -2f), SurfacePoint(0.30f, 0.20f, 0f))
        assertEquals(1.45f, b.x, 1e-4f); assertEquals(1.70f, b.y, 1e-4f); assertTrue(WallMount.on(f, b))
        // Down through the floor edge and off the corner: it does not move.
        val c = WallMount.slide(f, SurfacePoint(1.45f, 0.05f, -2f), SurfacePoint(0.30f, -0.30f, 0f))
        assertEquals(1.45f, c.x, 1e-4f); assertEquals(0.05f, c.y, 1e-4f)
        // A report that is not a number moves nothing.
        val d = WallMount.slide(f, start, SurfacePoint(Float.NaN, 0f, 0f))
        assertEquals(0f, d.x, 1e-5f); assertEquals(1.5f, d.y, 1e-5f)
        // Many steps: always on the wall, always flush.
        var p = start
        val steps = listOf(SurfacePoint(0.4f, 0.3f, 0.2f), SurfacePoint(0.9f, -0.2f, -0.5f), SurfacePoint(0.6f, 0.9f, 0f), SurfacePoint(-3f, 0f, 0f), SurfacePoint(0f, -5f, 1f))
        for (s in steps) { p = WallMount.slide(f, p, s); assertTrue(WallMount.on(f, p)); assertEquals(WallMount.LIFT_M, WallMount.distance(f, p), 1e-4f) }
    }

    @Test fun theFrozenWallIgnoresLaterWallUpdates() {
        val frozen = face()
        // The headset re-estimates the wall 0.10 m further away and 1.4 degrees turned (QA round 2 numbers).
        val moved = wall("front", IvyWallPose(SurfacePoint(0f, 0f, -2.10f), yaw(1.4f)))
        assertNotEquals(frozen, WallMount.face(moved, head))
        val p = WallMount.slide(frozen, SurfacePoint(0f, 1.5f, -2f), SurfacePoint(0.2f, 0f, 0f))
        assertEquals(-2f + WallMount.LIFT_M, p.z, 1e-4f) // still on the wall as it was when the drag started
    }

    @Test fun anItemBelongsToTheWallItHangsOn() {
        val side = wall("side", IvyWallPose(SurfacePoint(1.5f, 0f, -0.5f), yaw(-90f)))
        val faces = listOf(face(), WallMount.face(side, head)!!)
        assertEquals("front", WallMount.seat(faces, SurfacePoint(0.2f, 1.4f, -1.95f))?.id)
        assertEquals("side", WallMount.seat(faces, SurfacePoint(1.45f, 1.4f, -0.5f))?.id)
        assertNull("in the middle of the room", WallMount.seat(faces, SurfacePoint(0f, 1.4f, -1f)))
        assertNull("beside the wall", WallMount.seat(faces, SurfacePoint(-2.5f, 1.4f, -2f)))
        assertNull(WallMount.seat(emptyList(), SurfacePoint(0f, 1.4f, -2f)))
    }

    // ---- First placement

    @Test fun aNewItemHangsOnTheNearestWallInFrontAtAboutEyeHeight() {
        val far = wall("far", IvyWallPose(SurfacePoint(0f, 0f, -4f)))
        val behind = wall("behind", IvyWallPose(SurfacePoint(0f, 0f, 1f), yaw(180f)))
        val faces = listOf(far, front, behind).map { WallMount.face(it, head)!! }
        val spot = WallMount.spot(faces, head, ahead)!!
        assertEquals("front", spot.face.id)
        assertEquals(0f, spot.point.x, 1e-4f); assertEquals(1.6f - WallMount.EYE_DROP_M, spot.point.y, 1e-4f); assertEquals(-2f, spot.point.z, 1e-4f)
        // Looking a little down or up changes nothing: the height comes from the eyes.
        assertEquals(spot.point, WallMount.spot(faces, head, SurfacePoint(0f, -0.5f, -1f))!!.point)
        // Turned around, the wall behind is the one in front.
        assertEquals("behind", WallMount.spot(faces, head, SurfacePoint(0f, 0f, 1f))!!.face.id)
        // A wall a little to the side is found by the fan of directions.
        val right = wall("right", IvyWallPose(SurfacePoint(2f, 0f, -1.2f)), width = 1f)
        assertEquals("right", WallMount.spot(listOf(WallMount.face(right, head)!!), head, ahead)!!.face.id)
    }

    @Test fun noWallInFrontGivesNoPlace() {
        assertNull(WallMount.spot(emptyList(), head, ahead))
        val behind = WallMount.face(wall("behind", IvyWallPose(SurfacePoint(0f, 0f, 1f), yaw(180f))), head)!!
        assertNull(WallMount.spot(listOf(behind), head, ahead))
        val tooFar = WallMount.face(wall("far", IvyWallPose(SurfacePoint(0f, 0f, -9f))), head)!!
        assertNull(WallMount.spot(listOf(tooFar), head, ahead))
        assertNull(WallMount.spot(listOf(face()), SurfacePoint(Float.NaN, 1.6f, 0f), ahead))
        assertEquals("Face a wall to hang this.", InventoryCopy.NO_WALL)
    }

    @Test fun aLowWallAndTakenPlacesAreRespected() {
        val low = WallMount.face(wall("low", IvyWallPose(SurfacePoint(0f, 0f, -2f)), height = 1.2f), head)!!
        val onLow = WallMount.spot(listOf(low), head, ahead)!!
        assertEquals(1.2f - WallMount.EDGE_M, onLow.point.y, 1e-4f)
        val f = face()
        val first = WallMount.spot(listOf(f), head, ahead)!!.point
        val second = WallMount.spot(listOf(f), head, ahead, listOf(first))!!.point
        assertTrue((second - first).length() >= WallMount.MIN_GAP_M - 1e-3f); assertEquals(first.y, second.y, 1e-4f)
        val third = WallMount.spot(listOf(f), head, ahead, listOf(first, second))!!.point
        assertTrue((third - first).length() >= WallMount.MIN_GAP_M - 1e-3f && (third - second).length() >= WallMount.MIN_GAP_M - 1e-3f)
    }

    // ---- World anchor references (a new, separate file)

    private fun id(n: Int) = "00000000-0000-4000-8000-%012d".format(n)
    private fun record(n: Int) = WallAnchorRecord(id(n), id(100 + n), PotVector(0.1f * n, -0.25f, 0.002f), yaw(30f * n))

    @Test fun anchorReferencesRoundTripAndAreStrict() {
        val records = listOf(record(1), record(2))
        val bytes = WallAnchorCodec.encode(records)
        assertEquals(records, WallAnchorCodec.decode(bytes))
        assertEquals(emptyList<WallAnchorRecord>(), WallAnchorCodec.decode(WallAnchorCodec.encode(emptyList())))
        val text = String(bytes, Charsets.UTF_8)
        for (bad in listOf(text.replace("wall-anchors-v1", "wall-anchors-v2"), text.replace("count=2", "count=1"), text.dropLast(2) + "0\n",
            text.replace(id(101), "not-a-uuid"), text + "extra\n", "")) assertThrows(Exception::class.java) { WallAnchorCodec.decode(bad.toByteArray()) }
        assertThrows(Exception::class.java) { WallAnchorCodec.encode(listOf(record(1), record(1))) }
        assertThrows(Exception::class.java) { WallAnchorCodec.encode(listOf(record(1).copy(position = PotVector(Float.NaN, 0f, 0f)))) }
        assertThrows(Exception::class.java) { WallAnchorCodec.encode(listOf(record(1).copy(rotation = PotRotation(0f, 0f, 0f, 2f)))) }
    }

    @Test fun theAnchorStoreSavesForgetsAndNeverOverwritesAnUnreadableFile() {
        val file = File(temp.newFolder(), FileWallAnchorRepository.NAME)
        assertEquals("wall-decor-anchors-v1.properties", FileWallAnchorRepository.NAME)
        val store = WallAnchorStore(FileWallAnchorRepository(file))
        assertTrue(store.load().isEmpty()); assertFalse(file.exists())
        assertTrue(store.put(record(1))); assertTrue(store.put(record(2))); assertTrue(store.put(record(1).copy(anchorId = id(300))))
        assertEquals(listOf(id(300), id(102)), WallAnchorStore(FileWallAnchorRepository(file)).load().map { it.anchorId })
        assertTrue(store.remove(id(1))); assertTrue(store.remove(id(9)))
        assertEquals(listOf(id(2)), WallAnchorStore(FileWallAnchorRepository(file)).load().map { it.decorId })
        // Damaged: kept byte for byte, nothing stored, the items use their saved poses.
        file.writeText("damaged")
        val blocked = WallAnchorStore(FileWallAnchorRepository(file))
        assertTrue(blocked.load().isEmpty()); assertNotNull(blocked.blocked)
        assertFalse(blocked.put(record(3))); assertEquals("damaged", file.readText())
        // A read-only profile stores nothing either.
        val other = File(temp.newFolder(), FileWallAnchorRepository.NAME)
        assertFalse(WallAnchorStore(FileWallAnchorRepository(other), readOnly = true).put(record(1))); assertFalse(other.exists())
    }

    // ---- Reward and Inventory

    private fun json() = listOf(File("src/main/assets/config/magic-tree-rewards.json"), File("app/src/main/assets/config/magic-tree-rewards.json"))
        .first { it.isFile }.readText()

    @Test fun theLastStageGrantsOneMoonbellLantern() {
        val c = RewardTableCodec().decode(json())
        val last = c.stages.last()
        assertEquals("gift_moonbell_lantern_4", last.id); assertEquals(5, last.requiredEnergy)
        assertEquals(listOf(PlantReward.GrantSeeds(PlantTypes.MoonbellLantern, 1)), last.rewards)
        val first = c.stages.first { it.id == "gift_moonbell_lantern" }; assertEquals(4, first.requiredEnergy)
        assertEquals(listOf(PlantReward.UnlockPlant(PlantTypes.MoonbellLantern), PlantReward.GrantSeeds(PlantTypes.MoonbellLantern, 1)), first.rewards)
        assertTrue(PlantTypes.MoonbellLantern in RewardRegistry.plants)
        // The stages before it are exactly as they were.
        assertEquals(listOf("unlock_pomodoro", "unlock_magic_ivy", "gift_mushroom_cluster", "ivy_capacity_plus_one"), c.stages.take(4).map { it.id })
        val o = ProductivityRewards(c)
        var n = 0
        while (!o.state.value.completed) {
            val stage = o.state.value.currentStage!!
            repeat(stage.requiredEnergy - o.state.value.bottle!!.energy) { assertTrue(o.accept(ProductivityRewardEvent.TaskCompleted("t-${n++}"))) }
            assertTrue(o.claimReward(stage.id) is com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted)
        }
        assertEquals(4, o.state.value.seedQuantities[PlantTypes.MoonbellLantern])
        assertEquals(2, o.state.value.seedQuantities[PlantTypes.MushroomCluster]); assertEquals(6, o.state.value.ivyCapacity)
        // The claim adds no grass: the meadow stages were complete before it.
        assertEquals(GrassPatches.granted(true, 4), GrassPatches.granted(true, 5))
    }

    @Test fun theClaimShowsOnePopupAndARedDotAndTheSlotHangsTheLantern() {
        val rewards = listOf(PlantReward.UnlockPlant(PlantTypes.MoonbellLantern), PlantReward.GrantSeeds(PlantTypes.MoonbellLantern, 1))
        assertEquals(RewardItem.MoonbellLantern to 1, RewardNotice.item(rewards))
        val notice = RewardNotice(1, "gift_moonbell_lantern", RewardItem.MoonbellLantern, 1)
        assertNull("Nothing is withheld from the scene", notice.plant)
        assertEquals(setOf(DecorType.MoonbellLantern), notice.decor)
        assertEquals("Moonbell Lantern", RewardCopy.name(notice)); assertTrue(RewardCopy.name(notice).length <= RewardCopy.MAX_NAME)
        assertTrue(RewardCopy.line(notice).length <= RewardCopy.MAX_LINE); assertNull(RewardCopy.bonus(notice))
        assertEquals("Moonbell Lantern", InventoryCopy.name(DecorType.MoonbellLantern))
        val card = InventoryCard.Item(DecorType.MoonbellLantern, seeds = 1, placed = 0, canPlace = true, canTakeBack = false)
        assertEquals(RewardItem.MoonbellLantern, InventoryPresentation.item(card))
        assertTrue(InventoryPresentation.isNew(card, setOf(RewardItem.MoonbellLantern)))
        assertTrue(InventoryPresentation.isNew(card, emptySet(), setOf(DecorType.MoonbellLantern)))
        // Rules shared with the other items: one seed, one placed, then none left.
        val seeds = mapOf(PlantTypes.MoonbellLantern to 1)
        assertTrue(DecorRules.canPlace(seeds, emptyList(), DecorType.MoonbellLantern))
        val placed = listOf(DecorRecord(id(1), DecorType.MoonbellLantern, 1, WallMount.pose(face(), SurfacePoint(0f, 1.5f, -2f))))
        assertFalse(DecorRules.canPlace(seeds, placed, DecorType.MoonbellLantern)); assertEquals(0, DecorRules.available(seeds, placed, DecorType.MoonbellLantern))
        assertEquals(DecorType.MoonbellLantern, DecorType.of("moonbell_lantern")); assertEquals(DecorType.MoonbellLantern, DecorType.of(SpatialObjectType.MOONBELL_LANTERN))
        // The selected lantern shows the Take back button like any item (the host gives it no rotate bar).
        assertTrue(InventoryPresentation.toolsShown(false, DecorMode.Selected(DecorType.MoonbellLantern, id(1))))
    }
}
