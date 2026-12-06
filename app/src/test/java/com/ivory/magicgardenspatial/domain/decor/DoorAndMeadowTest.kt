package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.content.MagicDoor
import com.ivory.magicgardenspatial.data.repository.DecorCodec
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.ui.inventory.DoorHud
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.1 (2026-12-04): the Magic Door and the Meadow (worked-out counts, floor only, saved under their own keys),
 * the irregular grass outline, and where a door's buttons float.
 */
class DoorAndMeadowTest {
    @Test fun theDoorIsOnlyInTheRoomGardenAndTheMeadowItemIsGone() {
        assertEquals(1, DerivedItems.doors(roomGarden = true)); assertEquals(0, DerivedItems.doors(roomGarden = false))
        // 2026-12-04: the "Meadow" item is no longer offered (the Magic Meadow grows round the Magic Tree again). Its
        // type stays readable for a save that holds one, and no count is ever worked out for it.
        assertEquals(DecorType.Meadow, DecorType.of("meadow"))
        assertFalse("no Meadow is worked out", PlantTypes.Meadow in GrassPatches.seeds(emptyMap(), granted = 4, doors = 1))
    }

    @Test fun theCountsAreWorkedOutAndTheLedgerIsNotChanged() {
        val ledger = mapOf(PlantTypes.MushroomCluster to 2)
        val seeds = GrassPatches.seeds(ledger, granted = 4, doors = 1)
        assertEquals(mapOf(PlantTypes.MushroomCluster to 2, PlantTypes.GrassPatch to 4, PlantTypes.MagicDoor to 1), seeds)
        assertEquals("the ledger itself is untouched", mapOf(PlantTypes.MushroomCluster to 2), ledger)
        assertEquals(ledger + (PlantTypes.GrassPatch to 4), GrassPatches.seeds(ledger, 4))
        // A count that came from an old ledger entry by mistake is not kept when nothing is owed.
        assertEquals(ledger, GrassPatches.seeds(ledger + (PlantTypes.MagicDoor to 5), 0, 0))
        // One owned, one placed: nothing left; taken back: one again.
        val placed = listOf(DecorRecord("d", DecorType.MagicDoor, 1, PotTransform(PotVector(0f, 1f, 0f))))
        assertFalse(DecorRules.canPlace(seeds, placed, DecorType.MagicDoor)); assertTrue(DecorRules.canPlace(seeds, emptyList(), DecorType.MagicDoor))
        assertFalse("the Meadow item is not owned by anyone", DecorRules.canPlace(seeds, placed, DecorType.Meadow))
    }

    @Test fun bothAreDecorationsForTheFloorOnlyAndSavedUnderTheirOwnKeys() {
        assertEquals("magic_door", DecorType.MagicDoor.key); assertEquals("meadow", DecorType.Meadow.key)
        for (t in listOf(SpatialObjectType.MAGIC_DOOR, SpatialObjectType.MEADOW)) assertTrue(t.name, t.floorOnly)
        assertTrue(SpatialObjectType.entries.filter { it.floorOnly }.size == 2)
        // The existing keys are what they were (an old save reads the same).
        assertEquals(listOf("mushroom_cluster", "grass_patch", "moonbell_lantern"), DecorType.entries.take(3).map { it.key })
        val snapshot = DecorSnapshot(3, listOf(
            DecorRecord("11111111-2222-4333-8444-555555555555", DecorType.MagicDoor, 1, PotTransform(PotVector(0.5f, 1f, -1.4f))),
            DecorRecord("11111111-2222-4333-8444-666666666666", DecorType.Meadow, 2, PotTransform(PotVector(0f, 0.05f, -1.4f)))))
        assertEquals(snapshot, DecorCodec.decode(DecorCodec.encode(snapshot)))
        val chinese = listOf(java.io.File("src/main/res/values-zh-rCN/strings.xml"), java.io.File("app/src/main/res/values-zh-rCN/strings.xml")).first { it.exists() }.readText()
        assertEquals(1.4f, MagicDoor.HEIGHT, 0f); assertEquals(1.4f, MagicDoor.footprint.max.y - MagicDoor.footprint.min.y, 1e-4f)
        // The floor is still 1 m under the root (the frame of the first, 2 m door): a saved door stands on its floor.
        assertEquals(-1.0f, MagicDoor.footprint.min.y, 0f); assertEquals(0.5f, MagicDoor.WIDTH / MagicDoor.HEIGHT, 1e-4f)
        for (s in listOf(Str.MAGIC_DOOR to "魔法门", Str.MEADOW to "大草坪", Str.DOOR_ENTER to "进入", Str.DOOR_BACK to "回到房间", Str.IMMERSIVE_GARDEN to "沉浸花园",
            Str.ROOM_GARDEN to "房间花园", Str.ENTER_GARDEN to "进入花园", Str.BACK_TO_WORKSPACE to "返回工作区", Str.SETTINGS to "设置"))
            assertTrue(s.first.name, "<string name=\"${s.first.name.lowercase()}\">${s.second}</string>" in chinese)
    }

    private fun plane(id: String, y: Float, label: String, x0: Float, x1: Float, z0: Float, z1: Float) = DetectedSurface(id,
        listOf(SurfacePoint(x0, y, z0), SurfacePoint(x0, y, z1), SurfacePoint(x1, y, z1), SurfacePoint(x1, y, z0)), listOf(0, 1, 2, 0, 2, 3), SurfaceOrientation.Up, label)

    @Test fun aFloorOnlyItemNeverRestsOnATable() {
        val floor = plane("floor", 0f, "FLOOR", -3f, 3f, -4f, 2f)
        // A big table right where a small item would be put first.
        val table = plane("table", 0.74f, "TABLE", -1f, 1f, -1.6f, -0.4f)
        val frame = PlayerFrame(SurfacePoint(0f, 1.6f, 0f))
        val small = PlantFootprint(SurfacePoint(-0.15f, -0.02f, -0.15f), SurfacePoint(0.15f, 0.3f, 0.15f))
        val free = FullPlantPlacement.choose(listOf(floor, table), frame, listOf(PlantRequest("x", small, 0f))).getValue("x")
        assertEquals("an ordinary small item takes the table", "table", free.surfaceId)
        val bound = FullPlantPlacement.choose(listOf(floor, table), frame, listOf(PlantRequest("x", small, 0f, floorOnly = true))).getValue("x")
        assertEquals("floor", bound.surfaceId)
        for (footprint in listOf(MagicDoor.footprint)) {
            val rest = FullPlantPlacement.choose(listOf(floor, table), frame, listOf(PlantRequest("x", footprint, 0f, floorOnly = true))).getValue("x")
            assertEquals("floor", rest.surfaceId); assertEquals(0f, rest.position.y + footprint.min.y, 1e-3f)
        }
        assertEquals(listOf("floor"), FullPlantPlacement.floors(listOf(floor, table)).map { it.id })
        assertTrue("only tables: nowhere", FullPlantPlacement.choose(listOf(table), frame, listOf(PlantRequest("x", small, 0f, floorOnly = true))).isEmpty() ||
            FullPlantPlacement.floors(listOf(table)).isEmpty())
    }

    @Test fun everyGrassOutlineIsItsOwnIrregularClosedShape() {
        val a = GrassOutline.radii("grass-1"); val again = GrassOutline.radii("grass-1"); val b = GrassOutline.radii("grass-2")
        assertEquals(GrassOutline.SEGMENTS, a.size)
        assertArrayEquals("the same patch has the same outline every time", a, again, 0f)
        assertTrue("another patch has another outline", a.indices.any { abs(a[it] - b[it]) > 0.03f })
        for (id in (1..200).map { "decor-$it" }) {
            val r = GrassOutline.radii(id)
            assertTrue(r.all { it in GrassOutline.MIN..GrassOutline.MAX })
            assertEquals("the size stays the nominal one on average", 1f, r.average().toFloat(), 0.02f)
            assertTrue("not a circle: ${r.max() - r.min()}", r.max() - r.min() > 0.10f)
            // Closed and smooth: no jump between neighbours, also across the end.
            assertTrue(r.indices.all { abs(r[it] - r[(it + 1) % r.size]) < 0.15f })
            // Small tufts: the rim turns in and out several times, not just along the broad lobes.
            val turns = r.indices.count { i -> val p = r[(i + r.size - 1) % r.size]; val n = r[(i + 1) % r.size]; (r[i] > p && r[i] > n) || (r[i] < p && r[i] < n) }
            assertTrue("turns=$turns", turns >= 6)
        }
    }

    @Test fun aDoorsButtonsFloatInFrontOfItOnThePlayersSide() {
        val root = PotVector(1f, 1f, -2f)
        val ahead = DoorHud.inFront(root, PotVector(1f, 1.6f, 0f))
        assertEquals(1f, ahead.x, 1e-5f); assertEquals(-2f + DoorHud.FRONT_M, ahead.z, 1e-5f); assertEquals(1f + DoorHud.ABOVE_ROOT_M, ahead.y, 1e-5f)
        val behind = DoorHud.inFront(root, PotVector(1f, 1.6f, -4f))
        assertEquals(-2f - DoorHud.FRONT_M, behind.z, 1e-5f)
        assertEquals("no head known: the door's front", -2f + DoorHud.FRONT_M, DoorHud.inFront(root, null).z, 1e-5f)
        assertTrue("reachable: below 1.5 m for a door standing on the floor", ahead.y < 1.5f)
        val L = com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
        assertEquals(L.DOOR_X, DoorHud.house.x, 0f); assertTrue(DoorHud.house.z < L.HOUSE_Z && DoorHud.house.y < L.DOOR_HEIGHT)
    }

    @Test fun theMagicDoorsButtonsAreJustAboveItsTop() {
        val root = PotVector(1f, 1f, -2f) // A door on the floor: its root is 1 m up, its top 1.4 m.
        val at = DoorHud.aboveTop(root)
        assertEquals(1f, at.x, 0f); assertEquals(-2f, at.z, 0f)
        assertEquals("above the 1.4 m top, not over the arch", 1.4f + DoorHud.ABOVE_TOP_M, at.y, 1e-5f)
        assertTrue(at.y > 1.4f && at.y < 1.6f)
        assertEquals(com.ivory.magicgardenspatial.domain.decor.MagicDoorSize.HEIGHT_M, 1.4f, 0f)
    }

    @Test fun theDoorsLightIsPlacedOnTheMeasuredWindowAndLeafOfEachDoor() {
        val plan = com.ivory.magicgardenspatial.content.MagicDoorLightPlan
        // The item: a 2 m door whose root is 1 m above the floor.
        val item = plan.item(2f, -1f)
        assertEquals("window centre 1.28 m above the floor", 0.278f, item.windowY, 0.01f); assertEquals(0.23f, item.windowRadius, 0.01f)
        // Round 7: the picture behind the window is not shown (it could not be made right on the headset).
        if (plan.WINDOW_DISC) assertTrue("the swirl is inside the leaf's thickness, behind its face", item.swirlZ!! < item.leafZ && item.swirlZ!! > -0.52f)
        else assertNull("no picture behind the Magic Door's window", item.swirlZ)
        assertTrue("the pouring light is in front of the frame", item.pourZ > -0.068f)
        assertEquals(0.49f, item.leafHalfWidth, 0.01f)
        assertTrue(plan.fits(1.523f, 2f, 1.177f)); assertFalse("another model's proportions get no light", plan.fits(1.0f, 2f, 0.24f))
        // The house door: in the centre, within the door area the Ivy planes leave free, no swirl (its window is painted).
        val L = com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
        val house = plan.house(L.HOUSE_WIDTH, L.HOUSE_HEIGHT)
        assertNull(house.swirlZ); assertEquals(0f, house.windowX, 0f)
        assertTrue("leaf ${2 * house.leafHalfWidth} m wide inside the ${L.DOOR_WIDTH} m door", 2 * house.leafHalfWidth <= L.DOOR_WIDTH + 0.001f)
        assertTrue("leaf top ${house.leafSpring + house.leafHalfWidth} within the door height", house.leafSpring + house.leafHalfWidth <= L.DOOR_HEIGHT + 0.05f)
        assertTrue("window on the leaf", house.windowY > house.leafBottom && house.windowY < house.leafSpring + house.leafHalfWidth)
        // The button is in front of the door's frame and of its light at rest, in the centre.
        val button = com.ivory.magicgardenspatial.ui.inventory.DoorHud.house
        assertEquals(L.DOOR_X, button.x, 0f); assertTrue(L.HOUSE_Z - button.z > 0.13f + 0.05f); assertTrue(L.HOUSE_Z - button.z > house.pourZ)
        // The outline runs up the left side, over the round top and down the right side, symmetric.
        val outline = plan.outline(item)
        assertEquals(-item.leafHalfWidth, outline.first().first, 1e-5f); assertEquals(item.leafHalfWidth, outline.last().first, 1e-5f)
        assertEquals(item.leafSpring + item.leafHalfWidth, outline.maxOf { it.second }, 1e-4f)
        assertTrue(outline.zip(outline.reversed()).all { (a, b) -> abs(a.first + b.first) < 1e-4f && abs(a.second - b.second) < 1e-4f })
        assertEquals(400L, plan.POUR_MS)
    }
}
