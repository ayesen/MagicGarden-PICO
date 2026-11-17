package com.ivory.magicgardenspatial.domain.progression

import java.util.Collections

enum class GardenPresentationSpace { SharedSpace, FullSpace }

/** Presentation identity for a future seed, not an inventory item, delivery receipt or animation. */
data class PlantSeedPresentation(val grantId: String, val plantType: PlantTypeId)

/** Design metadata only. Does not spawn, gate, move or persist any plant. */
object MagicTreeDesign {
    // Intrinsic progression host: deliberately separate from earned/saved plant unlocks.
    val MagicTree = PlantTypeId("magic_tree")
    val permanentCorePlants: Set<PlantTypeId> = Collections.unmodifiableSet(
        linkedSetOf(MagicTree, PlantTypes.ToDoTree, PlantTypes.PomodoroPlant))
    private val bothSpaces = Collections.unmodifiableSet(GardenPresentationSpace.entries.toSet())
    private val fullSpaceOnly = Collections.unmodifiableSet(setOf(GardenPresentationSpace.FullSpace))

    /** null leaves unspecified plant categories (including Ivy) under their existing behavior. */
    fun allowedSpaces(plant: PlantTypeId, decorative: Boolean = false): Set<GardenPresentationSpace>? = when {
        plant in permanentCorePlants -> bothSpaces
        decorative -> fullSpaceOnly
        else -> null
    }

    /** Magic Tree availability is intrinsic; earned unlocks retain their existing persisted IDs. */
    fun isAvailable(plant: PlantTypeId, state: PlantProgressionState): Boolean =
        plant == MagicTree || plant in state.unlockedPlants
}

/** New-game tutorial plan, NOT a per-restart seed grant or live seed-availability ledger. */
object MagicTreeFirstLaunch {
    val initiallyAvailableTree: PlantTypeId = MagicTreeDesign.MagicTree
    val freeTodoTreeSeed = PlantSeedPresentation("initial_todo_tree_seed", PlantTypes.ToDoTree)
    const val firstRewardStageId = PlantRewardConfiguration.PomodoroStageId
    const val secondRewardStageId = PlantRewardConfiguration.IvyStageId
}
