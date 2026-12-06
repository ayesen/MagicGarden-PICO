package com.ivory.magicgardenspatial.ui.inventory

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.decor.DecorRules
import com.ivory.magicgardenspatial.domain.decor.DecorState
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.decor.GrassPatches
import com.ivory.magicgardenspatial.domain.ivy.IvyCapacityPolicy
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.onboarding.RewardItem
import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState
import com.ivory.magicgardenspatial.domain.progression.PlantTypeId
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.domain.progression.ProgressionFeatures

/**
 * v1.1: what the garden's tool bar is doing besides Ivy. One mode at a time; Ivy's own modes live in the Ivy
 * session and are exclusive with these. In memory only.
 */
sealed interface DecorMode {
    data object Idle : DecorMode
    /** A slot was chosen: the new item's spot is being found and its record saved. Nothing can be edited meanwhile. */
    data class Spawning(val type: DecorType, val id: String) : DecorMode
    /**
     * Headset round (2026-12-03): one placed item was tapped. It shows its rotate bar and one Take back button.
     * This is not an edit session: a move or a turn is saved when it is released, as for a core plant, whether
     * the item is selected or not. [busy] while Take back is being saved.
     */
    data class Selected(val type: DecorType, val id: String, val busy: Boolean = false, val error: String? = null) : DecorMode
}

/** Headset round: what a tap on a placed item does. Pure. */
object DecorSelect {
    /** The Take back button floats this far above the item's top (metres) and is this wide (its canvas is 760 x 160). */
    const val BUTTON_LIFT_M = 0.08f
    const val BUTTON_WIDTH_M = 0.20f
    /** A tap on [id] shows its controls: nothing is selected, or another item is (and no work is in flight). */
    fun selects(mode: DecorMode, id: String) = when (mode) {
        DecorMode.Idle -> true
        is DecorMode.Spawning -> false
        is DecorMode.Selected -> mode.id != id && !mode.busy
    }
    /** A tap on [id] hides its controls again: it is the selected item. */
    fun hides(mode: DecorMode, id: String) = mode is DecorMode.Selected && mode.id == id && !mode.busy
    /** An item can be grabbed and moved directly, selected or not, unless work is in flight. */
    fun movable(mode: DecorMode) = when (mode) {
        DecorMode.Idle -> true
        is DecorMode.Spawning -> false
        is DecorMode.Selected -> !mode.busy
    }
}

/** v1.1 Magic Door: where a door's buttons float. Pure. */
object DoorHud {
    /** The Magic Door's "Enter" and "Take back" side by side, and the house door's one "Back to room", in metres. */
    const val TWO_BUTTONS_M = 0.44f
    const val HOUSE_BUTTON_M = 0.36f
    /** In front of the door by this much, and this far above the door's middle (the root of a 2 m door is 1 m up). */
    const val FRONT_M = 0.30f
    const val ABOVE_ROOT_M = 0.25f
    /** Bottom-centre of the buttons of the door at [root], on the side of the player's [head] (the door's +z side when the head is unknown). */
    fun inFront(root: com.ivory.magicgardenspatial.domain.model.PotVector, head: com.ivory.magicgardenspatial.domain.model.PotVector?): com.ivory.magicgardenspatial.domain.model.PotVector {
        var dx = 0f; var dz = 1f
        if (head != null && head.x.isFinite() && head.z.isFinite()) {
            val x = head.x - root.x; val z = head.z - root.z; val n = kotlin.math.sqrt(x * x + z * z)
            if (n.isFinite() && n >= 0.05f) { dx = x / n; dz = z / n }
        }
        return com.ivory.magicgardenspatial.domain.model.PotVector(root.x + dx * FRONT_M, root.y + ABOVE_ROOT_M, root.z + dz * FRONT_M)
    }
    /** Round 7: the Magic Door's buttons are just above its top (not over its arch): this far above the top. */
    const val ABOVE_TOP_M = 0.06f
    /** Bottom-centre of the buttons of the Magic Door at [root]: over the middle of the door, [ABOVE_TOP_M] above its top. */
    fun aboveTop(root: com.ivory.magicgardenspatial.domain.model.PotVector) = com.ivory.magicgardenspatial.domain.model.PotVector(root.x,
        root.y + com.ivory.magicgardenspatial.domain.decor.MagicDoorSize.TOP_ABOVE_ROOT_M + ABOVE_TOP_M, root.z)
    /** The house door's button: in front of the door in the house wall (clear of the model's door frame, 0.13 m), at hand height. */
    val house: com.ivory.magicgardenspatial.domain.model.PotVector get() = com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.let {
        com.ivory.magicgardenspatial.domain.model.PotVector(it.DOOR_X, 1.25f, it.HOUSE_Z - 0.20f) }
}

sealed interface InventoryCard {
    /** Capacity item: [placed] strokes of [capacity]. */
    data class Ivy(val placed: Int, val capacity: Int, val canDraw: Boolean, val canErase: Boolean) : InventoryCard
    /** Seed item: [seeds] granted in total, [placed] of them standing in the garden. */
    data class Item(val type: DecorType, val seeds: Int, val placed: Int, val canPlace: Boolean, val canTakeBack: Boolean,
        /** The garden holds as many of this item as it may (Grass Patch: 12), although some are left in the Inventory. */
        val full: Boolean = false) : InventoryCard {
        val available: Int get() = (seeds - placed).coerceAtLeast(0)
    }
    /** An item the reward table still holds. Its name is not revealed. */
    data object Locked : InventoryCard
}

/** Pure Inventory text. Names and lines match the reward popup. Draft copy (the user may replace it). */
object InventoryCopy {
    // v1.1 localization: every text is read in the current language (Str); the English is in Str.kt.
    val TITLE: String get() = Str.INVENTORY.text()
    val OPEN: String get() = Str.INVENTORY.text()
    val CLOSE: String get() = Str.CLOSE.text()
    val DRAW: String get() = Str.DRAW.text()
    val ERASE: String get() = Str.ERASE.text()
    val PLACE: String get() = Str.PLACE.text()
    val TAKE_BACK: String get() = Str.TAKE_BACK.text()
    val PLACE_HERE: String get() = Str.PLACE_HERE.text()
    val CANCEL: String get() = Str.CANCEL.text()
    val DONE: String get() = Str.DONE.text()
    val IVY_NAME: String get() = Str.MAGIC_IVY.text()
    val IVY_LINE: String get() = Str.IVY_LINE.text()
    val LOCKED_NAME: String get() = Str.LOCKED_NAME.text()
    val EMPTY_NAME: String get() = Str.EMPTY_NAME.text()
    val LOCKED_LINE: String get() = Str.LOCKED_LINE.text()
    val BLOCKED: String get() = Str.INVENTORY_BLOCKED.text()
    val IDLE_HINT: String get() = Str.IDLE_HINT.text()
    val BUSY_HINT: String get() = Str.BUSY_HINT.text()
    val CONFIRM: String get() = Str.CONFIRM.text()
    /** The tray's line for a decoration: how to place and how to edit. */
    val ITEM_HINT: String get() = Str.ITEM_HINT.text()
    val ITEM_NONE_LEFT: String get() = Str.ITEM_NONE_LEFT.text()
    /** The slot's badge and line when the garden holds as many of an item as it may. */
    val FULL_BADGE: String get() = Str.FULL_BADGE.text()
    val ITEM_FULL: String get() = Str.ITEM_FULL.text()
    const val CONFIRM_DESCRIPTION = "Confirm item placement"
    const val CANCEL_DESCRIPTION = "Cancel item edit"
    const val TAKE_BACK_DESCRIPTION = "Take item back to Inventory"
    val SAVE_FAILED: String get() = Str.SAVE_FAILED.text()
    /** The Take back button after a failed save. */
    val TAKE_BACK_RETRY: String get() = Str.TRY_AGAIN.text()
    /** A wall item was asked for and no wall is in front of the player. Nothing is placed. */
    val NO_WALL: String get() = Str.NO_WALL.text()
    val NO_WALL_ACCESS: String get() = Str.NO_WALL_ACCESS.text()

    fun name(type: DecorType) = when (type) {
        DecorType.MushroomCluster -> Str.MUSHROOM_CLUSTER.text(); DecorType.GrassPatch -> Str.GRASS_PATCH.text(); DecorType.MoonbellLantern -> Str.MOONBELL_LANTERN.text()
        DecorType.MagicDoor -> Str.MAGIC_DOOR.text(); DecorType.Meadow -> Str.MEADOW.text()
    }
    /** v1.1 Magic Door: the two buttons that go through a door. */
    val DOOR_ENTER: String get() = Str.DOOR_ENTER.text()
    val DOOR_BACK: String get() = Str.DOOR_BACK.text()
    const val DOOR_ENTER_DESCRIPTION = "Enter the Immersive Garden"
    const val DOOR_BACK_DESCRIPTION = "Back to the room garden"
    fun line(type: DecorType) = when (type) {
        DecorType.MushroomCluster -> Str.MUSHROOM_LINE.text()
        DecorType.GrassPatch -> Str.GRASS_LINE.text()
        DecorType.MoonbellLantern -> Str.LANTERN_LINE.text()
        DecorType.MagicDoor -> Str.DOOR_LINE.text()
        DecorType.Meadow -> Str.MEADOW_LINE.text()
    }
    /** The line under a decoration's name in the tray. */
    fun hint(card: InventoryCard.Item) = when {
        card.full -> ITEM_FULL
        card.available > 0 -> ITEM_HINT
        else -> ITEM_NONE_LEFT
    }

    fun slotName(card: InventoryCard) = when (card) {
        is InventoryCard.Ivy -> IVY_NAME
        is InventoryCard.Item -> name(card.type)
        InventoryCard.Locked -> LOCKED_NAME
    }

    /** The small number on a slot: strokes drawn of the capacity, or seeds left of the seeds owned. None on a sleeping seed. */
    fun badge(card: InventoryCard): String? = when (card) {
        is InventoryCard.Ivy -> if (card.capacity <= 0) null else "${card.placed}/${card.capacity}"
        is InventoryCard.Item -> if (card.full) FULL_BADGE else "${card.available}/${card.seeds}"
        InventoryCard.Locked -> null
    }

    fun count(card: InventoryCard.Ivy) = if (card.capacity <= 0) Str.IVY_LOCKED.text() else Str.IVY_PLACED_COUNT.text(card.placed, card.capacity)
    fun count(card: InventoryCard.Item): String {
        val grass = card.type == DecorType.GrassPatch
        // A Meadow and a Magic Door are not seeds: only a number.
        val plain = card.type == DecorType.MagicDoor || card.type == DecorType.Meadow
        fun seeds(n: Int) = if (plain) Str.ITEMS_LEFT.text(n) else if (grass) (if (n == 1) Str.PATCH_ONE.text() else Str.PATCHES_MANY.text(n)) else if (n == 1) Str.SEED_ONE.text() else Str.SEEDS_MANY.text(n)
        return when {
            card.seeds <= 0 -> if (grass) Str.NO_PATCHES.text() else Str.NO_SEEDS.text()
            card.available == 0 -> if (card.placed == 1) Str.PLACED_ONE.text() else Str.PLACED_ALL.text(card.placed)
            card.placed == 0 -> seeds(card.available)
            else -> Str.COUNT_WITH_PLACED.text(seeds(card.available), card.placed)
        }
    }
}

object InventoryPresentation {
    /** The reward that fills this slot; null for a sleeping seed. */
    fun item(card: InventoryCard): RewardItem? = when (card) {
        is InventoryCard.Ivy -> RewardItem.MagicIvy
        // Grass patches come with a claim's popup as an extra line, not as its item: their dot follows `newDecor`.
        is InventoryCard.Item -> when (card.type) { DecorType.MushroomCluster -> RewardItem.MushroomCluster; DecorType.MoonbellLantern -> RewardItem.MoonbellLantern
            DecorType.GrassPatch, DecorType.MagicDoor, DecorType.Meadow -> null }
        InventoryCard.Locked -> null
    }
    /**
     * A slot carries the red dot while its reward's popup was confirmed and the Inventory was not closed since;
     * a decoration of which the profile owns more ([newDecor]) keeps it until that slot is opened.
     */
    fun isNew(card: InventoryCard, fresh: Set<RewardItem>, newDecor: Set<DecorType> = emptySet()): Boolean =
        item(card)?.let { it in fresh } == true || (card is InventoryCard.Item && card.type in newDecor)
    /** The slot selected when the tray opens: the first with a new item, else the first. */
    fun defaultSelection(cards: List<InventoryCard>, fresh: Set<RewardItem>, newDecor: Set<DecorType> = emptySet()): Int =
        cards.indexOfFirst { isNew(it, fresh, newDecor) }.takeIf { it >= 0 } ?: 0

    /**
     * The tools canvas is shown only inside an Ivy mode (the Ivy tool bar) or as the one Take back button above
     * the item that was tapped. At rest there is none.
     */
    fun toolsShown(ivyEditing: Boolean, mode: DecorMode) = ivyEditing || mode is DecorMode.Selected

    /**
     * The Inventory entry (in the system menu) is there from the start (owner decision, 2026-12-05): every profile
     * owns a Magic Door, so there is always something in it. Until then it arrived with Magic Ivy; the ledger's
     * `inventory` feature is still granted by that stage and is no longer read here. Nothing is saved for this.
     */
    @Suppress("UNUSED_PARAMETER")
    fun barShown(progression: PlantProgressionState, ivyRevealed: Boolean, ivyStrokes: Int) = true

    /**
     * @param tablePlants every plant the current reward table can unlock: an item with no stage has no card.
     * @param ready the garden is loaded and no profile operation runs.
     * @param idle no placement or take-back is in progress.
     * @param grass Grass Patches this profile owns (see `GrassPatches.granted`); 0 = no Grass Patch slot.
     * @param grassReady the garden can show a Grass Patch or a Meadow now (their art is loaded).
     * @param doors Magic Doors this profile owns here (see `DerivedItems`); 0 = no slot.
     * @param ivyStrokes the records in this garden's Ivy file: only whether the Magic Ivy slot exists.
     * @param ivyHeld the strokes this garden holds against the capacity now (the ones the oldest-first rule counts:
     *   `IvyPlantingUiState.paths`). Final fix 2026-12-06: the count shown was the file's record count held to the
     *   capacity; a room file also keeps parked and unresolved (hidden) records, which never count and are never
     *   deleted, so the room's count stuck at the capacity whatever was drawn or erased.
     */
    fun cards(progression: PlantProgressionState, ivyRevealed: Boolean, ivyStrokes: Int, decor: DecorState,
        tablePlants: Set<PlantTypeId>, ready: Boolean, idle: Boolean = true, grass: Int = 0, grassReady: Boolean = true,
        doors: Int = 0, ivyHeld: Int = ivyStrokes): List<InventoryCard> {
        val owned = GrassPatches.seeds(progression.seedQuantities, grass, doors)
        val cards = mutableListOf<InventoryCard>()
        val ivyOwned = PlantTypes.MagicIvy in progression.unlockedPlants && ivyRevealed
        if (ivyOwned || ivyStrokes > 0) cards += InventoryCard.Ivy(ivyHeld.coerceIn(0, maxOf(progression.ivyCapacity, 0)),
            if (ivyOwned) progression.ivyCapacity else 0, ready && idle && ivyOwned && IvyCapacityPolicy.canPlant(progression), ready && idle)
        var locked = false
        for (type in DecorType.entries) {
            // A ledger item has a slot once its plant is unlocked; the Grass Patch (not a ledger plant) once one is owned.
            val has = when (type) {
                DecorType.GrassPatch -> grass > 0; DecorType.Meadow -> false; DecorType.MagicDoor -> doors > 0
                else -> type.plant in progression.unlockedPlants
            }
            if (has) {
                val records = decor.snapshot.records
                val seeds = owned[type.plant] ?: 0
                val placed = DecorRules.shown(owned, records).count { it.type == type }
                val usable = ready && idle && decor.editable && (type != DecorType.GrassPatch || grassReady)
                cards += InventoryCard.Item(type, seeds, placed, usable && DecorRules.canPlace(owned, records, type),
                    usable && placed > 0,
                    full = DecorRules.available(owned, records, type) > 0 && DecorRules.full(records, type))
            } else if (type.plant in tablePlants) locked = true
        }
        if (locked) cards += InventoryCard.Locked
        return cards
    }

    fun blocked(decor: DecorState): String? = InventoryCopy.BLOCKED.takeIf { decor.loaded && decor.error != null }
}
