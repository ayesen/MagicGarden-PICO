package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.onboarding.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.platform.DeveloperProfiles
import com.ivory.magicgardenspatial.ui.inventory.*
import com.ivory.magicgardenspatial.ui.reward.RewardCopy
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** v1.1 Inventory and the Mushroom Cluster: ledger, save file, counts, Inventory cards and profile rules. */
class GardenDecorTest {
    @get:Rule val temp = TemporaryFolder()
    private val mushroom = DecorType.MushroomCluster
    private fun json() = listOf(File("src/main/assets/config/magic-tree-rewards.json"), File("app/src/main/assets/config/magic-tree-rewards.json"))
        .first { it.exists() }.readText()
    private fun config(text: String = json()) = RewardTableCodec().decode(text)
    private fun id(n: Int) = "00000000-0000-0000-0000-%012d".format(n)
    private fun pose(x: Float = 0.25f, y: Float = 0.1f, z: Float = -1.5f) = PotTransform(PotVector(x, y, z))
    private fun store(file: File, readOnly: Boolean = false) = DecorStore(FileDecorRepository(file), readOnly)
    private fun charge(o: ProductivityRewards, n: Int, prefix: String) = repeat(n) { assertTrue(o.accept(ProductivityRewardEvent.TaskCompleted("$prefix-$it"))) }
    private fun claimNext(o: ProductivityRewards, prefix: String): String {
        val stage = o.state.value.currentStage!!
        charge(o, stage.requiredEnergy - o.state.value.bottle!!.energy, prefix)
        assertTrue(o.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        return stage.id
    }
    private fun claimAll(o: ProductivityRewards, prefix: String = "work"): List<String> {
        val claimed = mutableListOf<String>()
        while (!o.state.value.completed) claimed += claimNext(o, "$prefix-${claimed.size}")
        return claimed
    }

    // ---- Ledger and reward table

    @Test fun theShippedTableGrantsTheMushroomClusterDirectlyAfterMagicIvy() {
        val c = config()
        assertEquals(listOf("unlock_pomodoro", "unlock_magic_ivy", "gift_mushroom_cluster", "ivy_capacity_plus_one", "gift_moonbell_lantern",
            "ivy_capacity_plus_one_2", "gift_moonbell_lantern_2", "ivy_capacity_plus_one_3", "gift_moonbell_lantern_3", "ivy_capacity_plus_one_4", "gift_moonbell_lantern_4"), c.stages.map { it.id })
        val gift = c.stages[2]
        assertEquals(3, gift.requiredEnergy)
        // The curve of 2026-12-05: harder toward the end.
        assertEquals(listOf(1, 2, 3, 3, 4, 4, 4, 5, 5, 5, 5), c.stages.map { it.requiredEnergy })
        assertEquals(listOf(PlantReward.UnlockPlant(PlantTypes.MushroomCluster), PlantReward.GrantSeeds(PlantTypes.MushroomCluster, 2)), gift.rewards)
        assertTrue(PlantTypes.MushroomCluster in RewardRegistry.plants)
        // A plant the registry does not know still rejects the whole table.
        assertThrows(Exception::class.java) { config(json().replace("\"mushroom_cluster\"", "\"sunbell\"")) }
        // A seed can only be granted for an unlocked plant.
        assertThrows(Exception::class.java) { config(json().replace("{ \"type\": \"unlock_plant\", \"plantId\": \"mushroom_cluster\" },", "")) }
    }

    @Test fun aNewPlayerReachesTheMushroomsAndOwnsTwoSeeds() {
        val o = ProductivityRewards(config())
        assertNull(o.state.value.seedQuantities[PlantTypes.MushroomCluster])
        assertEquals(listOf("unlock_pomodoro", "unlock_magic_ivy", "gift_mushroom_cluster", "ivy_capacity_plus_one", "gift_moonbell_lantern",
            "ivy_capacity_plus_one_2", "gift_moonbell_lantern_2", "ivy_capacity_plus_one_3", "gift_moonbell_lantern_3", "ivy_capacity_plus_one_4", "gift_moonbell_lantern_4"), claimAll(o))
        assertEquals(2, o.state.value.seedQuantities[PlantTypes.MushroomCluster])
        assertTrue(PlantTypes.MushroomCluster in o.state.value.unlockedPlants)
        assertEquals(6, o.state.value.ivyCapacity); assertEquals(4, o.state.value.seedQuantities[PlantTypes.MoonbellLantern])
        assertTrue(o.state.value.completed)
    }

    /**
     * The curve of 2026-12-05 against a save of the build before it (four stages, 2 work each). Progress is saved
     * by stage ID with a receipt (the whole stage as it was claimed) and the open offer is pinned the same way, so:
     * claimed stages stay claimed with what they granted, the offer a player is working on keeps the work it was
     * shown with, and only stages offered from now on take the new work.
     */
    @Test fun aSaveOfThePreviousTableKeepsItsClaimsAndItsOpenOfferAndContinuesOnTheNewCurve() {
        val previous = config("""{"schemaVersion":1,"stages":[{"id":"unlock_magic_ivy","requiredWork":2,"rewards":[{"type":"unlock_plant","plantId":"magic_ivy"},
            {"type":"set_ivy_capacity","capacity":2},{"type":"unlock_feature","featureId":"inventory"},{"type":"unlock_feature","featureId":"plant_collection"}]},
            {"id":"gift_mushroom_cluster","requiredWork":2,"rewards":[{"type":"unlock_plant","plantId":"mushroom_cluster"},{"type":"grant_seed","plantId":"mushroom_cluster","quantity":2}]},
            {"id":"ivy_capacity_plus_one","requiredWork":2,"rewards":[{"type":"add_ivy_capacity","increment":1}]},
            {"id":"gift_moonbell_lantern","requiredWork":2,"rewards":[{"type":"unlock_plant","plantId":"moonbell_lantern"},{"type":"grant_seed","plantId":"moonbell_lantern","quantity":1}]}]}""")
        val next = config()
        val work = next.stages.associate { it.id to it.requiredEnergy }
        for (claims in 0..5) for (extra in 0..1) {
            val file = File(temp.newFolder(), "progression-v1.bin")
            val before = ProductivityRewards(previous, FileProgressionRepository(file, previous))
            repeat(claims) { claimNext(before, "old-$it") }
            if (extra > 0 && !before.state.value.completed) charge(before, 1, "old-extra")
            val was = before.state.value; val bytes = if (file.exists()) file.readBytes() else null

            val after = ProductivityRewards(next, FileProgressionRepository(file, next))
            assertNull("claims=$claims extra=$extra", after.storageError.value)
            if (bytes != null) assertArrayEquals("loading writes nothing", bytes, file.readBytes()) else assertFalse(file.exists())
            val now = after.state.value
            // Nothing claimed is lost or changed.
            assertEquals(was.claimedStageIds, now.claimedStageIds); assertEquals(was.seedQuantities, now.seedQuantities)
            assertEquals(was.ivyCapacity, now.ivyCapacity); assertEquals(was.unlockedPlants, now.unlockedPlants)
            if (!was.completed) {
                // The open offer: same stage, same progress, the work it was shown with (1 for the tutorial, 2 otherwise).
                assertEquals(was.currentStage!!.id, now.currentStage!!.id); assertEquals(was.bottle!!.energy, now.bottle!!.energy)
                assertEquals(was.bottle!!.requiredEnergy, now.bottle!!.requiredEnergy)
            } else {
                // A finished table goes on with the first new stage, at its new work, from 0.
                assertEquals("ivy_capacity_plus_one_2", now.currentStage!!.id); assertEquals(4, now.bottle!!.requiredEnergy); assertEquals(0, now.bottle!!.energy)
            }
            // From the next offer on: the new curve, each remaining stage once, in table order.
            val pinned = now.currentStage!!.id
            claimNext(after, "pinned")
            val rest = mutableListOf<Pair<String, Int>>()
            while (!after.state.value.completed) { val st = after.state.value.currentStage!!; rest += st.id to after.state.value.bottle!!.requiredEnergy; claimNext(after, "new-${rest.size}") }
            assertEquals(next.stages.map { it.id }.filter { it !in was.claimedStageIds && it != pinned }, rest.map { it.first })
            for ((id, required) in rest) assertEquals(id, work.getValue(id), required)
            // The same totals for everyone at the end: nothing twice, nothing missing.
            val end = ProductivityRewards(next, FileProgressionRepository(file, next)).state.value
            assertEquals(next.stages.map { it.id }.toSet(), end.claimedStageIds); assertEquals(6, end.ivyCapacity)
            assertEquals(2, end.seedQuantities[PlantTypes.MushroomCluster]); assertEquals(4, end.seedQuantities[PlantTypes.MoonbellLantern])
            for (id in end.claimedStageIds) assertEquals(PlantRewardClaimResult.AlreadyClaimed, after.claimReward(id))
        }
        // Every new stage has a popup and a Next-seed text; the Flower Patches and the meadow are full after five steps as before.
        for (stage in next.stages) {
            assertNotNull(stage.id, RewardNotice.item(stage.rewards))
            assertTrue(com.ivory.magicgardenspatial.ui.magictree.NourishmentUiState.nextSeedLabel(stage).isNotBlank())
        }
        assertEquals(RewardItem.MoonbellLantern to 1, RewardNotice.item(next.stages.last().rewards))
        assertEquals(RewardItem.IvyCapacity to 1, RewardNotice.item(next.stages.first { it.id == "ivy_capacity_plus_one_4" }.rewards))
        assertEquals(10, GrassPatches.granted(true, 4)); assertEquals(10, GrassPatches.granted(true, 11))
    }

    /** Proposal 5.3: every state an existing 1.0 profile can be in continues without a duplicate or a block. */
    @Test fun existingProfilesContinueIntoTheNewStage() {
        // The table that shipped in 1.0.0.
        val old = config("""{"schemaVersion":1,"stages":[{"id":"unlock_magic_ivy","requiredWork":2,"rewards":[{"type":"unlock_plant","plantId":"magic_ivy"},
            {"type":"set_ivy_capacity","capacity":2},{"type":"unlock_feature","featureId":"inventory"},{"type":"unlock_feature","featureId":"plant_collection"}]},
            {"id":"ivy_capacity_plus_one","requiredWork":2,"rewards":[{"type":"add_ivy_capacity","increment":1}]}]}""")
        // (stages claimed with the 1.0 table, extra work done on the active offer)
        for ((claims, extra) in listOf(0 to 0, 1 to 0, 2 to 0, 2 to 1, 3 to 0)) {
            val file = File(temp.newFolder(), "progression-v1.bin")
            val before = ProductivityRewards(old, FileProgressionRepository(file, old))
            repeat(claims) { claimNext(before, "old-$it") }
            if (extra > 0) charge(before, extra, "old-extra")
            val energy = before.state.value.bottle?.energy
            val activeId = before.state.value.currentStage?.id
            assertEquals(claims == 3, before.state.value.completed)

            val next = config()
            val after = ProductivityRewards(next, FileProgressionRepository(file, next))
            assertNull("claims=$claims", after.storageError.value)
            assertEquals(before.state.value.claimedStageIds, after.state.value.claimedStageIds)
            if (claims < 3) {
                // The pinned offer and its energy are kept.
                assertEquals(activeId, after.state.value.currentStage?.id)
                assertEquals(energy, after.state.value.bottle?.energy)
            } else {
                // A finished 1.0 table: the tree leaves "complete" and offers the new stage at energy 0.
                assertEquals("gift_mushroom_cluster", after.state.value.currentStage?.id)
                assertEquals(0, after.state.value.bottle?.energy)
            }
            val claimed = claimAll(after, "new")
            // A pinned "Ivy +1" offer is finished first; otherwise the mushrooms come directly after Magic Ivy.
            // The Moonbell Lantern (appended last, headset round) is always the final stage.
            assertEquals("gift_moonbell_lantern_4", claimed.last())
            // The pinned offer first (at the work it was pinned with), then every stage not yet claimed, in table order.
            val rest = next.stages.map { it.id }.filter { it !in before.state.value.claimedStageIds }
            assertEquals(if (activeId != null) listOf(activeId) + rest.filter { it != activeId } else rest, claimed)
            assertEquals(1, claimed.count { it == "gift_mushroom_cluster" })
            assertEquals(1, claimed.count { it == "gift_moonbell_lantern" })
            assertEquals(11, after.state.value.claimedStageIds.size)
            assertEquals(4, after.state.value.seedQuantities[PlantTypes.MoonbellLantern]); assertEquals(6, after.state.value.ivyCapacity)
            assertEquals(2, after.state.value.seedQuantities[PlantTypes.MushroomCluster])
            // Restart: receipts replay to the same totals, and nothing is offered twice.
            val restored = ProductivityRewards(next, FileProgressionRepository(file, next))
            assertNull(restored.storageError.value)
            assertEquals(2, restored.state.value.seedQuantities[PlantTypes.MushroomCluster])
            assertEquals(PlantRewardClaimResult.AlreadyClaimed, restored.claimReward("gift_mushroom_cluster"))
            assertTrue(restored.state.value.completed)
        }
    }

    @Test fun theRewardPopupKnowsTheMushroomCluster() {
        val gift = config().stages.single { it.id == "gift_mushroom_cluster" }
        assertEquals(RewardItem.MushroomCluster to 2, RewardNotice.item(gift.rewards))
        // A later stage that only grants a seed shows the same item with its amount.
        assertEquals(RewardItem.MushroomCluster to 1, RewardNotice.item(listOf(PlantReward.GrantSeeds(PlantTypes.MushroomCluster, 1))))
        val notice = RewardNotice(1, gift.id, RewardItem.MushroomCluster, 2)
        assertEquals("Mushroom Cluster x2", RewardCopy.name(notice))
        assertEquals("Mushroom Cluster", RewardCopy.name(notice.copy(amount = 1)))
        // Nothing is withheld from the scene for a decorative item: it waits in the Inventory.
        assertNull(notice.plant)
        assertEquals(InventoryCopy.name(mushroom), RewardCopy.name(notice.copy(amount = 0)))
    }

    // ---- Save file

    @Test fun theSaveFileRoundTripsExactly() {
        val snapshot = DecorSnapshot(5, listOf(
            DecorRecord(id(1), mushroom, 2, PotTransform(PotVector(0.1f, 0.74f, -1.2345678f), PotRotation(0f, 0.38268343f, 0f, 0.9238795f), PotVector(1f, 1f, 1f))),
            DecorRecord(id(2), mushroom, 4, pose(-2.5f, 0.1f, 3.25f))))
        val bytes = DecorCodec.encode(snapshot)
        assertEquals(snapshot, DecorCodec.decode(bytes))
        assertEquals(DecorSnapshot(), DecorCodec.decode(DecorCodec.encode(DecorSnapshot())))
        assertTrue(String(bytes).startsWith("magic-garden-decorations-v1\nnext=5\ncount=2\nitem=${id(1)}|mushroom_cluster|2|"))
    }

    @Test fun damagedUnknownOrFutureContentIsRejected() {
        val good = String(DecorCodec.encode(DecorSnapshot(3, listOf(DecorRecord(id(1), mushroom, 1, pose()), DecorRecord(id(2), mushroom, 2, pose(1f))))))
        fun rejected(text: String) { assertThrows(Exception::class.java) { DecorCodec.decode(text.toByteArray()) } }
        fun resign(body: String): String {
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray()).joinToString("") { "%02x".format(it) }
            return body + "sha256=" + hash + "\n"
        }
        val body = good.substringBefore("sha256=")
        assertEquals(good, resign(body))
        rejected(good.replace("0.25", "0.26"))                                  // checksum
        rejected(good.dropLast(1))                                              // truncated
        rejected(good + "extra=1\n")                                            // trailing data
        rejected(resign(body.replace("magic-garden-decorations-v1", "magic-garden-decorations-v2"))) // future version
        rejected(resign(body.replace("mushroom_cluster", "moonbell")))         // unknown item
        rejected(resign(body.replace("count=2", "count=3")))                   // count
        rejected(resign(body.replace("0.25", "0.250")))                        // not the exact form
        rejected(resign(body.replace("0.25", "NaN")))                          // not finite
        rejected(resign(body.replace("0.25", "25.0")))                         // outside the garden
        rejected(resign(body.replace(id(2), id(1))))                           // duplicate ID
        rejected(resign(body.replace("next=3", "next=2")))                     // order beyond the counter
        rejected(resign(body + "note=hello\n"))                                // unknown field
        rejected("".padEnd(DecorCodec.MAX_BYTES + 1, 'x'))
        assertThrows(Exception::class.java) { DecorSnapshot(40, List(DecorRules.MAX_RECORDS + 1) { DecorRecord(id(it + 1), mushroom, it + 1L, pose()) }) }
    }

    @Test fun everyChangeIsSavedBeforeItIsPublishedAndKeepsABackup() = runBlocking {
        val file = File(temp.newFolder(), FileDecorRepository.NAME)
        val s = store(file)
        assertFalse(s.state.value.loaded)
        assertFalse("No edit before the file was read", s.place(mushroom, id(1), pose()))
        s.initialize()
        assertTrue(s.state.value.editable); assertFalse(file.exists())
        assertTrue(s.place(mushroom, id(1), pose()))
        assertEquals(s.state.value.snapshot, FileDecorRepository(file).load())
        assertFalse("The same item cannot be placed twice", s.place(mushroom, id(1), pose()))
        assertTrue(s.place(mushroom, id(2), pose(1f)))
        assertEquals(listOf(1L, 2L), s.state.value.snapshot.records.map { it.order })
        val beforeMove = file.readBytes().toList()
        assertTrue(s.move(id(1), pose(-1f, 0.74f, -0.9f)))
        assertEquals(beforeMove, File(file.path + ".bak").readBytes().toList())
        assertEquals(pose(-1f, 0.74f, -0.9f), FileDecorRepository(file).load()!!.records.first().transform)
        assertFalse(s.move(id(9), pose())); assertFalse(s.takeBack(id(9)))
        assertFalse("A pose outside the garden is refused", s.move(id(1), pose(50f)))
        assertTrue(s.takeBack(id(1)))
        assertEquals(listOf(id(2)), FileDecorRepository(file).load()!!.records.map { it.id })
        // An order number is never reused.
        assertTrue(s.place(mushroom, id(3), pose(2f)))
        assertEquals(listOf(2L, 3L), s.state.value.snapshot.records.map { it.order })
        // A restart reads the same state.
        val again = store(file); again.initialize()
        assertEquals(s.state.value.snapshot, again.state.value.snapshot)
        // A retired store (profile switched) writes nothing more.
        s.retire(); assertFalse(s.takeBack(id(2)))
        assertEquals(again.state.value.snapshot, FileDecorRepository(file).load())
    }

    @Test fun anUnreadableFileIsKeptAndBlocksEdits() = runBlocking {
        val file = File(temp.newFolder(), FileDecorRepository.NAME)
        file.writeText("magic-garden-decorations-v2\nfuture\n")
        val original = file.readBytes().toList()
        val s = store(file); s.initialize()
        assertTrue(s.state.value.loaded); assertFalse(s.state.value.editable)
        assertNotNull(s.state.value.error)
        assertFalse(s.place(mushroom, id(1), pose()))
        assertEquals(original, file.readBytes().toList())
        assertFalse(File(file.path + ".bak").exists())
        assertEquals(InventoryCopy.BLOCKED, InventoryPresentation.blocked(s.state.value))
        // A read-only profile shows what is saved and changes nothing.
        val ok = File(temp.newFolder(), FileDecorRepository.NAME)
        store(ok).also { it.initialize(); assertTrue(it.place(mushroom, id(1), pose())) }
        val readOnly = store(ok, readOnly = true); readOnly.initialize()
        assertEquals(1, readOnly.state.value.snapshot.records.size)
        assertFalse(readOnly.takeBack(id(1)))
        // A failing disk: nothing is published.
        val failing = DecorStore(object : DecorRepository {
            override fun load(): DecorSnapshot? = null
            override fun save(snapshot: DecorSnapshot) = throw java.io.IOException("disk full")
        })
        failing.initialize()
        assertFalse(failing.place(mushroom, id(1), pose()))
        assertTrue(failing.state.value.snapshot.records.isEmpty())
    }

    // ---- Counts

    @Test fun availableIsSeedsMinusPlacedAndTakingBackFreesTheSeed() = runBlocking {
        val seeds = mapOf(PlantTypes.MushroomCluster to 2)
        val s = store(File(temp.newFolder(), FileDecorRepository.NAME)); s.initialize()
        fun records() = s.state.value.snapshot.records
        assertEquals(2, DecorRules.available(seeds, records(), mushroom))
        s.place(mushroom, id(1), pose()); assertEquals(1, DecorRules.available(seeds, records(), mushroom))
        s.place(mushroom, id(2), pose(1f)); assertEquals(0, DecorRules.available(seeds, records(), mushroom))
        s.takeBack(id(1)); assertEquals(1, DecorRules.available(seeds, records(), mushroom))
        assertEquals(0, DecorRules.available(emptyMap(), records(), mushroom))
    }

    @Test fun recordsBeyondTheSeedsAreParkedNotDeleted() {
        val records = (1..3).map { DecorRecord(id(it), mushroom, it.toLong(), pose(it.toFloat())) }
        val two = mapOf(PlantTypes.MushroomCluster to 2)
        // The oldest two are shown; the newest extra one stays in the file and is not shown.
        assertEquals(listOf(id(1), id(2)), DecorRules.shown(two, records).map { it.id })
        assertEquals(1, DecorRules.parked(two, records, mushroom))
        assertEquals(0, DecorRules.available(two, records, mushroom))
        assertTrue(DecorRules.shown(emptyMap(), records).isEmpty())
        assertEquals(3, DecorRules.parked(emptyMap(), records, mushroom))
        assertEquals(records, DecorRules.shown(mapOf(PlantTypes.MushroomCluster to 5), records))
    }

    // ---- Inventory

    private fun progression(claims: Int): PlantProgressionState =
        ProductivityRewards(config()).also { o -> repeat(claims) { claimNext(o, "p$it") } }.state.value

    @Test fun theInventoryIsThereFromTheStart() {
        // Owner decision, 2026-12-05: every profile owns a Magic Door, so the Inventory entry is always there.
        for (claims in 0..3) for (revealed in listOf(true, false)) assertTrue(InventoryPresentation.barShown(progression(claims), revealed, 0))
        assertEquals(1, DerivedItems.doors(roomGarden = true)); assertEquals(0, DerivedItems.doors(roomGarden = false))
        // A new profile's Inventory: the Magic Door, and the items not yet earned as one locked slot.
        val table = setOf(PlantTypes.PomodoroPlant, PlantTypes.MagicIvy, PlantTypes.MushroomCluster, PlantTypes.MoonbellLantern)
        val fresh = InventoryPresentation.cards(progression(0), true, 0, DecorState(true), table, ready = true, doors = 1)
        assertEquals(listOf(DecorType.MagicDoor), fresh.filterIsInstance<InventoryCard.Item>().map { it.type })
        assertTrue(fresh.filterIsInstance<InventoryCard.Item>().single().canPlace); assertTrue(InventoryCard.Locked in fresh)
        // A profile that already has strokes always keeps the bar, so Erase stays reachable.
        assertTrue(InventoryPresentation.barShown(progression(0), true, 1))
    }

    @Test fun cardsFollowTheLedgerAndThePlacedItems() {
        val table = setOf(PlantTypes.PomodoroPlant, PlantTypes.MagicIvy, PlantTypes.MushroomCluster)
        val empty = DecorState(true)
        fun cards(claims: Int, decor: DecorState = empty, strokes: Int = 0, ready: Boolean = true, idle: Boolean = true, plants: Set<PlantTypeId> = table) =
            InventoryPresentation.cards(progression(claims), true, strokes, decor, plants, ready, idle)
        // Magic Ivy claimed: its card, and one sleeping seed for the item still in the table.
        assertEquals(listOf(InventoryCard.Ivy(1, 2, true, true), InventoryCard.Locked), cards(2, strokes = 1))
        assertEquals("1 / 2 placed", InventoryCopy.count(InventoryCard.Ivy(1, 2, true, true)))
        // Final fix 2026-12-06: the count is the strokes the garden holds against the capacity, not the file's records.
        // A room file with seven records (parked and hidden ones are kept for ever) and nothing held shows 0 / 2,
        // then 1 / 2 and 2 / 2 as strokes are drawn, and 1 / 2 after one is erased; the slot is there in every case.
        fun held(file: Int, held: Int) = InventoryPresentation.cards(progression(2), true, file, empty, table, ready = true, ivyHeld = held).first()
        assertEquals(InventoryCard.Ivy(0, 2, true, true), held(7, 0)); assertEquals(InventoryCard.Ivy(1, 2, true, true), held(8, 1))
        assertEquals(InventoryCard.Ivy(2, 2, true, true), held(9, 2)); assertEquals(InventoryCard.Ivy(1, 2, true, true), held(8, 1))
        assertEquals("the old count stuck at the capacity", InventoryCard.Ivy(2, 2, true, true), InventoryPresentation.cards(progression(2), true, 7, empty, table, ready = true).first())
        // Strokes from before the reward (no capacity yet): the slot stays, so Erase is reachable.
        assertTrue(InventoryPresentation.cards(progression(0), true, 3, empty, table, ready = true, ivyHeld = 0).first() is InventoryCard.Ivy)
        // An item with no stage in the table has no card at all.
        assertEquals(listOf(InventoryCard.Ivy(0, 2, true, true)), cards(2, plants = table - PlantTypes.MushroomCluster))
        // Mushrooms claimed.
        val item = cards(4)[1] as InventoryCard.Item
        assertEquals(InventoryCard.Item(mushroom, 2, 0, true, false), item)
        assertEquals("2 seeds", InventoryCopy.count(item))
        val one = DecorState(true, DecorSnapshot(2, listOf(DecorRecord(id(1), mushroom, 1, pose()))))
        assertEquals(InventoryCard.Item(mushroom, 2, 1, true, true), cards(4, one)[1])
        assertEquals("1 seed, 1 placed", InventoryCopy.count(cards(4, one)[1] as InventoryCard.Item))
        val both = DecorState(true, DecorSnapshot(3, listOf(DecorRecord(id(1), mushroom, 1, pose()), DecorRecord(id(2), mushroom, 2, pose(1f)))))
        assertEquals(InventoryCard.Item(mushroom, 2, 2, false, true), cards(4, both)[1])
        assertEquals("All 2 placed", InventoryCopy.count(cards(4, both)[1] as InventoryCard.Item))
        // Nothing can be started while the garden is not ready, while another mode runs, or with an unreadable file.
        for (blocked in listOf(cards(4, one, ready = false), cards(4, one, idle = false), cards(4, one.copy(error = "unreadable")))) {
            val card = blocked[1] as InventoryCard.Item
            assertFalse(card.canPlace); assertFalse(card.canTakeBack)
        }
        assertEquals(InventoryCard.Ivy(0, 3, false, false), cards(4, one, ready = false)[0])
        // An unreadable decorations file does not touch Ivy.
        assertEquals(InventoryCard.Ivy(0, 3, true, true), cards(4, one.copy(error = "unreadable"))[0])
        // Strokes without the Magic Ivy reward (a rewards-only DEV reset): Erase only.
        assertEquals(listOf(InventoryCard.Ivy(0, 0, false, true), InventoryCard.Locked), cards(0, strokes = 2))
        assertEquals("Locked", InventoryCopy.count(InventoryCard.Ivy(0, 0, false, true)))
        // Every player-facing line fits the popup's limits it shares copy with.
        for (type in DecorType.entries) {
            assertTrue(InventoryCopy.name(type).length in 1..RewardCopy.MAX_NAME)
            assertTrue(InventoryCopy.line(type).length in 1..RewardCopy.MAX_LINE)
        }
    }

    // ---- Placement

    @Test fun aNewItemKeepsClearOfWhatAlreadyStandsThere() {
        fun rect(id: String, label: String, x0: Float, x1: Float, z0: Float, z1: Float, y: Float) = DetectedSurface(id, listOf(
            SurfacePoint(x0, y, z0), SurfacePoint(x1, y, z0), SurfacePoint(x1, y, z1), SurfacePoint(x0, y, z1)), listOf(0, 2, 1, 0, 3, 2), SurfaceOrientation.Up, label)
        val floor = rect("floor", "FLOOR", -3f, 3f, -4f, 3f, 0f)
        val desk = rect("desk", "TABLE", -0.8f, 0.8f, -1.3f, -0.5f, 0.74f)
        val frame = PlayerFrame(SurfacePoint(0f, 1.25f, 0f))
        val footprint = PlantFootprint(SurfacePoint(-0.12f, -0.10f, -0.12f), SurfacePoint(0.12f, 0.10f, 0.12f))
        val request = PlantRequest("new", footprint, 0f)
        val first = FullPlantPlacement.choose(listOf(floor, desk), frame, listOf(request)).getValue("new")
        assertTrue(first.table); assertEquals(0.74f, first.position.y + footprint.min.y, 1e-4f)
        val second = FullPlantPlacement.choose(listOf(floor, desk), frame, listOf(request), listOf(first.position to footprint)).getValue("new")
        assertTrue(kotlin.math.abs(second.position.x - first.position.x) >= 0.24f || kotlin.math.abs(second.position.z - first.position.z) >= 0.24f)
        // Only a floor: it stands on the floor.
        val onFloor = FullPlantPlacement.choose(listOf(floor), frame, listOf(request)).getValue("new")
        assertFalse(onFloor.table); assertEquals(0f, onFloor.position.y + footprint.min.y, 1e-4f)
        // The existing callers are unchanged: no occupied list means the same plan as before.
        assertEquals(first, FullPlantPlacement.choose(listOf(floor, desk), frame, listOf(request), emptyList()).getValue("new"))
    }

    // ---- DEV profiles

    @Test fun decorationsFollowTheProfileExceptThroughResetTestProgress() = runBlocking {
        val c = config()
        val root = temp.newFolder()
        val rewards = ProductivityRewards(c, FileProgressionRepository(File(root, "progression-v1.bin"), c))
        claimAll(rewards, "player")
        FileTodoTaskRepository(File(root, "todo-tasks-v1.txt")).save(emptyList())
        com.ivory.magicgardenspatial.domain.timer.PomodoroSession(FileTimerRepository(File(root, "pomodoro-timer-v1.txt")), com.ivory.magicgardenspatial.domain.timer.MonotonicClock { 0 })
        val owner = DeveloperProfiles(root, true, c, files = DeveloperProfileFiles(root, { Long.MAX_VALUE }), activateTimers = false)
        suspend fun act(action: DeveloperAction) = owner.perform(action, owner.services.value.epoch)
        suspend fun decor() = owner.services.value.decor.also { it.initialize() }
        assertTrue(decor().place(mushroom, id(1), pose()))
        assertTrue(decor().move(id(1), pose(0.5f))) // writes the .bak as well
        val player = File(root, FileDecorRepository.NAME).readBytes().toList()
        assertTrue(FileDecorRepository.NAME in DeveloperProfileFiles.names && FileDecorRepository.NAME + ".bak" in DeveloperProfileFiles.names)

        act(DeveloperAction.CreateTest)
        assertTrue(owner.services.value.isTest)
        assertEquals(listOf(id(1)), decor().state.value.snapshot.records.map { it.id })
        assertTrue(decor().place(mushroom, id(2), pose(1f)))
        // A test profile's edits never reach the Player's file.
        assertEquals(player, File(root, FileDecorRepository.NAME).readBytes().toList())
        act(DeveloperAction.Tasks)
        assertEquals(2, decor().state.value.snapshot.records.size)
        // Rewards reset: the seeds are gone, the records stay in the file and are parked (not shown).
        act(DeveloperAction.Rewards)
        val afterRewards = decor().state.value.snapshot.records
        assertEquals(2, afterRewards.size)
        assertTrue(DecorRules.shown(owner.services.value.rewards.state.value.seedQuantities, afterRewards).isEmpty())
        // Reset Test Progress starts without decorations.
        act(DeveloperAction.All)
        assertTrue(decor().state.value.snapshot.records.isEmpty())
        assertFalse(File(owner.services.value.directory, FileDecorRepository.NAME).exists())
        act(DeveloperAction.ReturnPlayer)
        assertEquals(listOf(id(1)), decor().state.value.snapshot.records.map { it.id })
        assertEquals(player, File(root, FileDecorRepository.NAME).readBytes().toList())
    }
}
