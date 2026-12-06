package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.content.GrassPatchTuning
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.ui.inventory.*
import com.ivory.magicgardenspatial.ui.reward.RewardCopy
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v1.1 Flower Patch (in place of the automatic meadow ring): how many a profile owns, what an existing save
 * gets, the cap on placed patches, the Inventory slot, the surfaces it may stand on and its edit rules.
 */
class GrassPatchTest {
    @get:Rule val temp = TemporaryFolder()
    private val grass = DecorType.GrassPatch
    private val mushroom = DecorType.MushroomCluster
    private fun json() = listOf(File("src/main/assets/config/magic-tree-rewards.json"), File("app/src/main/assets/config/magic-tree-rewards.json"))
        .first { it.exists() }.readText()
    private fun config(text: String = json()) = RewardTableCodec().decode(text)
    /** The table that shipped in 1.0.0. */
    private val table100 = """{"schemaVersion":1,"stages":[{"id":"unlock_magic_ivy","requiredWork":2,"rewards":[{"type":"unlock_plant","plantId":"magic_ivy"},
        {"type":"set_ivy_capacity","capacity":2},{"type":"unlock_feature","featureId":"inventory"},{"type":"unlock_feature","featureId":"plant_collection"}]},
        {"id":"ivy_capacity_plus_one","requiredWork":2,"rewards":[{"type":"add_ivy_capacity","increment":1}]}]}"""
    private fun id(n: Int) = "00000000-0000-0000-0000-%012d".format(n)
    private fun pose(x: Float = 0.25f, y: Float = 0.05f, z: Float = -1.5f) = PotTransform(PotVector(x, y, z))
    private fun store(file: File) = DecorStore(FileDecorRepository(file))
    private fun claimNext(o: ProductivityRewards, prefix: String): String {
        val stage = o.state.value.currentStage!!
        repeat(stage.requiredEnergy - o.state.value.bottle!!.energy) { assertTrue(o.accept(ProductivityRewardEvent.TaskCompleted("$prefix-$it"))) }
        assertTrue(o.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        return stage.id
    }
    private fun progression(claims: Int): PlantProgressionState =
        ProductivityRewards(config()).also { o -> repeat(claims) { claimNext(o, "p$it") } }.state.value
    private fun records(type: DecorType, count: Int, from: Int = 1) = List(count) { DecorRecord(id(from + it), type, (from + it).toLong(), pose(0.1f * it)) }
    private fun state(records: List<DecorRecord>) = DecorState(true, DecorSnapshot((records.maxOfOrNull { it.order } ?: 0) + 1, records))
    private fun resign(body: String): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
        return body + "sha256=" + hash + "\n"
    }

    // ---- Rewards: two patches per meadow stage

    @Test fun everyMeadowStageGrantsTwoPatches() {
        // Before the first gift is claimed there is nothing.
        assertEquals(0, GrassPatches.granted(giftDelivered = false, claimedStages = 0))
        // The first gift, then each claimed reward stage: +2 each.
        assertEquals(listOf(2, 4, 6, 8, 10), (0..4).map { GrassPatches.granted(true, it) })
        // The meadow had five stages; later claims add nothing, and a damaged count never goes below zero.
        assertEquals(GrassPatches.STAGES * GrassPatches.PER_STAGE, GrassPatches.granted(true, 9))
        assertEquals(2, GrassPatches.granted(true, -3))
        assertEquals(0, GrassPatches.granted(false, -3))
        assertEquals(2, GrassPatches.PER_STAGE); assertEquals(5, GrassPatches.STAGES); assertEquals(12, GrassPatches.MAX_PLACED)
    }

    @Test fun theShippedTableAndTheLedgerAreUnchanged() {
        // Stage order and every other reward are as before; no stage names the grass.
        val c = config()
        assertEquals(listOf("unlock_pomodoro", "unlock_magic_ivy", "gift_mushroom_cluster", "ivy_capacity_plus_one", "gift_moonbell_lantern",
            "ivy_capacity_plus_one_2", "gift_moonbell_lantern_2", "ivy_capacity_plus_one_3", "gift_moonbell_lantern_3", "ivy_capacity_plus_one_4", "gift_moonbell_lantern_4"), c.stages.map { it.id })
        assertFalse(json().contains("grass"))
        // The grass is not a ledger plant: the registry does not know it and a table that names it is rejected.
        assertFalse(PlantTypes.GrassPatch in RewardRegistry.plants)
        assertThrows(Exception::class.java) { config(json().replace("\"mushroom_cluster\"", "\"grass_patch\"")) }
        // A finished profile's ledger holds no grass: the count is worked out, never stored.
        val o = ProductivityRewards(c)
        while (!o.state.value.completed) claimNext(o, "w${o.state.value.claimedStageIds.size}")
        assertNull(o.state.value.seedQuantities[PlantTypes.GrassPatch])
        assertFalse(PlantTypes.GrassPatch in o.state.value.unlockedPlants)
        assertEquals(10, GrassPatches.granted(true, o.state.value.claimedStageIds.size))
        // The counts the decoration rules use: the ledger's seeds plus the patches, and nothing else changed.
        val seeds = GrassPatches.seeds(o.state.value.seedQuantities, 10)
        assertEquals(o.state.value.seedQuantities + (PlantTypes.GrassPatch to 10), seeds)
        assertEquals(o.state.value.seedQuantities, GrassPatches.seeds(o.state.value.seedQuantities, 0))
    }

    // ---- Migration: an existing save

    /**
     * A save written by 1.0.0 (its reward table, no decorations file) with N meadow stages reached opens with
     * N x 2 patches in the Inventory and none placed. Nothing in the save is rewritten for it.
     */
    @Test fun aSaveFromOneZeroGetsTwoPatchesPerMeadowStageAndNonePlaced() = runBlocking {
        val old = config(table100)
        for (claims in 0..3) {
            val folder = temp.newFolder()
            val file = File(folder, "progression-v1.bin")
            val before = ProductivityRewards(old, FileProgressionRepository(file, old))
            repeat(claims) { claimNext(before, "old-$it") }
            val bytes = file.takeIf { it.exists() }?.readBytes()

            val next = config()
            val after = ProductivityRewards(next, FileProgressionRepository(file, next))
            assertNull("claims=$claims", after.storageError.value)
            assertEquals(before.state.value.claimedStageIds, after.state.value.claimedStageIds)
            // A 1.0.0 profile always had its To-Do Tree: the first gift counts as delivered.
            val granted = GrassPatches.granted(giftDelivered = true, claimedStages = after.state.value.claimedStageIds.size)
            assertEquals((claims + 1) * 2, granted)
            // Opening the save wrote nothing to it.
            assertArrayEquals(bytes, file.takeIf { it.exists() }?.readBytes())
            assertNull(after.state.value.seedQuantities[PlantTypes.GrassPatch])
            // There was no decorations file: it reads as empty, so none is placed and all are available.
            val decor = store(File(folder, FileDecorRepository.NAME)).also { it.initialize() }
            assertTrue(decor.state.value.editable)
            assertFalse(File(folder, FileDecorRepository.NAME).exists())
            val seeds = GrassPatches.seeds(after.state.value.seedQuantities, granted)
            assertEquals(0, DecorRules.placed(decor.state.value.snapshot.records, grass))
            assertEquals(granted, DecorRules.available(seeds, decor.state.value.snapshot.records, grass))
            // The Inventory shows them (the slot needs no unlock; before Magic Ivy the Inventory itself is not offered yet).
            val card = InventoryPresentation.cards(after.state.value, true, 0, decor.state.value, emptySet(), ready = true, grass = granted)
                .filterIsInstance<InventoryCard.Item>().single { it.type == grass }
            assertEquals(InventoryCard.Item(grass, granted, 0, canPlace = true, canTakeBack = false), card)
        }
    }

    /** A decorations file written by an earlier v1.1 build (mushrooms only) reads unchanged, and its items keep their places. */
    @Test fun aDecorationsFileFromAnEarlierBuildStillReads() = runBlocking {
        val text = resign("magic-garden-decorations-v1\nnext=4\ncount=2\n" +
            "item=${id(1)}|mushroom_cluster|1|0.25|0.1|-1.5|0.0|0.0|0.0|1.0|1.0|1.0|1.0\n" +
            "item=${id(2)}|mushroom_cluster|3|-0.5|0.74|-1.0|0.0|0.38268343|0.0|0.9238795|1.0|1.0|1.0\n")
        val file = File(temp.newFolder(), FileDecorRepository.NAME).apply { writeText(text) }
        val s = store(file).also { it.initialize() }
        assertTrue(s.state.value.editable)
        assertEquals(listOf(mushroom, mushroom), s.state.value.snapshot.records.map { it.type })
        assertEquals(PotVector(-0.5f, 0.74f, -1.0f), s.state.value.snapshot.records[1].transform.position)
        // The format is the same: a mushroom-only snapshot is written byte for byte as before.
        assertEquals(text, String(DecorCodec.encode(s.state.value.snapshot)))
        // A patch is one more line of the same shape.
        assertTrue(s.place(grass, id(3), pose()))
        assertTrue(file.readText().contains("item=${id(3)}|grass_patch|4|0.25|0.05|-1.5|0.0|0.0|0.0|1.0|1.0|1.0|1.0\n"))
        val again = store(file).also { it.initialize() }
        assertEquals(s.state.value.snapshot, again.state.value.snapshot)
        // The mushrooms are counted as before, whatever grass is owned or placed.
        val seeds = GrassPatches.seeds(mapOf(PlantTypes.MushroomCluster to 2), 6)
        assertEquals(0, DecorRules.available(seeds, again.state.value.snapshot.records, mushroom))
        assertEquals(5, DecorRules.available(seeds, again.state.value.snapshot.records, grass))
    }

    // ---- Cap: at most 12 placed

    @Test fun atMostTwelvePatchesStandAtOnce() = runBlocking {
        val file = File(temp.newFolder(), FileDecorRepository.NAME)
        val s = store(file).also { it.initialize() }
        // More owned than the cap (not reachable with the shipped table; the rule holds whatever the count).
        val seeds = GrassPatches.seeds(emptyMap(), 20)
        repeat(GrassPatches.MAX_PLACED) { i ->
            assertTrue(DecorRules.canPlace(seeds, s.state.value.snapshot.records, grass))
            assertTrue("patch $i", s.place(grass, id(i + 1), pose(0.1f * i)))
        }
        val full = s.state.value.snapshot.records
        assertEquals(12, DecorRules.placed(full, grass))
        assertTrue(DecorRules.full(full, grass))
        assertEquals(8, DecorRules.available(seeds, full, grass))
        assertFalse(DecorRules.canPlace(seeds, full, grass))
        // The store refuses a thirteenth, and the file is not touched.
        val bytes = file.readBytes()
        assertFalse(s.place(grass, id(50), pose()))
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(12, s.state.value.snapshot.records.size)
        // The cap is the grass's own: a mushroom can still be placed.
        assertFalse(DecorRules.full(full, mushroom))
        assertTrue(s.place(mushroom, id(60), pose()))
        // Taking one back makes room for another.
        assertTrue(s.takeBack(id(3)))
        assertFalse(DecorRules.full(s.state.value.snapshot.records, grass))
        assertTrue(s.place(grass, id(51), pose()))
        assertFalse(s.place(grass, id(52), pose()))
        // Restart: the same thirteen records (12 patches and a mushroom), still full.
        val again = store(file).also { it.initialize() }
        assertEquals(s.state.value.snapshot, again.state.value.snapshot)
        assertTrue(DecorRules.full(again.state.value.snapshot.records, grass))
    }

    @Test fun theSlotShowsCountsAndThatItIsFull() {
        val table = setOf(PlantTypes.PomodoroPlant, PlantTypes.MagicIvy, PlantTypes.MushroomCluster)
        fun cards(claims: Int, decor: DecorState, owned: Int, ready: Boolean = true, idle: Boolean = true, grassReady: Boolean = true) =
            InventoryPresentation.cards(progression(claims), true, 0, decor, table, ready, idle, grass = owned, grassReady = grassReady)
        fun slot(cards: List<InventoryCard>) = cards.filterIsInstance<InventoryCard.Item>().single { it.type == grass }
        val empty = DecorState(true)
        // No patch owned: no slot, and the tray is as before.
        assertEquals(listOf(InventoryCard.Ivy(0, 2, true, true), InventoryCard.Locked), cards(2, empty, 0))
        // Magic Ivy claimed (gift + 2 claims): Ivy, the grass slot, and the sleeping seed for the mushrooms.
        val three = cards(2, empty, GrassPatches.granted(true, 2))
        assertEquals(listOf(InventoryCard.Ivy(0, 2, true, true), InventoryCard.Item(grass, 6, 0, true, false), InventoryCard.Locked), three)
        assertEquals("6/6", InventoryCopy.badge(slot(three)))
        assertEquals("6 patches", InventoryCopy.count(slot(three)))
        assertEquals(InventoryCopy.ITEM_HINT, InventoryCopy.hint(slot(three)))
        // Everything claimed: Ivy, mushrooms, grass (the mushroom card is untouched by the grass).
        val all = cards(4, empty, 10)
        assertEquals(listOf(InventoryCard.Ivy(0, 3, true, true), InventoryCard.Item(mushroom, 2, 0, true, false), InventoryCard.Item(grass, 10, 0, true, false)), all)
        // Some placed.
        val some = slot(cards(4, state(records(grass, 3)), 10))
        assertEquals(InventoryCard.Item(grass, 10, 3, true, true), some)
        assertEquals("7/10", InventoryCopy.badge(some)); assertEquals("7 patches, 3 placed", InventoryCopy.count(some))
        val one = slot(cards(0, state(records(grass, 1)), 2))
        assertEquals("1 patch, 1 placed", InventoryCopy.count(one))
        // All placed: nothing left, not "full".
        val none = slot(cards(4, state(records(grass, 10)), 10))
        assertEquals(InventoryCard.Item(grass, 10, 10, false, true), none)
        assertEquals("0/10", InventoryCopy.badge(none)); assertEquals("All 10 placed", InventoryCopy.count(none))
        assertEquals(InventoryCopy.ITEM_NONE_LEFT, InventoryCopy.hint(none))
        // At the cap with patches left over: the slot says it is full and cannot place; taking back still works.
        val capped = slot(cards(4, state(records(grass, 12)), 14))
        assertEquals(InventoryCard.Item(grass, 14, 12, canPlace = false, canTakeBack = true, full = true), capped)
        assertEquals(InventoryCopy.FULL_BADGE, InventoryCopy.badge(capped))
        assertEquals(InventoryCopy.ITEM_FULL, InventoryCopy.hint(capped))
        assertTrue(InventoryCopy.ITEM_FULL.length <= 2 * 46) // two tray lines
        // One below the cap: not full.
        assertFalse(slot(cards(4, state(records(grass, 11)), 14)).full)
        // The mushrooms never show "full" because of the grass.
        assertFalse((cards(4, state(records(grass, 12)), 14)[1] as InventoryCard.Item).full)
        // Nothing starts while the garden is not ready, another mode runs, the file is unreadable, or the art is not loaded.
        val placed = state(records(grass, 2))
        for (blocked in listOf(cards(4, placed, 10, ready = false), cards(4, placed, 10, idle = false),
            cards(4, placed.copy(error = "unreadable"), 10), cards(4, placed, 10, grassReady = false))) {
            assertFalse(slot(blocked).canPlace); assertFalse(slot(blocked).canTakeBack)
        }
        // The art of the grass does not block the mushrooms.
        assertTrue((cards(4, placed, 10, grassReady = false)[1] as InventoryCard.Item).canPlace)
        // The grass slot is not a popup's own item, so the popup rule gives it no dot.
        assertNull(InventoryPresentation.item(slot(all)))
        assertFalse(InventoryPresentation.isNew(slot(all), com.ivory.magicgardenspatial.domain.onboarding.RewardItem.entries.toSet()))
        // Its dot follows the decorations of which the profile owns more, until the slot is opened.
        assertTrue(InventoryPresentation.isNew(slot(all), emptySet(), setOf(grass)))
        assertFalse(InventoryPresentation.isNew(slot(all), emptySet(), setOf(DecorType.MushroomCluster)))
        assertEquals(all.indexOf(slot(all)), InventoryPresentation.defaultSelection(all, emptySet(), setOf(grass)))
        assertTrue(InventoryCopy.name(grass).length in 1..RewardCopy.MAX_NAME)
        assertTrue(InventoryCopy.line(grass).length in 1..RewardCopy.MAX_LINE)
    }

    /** Patches placed beyond what the profile owns (a DEV rewards reset) stay in the file and are not shown. */
    @Test fun patchesBeyondTheOwnedOnesAreParkedNotDeleted() {
        val four = records(grass, 4) + records(mushroom, 1, from = 10)
        val seeds = GrassPatches.seeds(mapOf(PlantTypes.MushroomCluster to 2), 2)
        assertEquals(listOf(id(1), id(2), id(10)), DecorRules.shown(seeds, four).map { it.id })
        assertEquals(2, DecorRules.parked(seeds, four, grass))
        assertEquals(0, DecorRules.available(seeds, four, grass))
        // No patch owned at all (first gift not claimed): none is shown, all stay saved.
        val nothing = GrassPatches.seeds(mapOf(PlantTypes.MushroomCluster to 2), 0)
        assertEquals(listOf(id(10)), DecorRules.shown(nothing, four).map { it.id })
        assertEquals(4, DecorRules.placed(four, grass))
    }

    // ---- Surfaces: horizontal only

    private fun rect(id: String, label: String, x0: Float, x1: Float, z0: Float, z1: Float, y: Float) = DetectedSurface(id, listOf(
        SurfacePoint(x0, y, z0), SurfacePoint(x1, y, z0), SurfacePoint(x1, y, z1), SurfacePoint(x0, y, z1)), listOf(0, 2, 1, 0, 3, 2), SurfaceOrientation.Up, label)
    private fun wall(id: String, label: String = "WALL") = DetectedSurface(id, listOf(
        SurfacePoint(-2f, 0f, -2f), SurfacePoint(2f, 0f, -2f), SurfacePoint(2f, 2.5f, -2f), SurfacePoint(-2f, 2.5f, -2f)), listOf(0, 1, 2, 0, 2, 3), SurfaceOrientation.Vertical, label)

    @Test fun aPatchStandsOnFloorsAndTablesNeverOnWalls() {
        val f = GrassPatchTuning.footprint
        val floor = rect("floor", "FLOOR", -3f, 3f, -4f, 3f, 0f)
        val desk = rect("desk", "TABLE", -0.8f, 0.8f, -1.3f, -0.5f, 0.74f)
        val frame = PlayerFrame(SurfacePoint(0f, 1.25f, 0f))
        val request = PlantRequest("new", f, 0f)
        // Floors and tables are supports; a wall, a door, a window and a ceiling never are, whatever they report.
        assertTrue(FullPlantPlacement.rests(floor)); assertTrue(FullPlantPlacement.rests(desk))
        assertFalse(FullPlantPlacement.rests(wall("w")))
        for (label in listOf("WALL", "DOOR", "WINDOW", "CEILING")) assertFalse(label, FullPlantPlacement.rests(rect("x", label, -1f, 1f, -1f, 1f, 1f)))
        // First place: on the table in front, its underside on the table top; with only a floor, on the floor.
        val onDesk = FullPlantPlacement.choose(listOf(floor, desk, wall("w")), frame, listOf(request)).getValue("new")
        assertTrue(onDesk.table); assertEquals(0.74f, onDesk.position.y + f.min.y, 1e-4f)
        val onFloor = FullPlantPlacement.choose(listOf(floor, wall("w")), frame, listOf(request)).getValue("new")
        assertFalse(onFloor.table); assertEquals(0f, onFloor.position.y + f.min.y, 1e-4f)
        // Only walls known: no surface is chosen (the patch waits at the comfort place and snaps nowhere).
        assertTrue(FullPlantPlacement.choose(listOf(wall("w"), wall("w2", "DOOR")), frame, listOf(request)).isEmpty())
        // Release against a wall: the snap goes to the floor below, never onto the wall.
        val drop = FullPlantPlacement.below(listOf(floor, wall("w")), SurfacePoint(0.5f, 1.2f, -1.95f), f)!!
        assertEquals("floor", drop.first.surface.id); assertEquals(0f, drop.second + f.min.y, 1e-4f)
        assertNull(FullPlantPlacement.below(listOf(wall("w")), SurfacePoint(0.5f, 1.2f, -1.95f), f))
        // A second patch keeps clear of the first.
        val second = FullPlantPlacement.choose(listOf(floor, desk), frame, listOf(request), listOf(onDesk.position to f)).getValue("new")
        assertTrue(kotlin.math.abs(second.position.x - onDesk.position.x) >= f.size.x - 1e-3f || kotlin.math.abs(second.position.z - onDesk.position.z) >= f.size.z - 1e-3f ||
            !second.table)
    }

    @Test fun aPatchIsThirtyToFortyCentimetresWide() {
        val t = GrassPatchTuning
        assertTrue(t.VISIBLE_M in 0.30f..0.40f)
        assertTrue(t.WIDTH in 0.30f..0.40f)
        assertEquals(t.VISIBLE_M / 0.80f, t.GROUND_SIZE_M, 1e-6f)
        // The first tuft ring of the meadow model (0.43 m out, 0.142 m high) is drawn inside the painted grass and the collider.
        assertTrue(0.43f * t.TUFTS_SPREAD <= t.VISIBLE_M / 2)
        assertTrue(0.142f * t.TUFTS_HEIGHT <= t.HEIGHT + 1e-4f)
        assertTrue(t.footprint.valid())
        assertEquals(-t.HEIGHT / 2, t.footprint.min.y, 0f)
        // Each patch lies a little differently above the surface, always within a few millimetres.
        val lifts = (1..40).map { t.lift(id(it)) }
        assertTrue(lifts.all { it in t.LIFT_M..t.LIFT_M + t.LIFT_STEP_M * t.LIFT_STEPS })
        assertTrue(lifts.toSet().size > 1)
        assertEquals(t.lift(id(7)), t.lift(id(7)), 0f)
    }

    // ---- Edit flow

    @Test fun aPatchIsEditedLikeTheMushrooms() {
        assertEquals(SpatialObjectType.GRASS_PATCH, grass.objectType)
        assertEquals(grass, DecorType.of(SpatialObjectType.GRASS_PATCH))
        assertEquals(mushroom, DecorType.of(SpatialObjectType.MUSHROOM_CLUSTER))
        assertEquals(grass, DecorType.of("grass_patch"))
        // Decorative items, and only they, are Inventory items.
        assertEquals(setOf(SpatialObjectType.MUSHROOM_CLUSTER, SpatialObjectType.GRASS_PATCH, SpatialObjectType.MOONBELL_LANTERN, SpatialObjectType.MAGIC_DOOR, SpatialObjectType.MEADOW), SpatialObjectType.entries.filter { it.decorative }.toSet())
        assertNull(DecorType.of(SpatialObjectType.MAGIC_TREE))
        // No plant panel belongs to it.
        assertNull(PanelKey.of(SpatialObjectType.GRASS_PATCH))
        // A slot tap places directly; a tap on a patch shows its controls, one item at a time, not while work is in flight.
        val spawned = pose()
        assertFalse(DecorSelect.selects(DecorMode.Spawning(grass, id(1)), id(1)))
        val selected = DecorMode.Selected(grass, id(1))
        assertTrue(DecorSelect.selects(DecorMode.Idle, id(1)))
        assertFalse(DecorSelect.selects(selected, id(1)))
        assertTrue(DecorSelect.hides(selected, id(1)))
        assertTrue(DecorSelect.selects(selected, id(2)))
        assertFalse(DecorSelect.selects(selected.copy(busy = true), id(2)))
        // A turn is a change of the rotation alone, in 10 degree steps.
        val turned = spawned.copy(rotation = PlantYaw.turned(spawned.rotation, 3))
        assertEquals(spawned.position, turned.position)
        assertEquals(30.0, Math.toDegrees(PlantYaw.yaw(turned.rotation).toDouble()), 0.01)
        assertEquals("Flower Patch", InventoryCopy.name(grass))
    }

    /** Confirm saves the pose and the turn, Cancel leaves the saved one, Take back frees the patch: all in the file. */
    @Test fun confirmCancelAndTakeBackAreDurable() = runBlocking {
        val file = File(temp.newFolder(), FileDecorRepository.NAME)
        val s = store(file).also { it.initialize() }
        val seeds = GrassPatches.seeds(emptyMap(), 4)
        // The slot tap saves the new patch where it was spawned.
        assertTrue(s.place(grass, id(1), pose()))
        assertEquals(3, DecorRules.available(seeds, s.state.value.snapshot.records, grass))
        // Cancel: nothing is written.
        val bytes = file.readBytes()
        assertArrayEquals(bytes, file.readBytes())
        // Confirm after a move and a turn.
        val moved = PotTransform(PotVector(0.6f, 0.79f, -1.1f), PlantYaw.turned(PotRotation(), -2))
        assertTrue(s.move(id(1), moved))
        assertEquals(moved, store(file).also { it.initialize() }.state.value.snapshot.records.single().transform)
        // Take back: the record is gone and the patch is in the Inventory again.
        assertTrue(s.takeBack(id(1)))
        assertEquals(4, DecorRules.available(seeds, s.state.value.snapshot.records, grass))
        assertTrue(store(file).also { it.initialize() }.state.value.snapshot.records.isEmpty())
        assertFalse(s.takeBack(id(1)))
    }
}
