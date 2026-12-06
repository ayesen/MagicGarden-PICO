package com.ivory.magicgardenspatial.domain.decor

import com.ivory.magicgardenspatial.domain.model.FlowerpotData
import com.ivory.magicgardenspatial.domain.model.LayoutValidation
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantTypeId
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * v1.1 decorative items: things the player places in the Full Space garden from the Inventory.
 * The reward ledger counts the seeds (it is never written from here); this package owns only where the
 * placed items stand. Available = seeds granted - items placed, so taking an item back frees its seed.
 */
enum class DecorType(val key: String, val plant: PlantTypeId, val objectType: SpatialObjectType) {
    MushroomCluster("mushroom_cluster", PlantTypes.MushroomCluster, SpatialObjectType.MUSHROOM_CLUSTER),
    /** Its count is not in the ledger: see [GrassPatches]. */
    GrassPatch("grass_patch", PlantTypes.GrassPatch, SpatialObjectType.GRASS_PATCH),
    /** Hangs on a wall (see [WallMount]). */
    MoonbellLantern("moonbell_lantern", PlantTypes.MoonbellLantern, SpatialObjectType.MOONBELL_LANTERN),
    /** v1.1: the way from the room garden into the Immersive Garden. Floor only. Its count is worked out: see [DerivedItems]. */
    MagicDoor("magic_door", PlantTypes.MagicDoor, SpatialObjectType.MAGIC_DOOR),
    /**
     * LEGACY, never offered: the "Meadow" item of the test build of 2026-12-04 (the Magic Meadow grows round the
     * Magic Tree again). The type stays so that a save holding such a record still reads; the record shows nothing.
     */
    Meadow("meadow", PlantTypes.Meadow, SpatialObjectType.MEADOW);
    /** Its count is worked out from what the profile already records, never read from the reward ledger. */
    val derived: Boolean get() = this == GrassPatch || this == MagicDoor || this == Meadow
    val wall: Boolean get() = objectType.wallMounted
    companion object {
        fun of(key: String): DecorType? = entries.firstOrNull { it.key == key }
        fun of(type: SpatialObjectType): DecorType? = entries.firstOrNull { it.objectType == type }
    }
}

/**
 * v1.1 Grass Patch: grass the player places, in place of the automatic meadow ring around the Magic Tree.
 *
 * The number of patches a profile owns is **worked out, never stored**: [PER_STAGE] for each meadow stage the
 * profile has reached. A meadow stage is what used to make the ring one step larger: the delivered first gift
 * (the To-Do Tree) and each claimed reward stage, up to [STAGES]. So nothing is written to the reward ledger,
 * the reward table or any save, and a save from an earlier build needs no conversion: its patches follow from
 * the claims it already records, and none of them is placed.
 */
object GrassPatches {
    /** Patches per meadow stage. */
    const val PER_STAGE = 2
    /** Meadow stages that count (the ring was full after this many). More claims add no patches. */
    const val STAGES = 5
    /** At most this many patches stand in the garden at once, whatever the profile owns. */
    const val MAX_PLACED = 12

    /** A profile that never had a gift to claim (it started with the To-Do Tree) has it delivered, so it counts. */
    fun stages(giftDelivered: Boolean, claimedStages: Int): Int =
        ((if (giftDelivered) 1 else 0) + claimedStages.coerceAtLeast(0)).coerceIn(0, STAGES)

    fun granted(giftDelivered: Boolean, claimedStages: Int): Int = stages(giftDelivered, claimedStages) * PER_STAGE

    /** The counts the decoration rules work with: the ledger's seeds, plus the worked-out items this profile owns. */
    fun seeds(ledger: Map<PlantTypeId, Int>, granted: Int, doors: Int = 0): Map<PlantTypeId, Int> {
        var all = ledger
        for ((plant, n) in listOf(PlantTypes.GrassPatch to granted, PlantTypes.MagicDoor to doors))
            all = if (n <= 0) all - plant else all + (plant to n)
        return all
    }
}

/**
 * v1.1 Magic Door: like the Grass Patches, what a profile owns is **worked out, never stored** (no
 * ledger entry, no reward-table stage, no save change; a save from an earlier build needs no conversion).
 */
object DerivedItems {
    /**
     * One Magic Door for everyone who has the Immersive Garden. The Immersive Garden is open to every profile
     * (the menu's button), so every profile has one; the door is offered in the room garden only.
     */
    fun doors(roomGarden: Boolean): Int = if (roomGarden) 1 else 0
}

/** One placed item. [transform] is Stage-local metres, like the Full Space core plants. */
data class DecorRecord(val id: String, val type: DecorType, val order: Long, val transform: PotTransform)

data class DecorSnapshot(val nextOrder: Long = 1, val records: List<DecorRecord> = emptyList()) {
    init { DecorRules.validate(this) }
}

object DecorRules {
    const val MAX_RECORDS = 32

    fun validate(snapshot: DecorSnapshot) {
        val records = snapshot.records
        require(records.size <= MAX_RECORDS) { "Too many decorations" }
        require(snapshot.nextOrder in 1..Long.MAX_VALUE / 2) { "Invalid decoration counter" }
        val orders = records.map { it.order }
        require(orders == orders.sorted() && orders.distinct().size == orders.size) { "Decoration order" }
        require(orders.all { it in 1 until snapshot.nextOrder }) { "Decoration order out of range" }
        // Same pose limits and canonical UUID rule as every other placed object.
        LayoutValidation.validate(records.map { FlowerpotData(it.id, it.transform) })
    }

    fun placed(records: List<DecorRecord>, type: DecorType) = records.count { it.type == type }

    /** How many items of [type] may stand in the garden at once, however many the profile owns. */
    fun maxPlaced(type: DecorType): Int = when (type) {
        DecorType.GrassPatch -> GrassPatches.MAX_PLACED
        DecorType.MushroomCluster, DecorType.MoonbellLantern, DecorType.MagicDoor, DecorType.Meadow -> MAX_RECORDS
    }

    /** The garden holds as many items of [type] as it may: another one cannot be placed until one is taken back. */
    fun full(records: List<DecorRecord>, type: DecorType) = placed(records, type) >= maxPlaced(type) || records.size >= MAX_RECORDS

    /** One more item of [type] can be placed now: one is left in the Inventory and the garden is not full. */
    fun canPlace(seeds: Map<PlantTypeId, Int>, records: List<DecorRecord>, type: DecorType) =
        available(seeds, records, type) > 0 && !full(records, type)

    /** Seeds still in the Inventory. Never negative: records beyond the allowance are parked, not owed. */
    fun available(seeds: Map<PlantTypeId, Int>, records: List<DecorRecord>, type: DecorType) =
        ((seeds[type.plant] ?: 0) - placed(records, type)).coerceAtLeast(0)

    /**
     * Records the garden shows: per type the oldest ones up to the seeds granted. The newest extra records
     * (for example after a DEV rewards reset) are parked: kept in the file, not shown, never deleted.
     */
    fun shown(seeds: Map<PlantTypeId, Int>, records: List<DecorRecord>): List<DecorRecord> {
        val used = mutableMapOf<DecorType, Int>()
        return records.sortedBy { it.order }.filter { record ->
            val n = used.getOrDefault(record.type, 0)
            (n < (seeds[record.type.plant] ?: 0)).also { if (it) used[record.type] = n + 1 }
        }
    }

    fun parked(seeds: Map<PlantTypeId, Int>, records: List<DecorRecord>, type: DecorType) =
        placed(records, type) - shown(seeds, records).count { it.type == type }
}

interface DecorRepository {
    /** Null when nothing was ever saved. Throws for an unreadable, unsupported or future file. */
    fun load(): DecorSnapshot?
    fun save(snapshot: DecorSnapshot)
}

data class DecorState(val loaded: Boolean = false, val snapshot: DecorSnapshot = DecorSnapshot(), val error: String? = null) {
    /** Edits are possible: the file was read (or is absent) and the profile is writable. */
    val editable: Boolean get() = loaded && error == null
}

/**
 * Profile-owned store of the placed items. Every change is saved before it is published, so an item never
 * counts as placed, moved or taken back ahead of its durable record. An unreadable file is kept as it is
 * and blocks edits; nothing is reset. It never reads or writes the reward ledger.
 */
class DecorStore(private val repository: DecorRepository, private val readOnly: Boolean = false,
    dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    // One writer at a time, in call order.
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val io = dispatcher.limitedParallelism(1)
    private val mutable = MutableStateFlow(DecorState())
    val state: StateFlow<DecorState> = mutable.asStateFlow()
    @Volatile private var retired = false

    suspend fun initialize() = withContext(NonCancellable + io) {
        if (mutable.value.loaded) return@withContext
        mutable.value = try {
            DecorState(true, repository.load() ?: DecorSnapshot(), if (readOnly) "Read-only profile" else null)
        } catch (failure: Exception) {
            DecorState(true, DecorSnapshot(), failure.message ?: "Decorations unreadable; file preserved")
        }
    }

    private suspend fun edit(change: (DecorSnapshot) -> DecorSnapshot?): Boolean = withContext(NonCancellable + io) {
        val current = mutable.value
        if (retired || !current.editable) return@withContext false
        val next = try { change(current.snapshot) } catch (failure: IllegalArgumentException) { null } ?: return@withContext false
        if (next == current.snapshot) return@withContext true
        try { repository.save(next) } catch (failure: Exception) { return@withContext false }
        mutable.value = current.copy(snapshot = next)
        true
    }

    /** @return true only when the record is durable. */
    suspend fun place(type: DecorType, id: String, transform: PotTransform): Boolean = edit { s ->
        if (s.records.any { it.id == id } || DecorRules.full(s.records, type)) null
        else DecorSnapshot(s.nextOrder + 1, s.records + DecorRecord(id, type, s.nextOrder, transform))
    }

    suspend fun move(id: String, transform: PotTransform): Boolean = edit { s ->
        if (s.records.none { it.id == id }) null
        else DecorSnapshot(s.nextOrder, s.records.map { if (it.id == id) it.copy(transform = transform) else it })
    }

    /** Deletes the record: its seed is available again. @return true only when the deletion is durable. */
    suspend fun takeBack(id: String): Boolean = edit { s ->
        if (s.records.none { it.id == id }) null else DecorSnapshot(s.nextOrder, s.records.filterNot { it.id == id })
    }

    fun retire() { retired = true }
}
