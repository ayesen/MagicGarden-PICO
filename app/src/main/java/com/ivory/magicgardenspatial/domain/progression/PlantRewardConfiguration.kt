package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.domain.bottle.MagicBottleConfig
import java.util.Collections

private fun validId(value: String) = value.matches(Regex("[a-z][a-z0-9_]{0,63}"))

data class PlantTypeId(val value: String) { init { require(validId(value)) { "Invalid plant ID" } } }
data class FeatureId(val value: String) { init { require(validId(value)) { "Invalid feature ID" } } }

object PlantTypes {
    val ToDoTree = PlantTypeId("todo_tree")
    val PomodoroPlant = PlantTypeId("pomodoro_plant")
    val MagicIvy = PlantTypeId("magic_ivy")
    /** v1.1 decorative item (Full Space, placed from the Inventory). Its seeds are counted in the ledger. */
    val MushroomCluster = PlantTypeId("mushroom_cluster")
    /** v1.1 wall item (Full Space, hung from the Inventory). Its count is the ledger's seed count. */
    val MoonbellLantern = PlantTypeId("moonbell_lantern")
    /**
     * v1.1 decorative item. Only an identity for the Inventory and the decorations file: it is not in the
     * reward registry, no table stage may name it, and its count is never in the ledger (see `GrassPatches`).
     */
    val GrassPatch = PlantTypeId("grass_patch")
    /** v1.1: like [GrassPatch], identities only; their counts are worked out (see `DerivedItems`), never in the ledger. */
    val Meadow = PlantTypeId("meadow")
    val MagicDoor = PlantTypeId("magic_door")
}
object ProgressionFeatures {
    val Inventory = FeatureId("inventory")
    val PlantCollection = FeatureId("plant_collection")
}
object IvyRewardCapacity {
    const val Initial = 2
    const val AbsoluteMaximum = 10
}

sealed interface PlantReward {
    data class GrantSeeds(val type: PlantTypeId, val quantity: Int) : PlantReward {
        init { require(quantity in 1..MAX_SEEDS_PER_TYPE) }
    }
    data class SetMagicIvyCapacity(val capacity: Int) : PlantReward {
        init { require(capacity in 2..10) }
    }
    data class AddMagicIvyCapacity(val amount: Int) : PlantReward {
        init { require(amount in 1..10) }
    }
    data class UnlockPlant(val type: PlantTypeId) : PlantReward
    data class UpgradeMagicIvyCapacity(val capacity: Int) : PlantReward {
        init { require(capacity in (IvyRewardCapacity.Initial+1)..IvyRewardCapacity.AbsoluteMaximum) { "Ivy upgrades must be 3–10" } }
    }
    data class UnlockFeature(val feature: FeatureId) : PlantReward
}

class PlantRewardStage(val id: String, val requiredEnergy: Int, rewards: List<PlantReward>) {
    val rewards: List<PlantReward> = Collections.unmodifiableList(rewards.toList())
    init {
        require(validId(id)) { "Invalid stage ID" }
        require(requiredEnergy in 1..5) { "Stage energy must be 1–5" }
        require(this.rewards.isNotEmpty()) { "A reward stage cannot be empty" }
    }
}

/** The tutorial is fixed code. Production supplies only post-tutorial stages from JSON. */
class PlantRewardConfiguration private constructor(configuredStages: List<PlantRewardStage>, val strictRegistry: Boolean) {
    /** Source-compatible legacy sequence for existing isolated fixtures; NOT the production table/fallback. */
    constructor(laterStages: List<PlantRewardStage> = emptyList()) : this(listOf(
        PlantRewardStage(IvyStageId, 2, listOf(
            PlantReward.UnlockPlant(PlantTypes.MagicIvy),
            PlantReward.UnlockFeature(ProgressionFeatures.Inventory),
            PlantReward.UnlockFeature(ProgressionFeatures.PlantCollection),
        )),
    ) + laterStages.toList(), false)
    val stages: List<PlantRewardStage> = Collections.unmodifiableList(listOf(FixedTutorial.Pomodoro) + configuredStages.toList())

    internal val bottleConfig: MagicBottleConfig
    init {
        require(stages.map { it.id }.toSet().size == stages.size) { "Duplicate reward stage ID" }
        var grants=RewardGrants.initial()
        for(stage in stages) grants=grants.apply(stage,strictRegistry)
        bottleConfig = MagicBottleConfig(stageRequirements=stages.map { it.requiredEnergy })
    }

    companion object {
        const val PomodoroStageId = "unlock_pomodoro"
        const val IvyStageId = "unlock_magic_ivy"
        fun fromRewardTable(stages: List<PlantRewardStage>) = PlantRewardConfiguration(stages,true)
    }
}

object FixedTutorial {
    val Pomodoro = PlantRewardStage(PlantRewardConfiguration.PomodoroStageId,1,
        listOf(PlantReward.UnlockPlant(PlantTypes.PomodoroPlant)))
}
