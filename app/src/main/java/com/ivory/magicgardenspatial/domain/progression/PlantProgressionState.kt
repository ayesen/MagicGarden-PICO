package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.domain.bottle.MagicBottleState
import java.util.Collections

/** One immutable publication contains both the active bottle and all granted progression data. */
class PlantProgressionState internal constructor(
    val bottle: MagicBottleState?, val currentStage: PlantRewardStage?,
    plants: Set<PlantTypeId>, features: Set<FeatureId>, val ivyCapacity: Int, claimedStages: Set<String>,
    claimedRewards: List<PlantRewardStage> = emptyList(), seeds: Map<PlantTypeId,Int> = mapOf(PlantTypes.ToDoTree to 1),
) {
    val unlockedPlants: Set<PlantTypeId> = Collections.unmodifiableSet(plants.toSet())
    val unlockedFeatures: Set<FeatureId> = Collections.unmodifiableSet(features.toSet())
    val claimedStageIds: Set<String> = Collections.unmodifiableSet(claimedStages.toSet())
    val claimedRewards: List<PlantRewardStage> = Collections.unmodifiableList(claimedRewards.toList())
    val seedQuantities: Map<PlantTypeId,Int> = Collections.unmodifiableMap(seeds.toMap())
    val tutorialCompleted: Boolean get() = FixedTutorial.Pomodoro.id in claimedStageIds
    val completed: Boolean get() = currentStage == null
    init {
        require((bottle == null) == (currentStage == null))
        require(bottle == null || bottle.requiredEnergy == currentStage?.requiredEnergy)
        require(ivyCapacity == 0 || ivyCapacity in IvyRewardCapacity.Initial..IvyRewardCapacity.AbsoluteMaximum)
        require((PlantTypes.MagicIvy in unlockedPlants) == (ivyCapacity >= IvyRewardCapacity.Initial))
    }
}

sealed interface PlantRewardClaimResult {
    data object StorageUnavailable : PlantRewardClaimResult
    data class Granted(val stageId: String, val rewards: List<PlantReward>) : PlantRewardClaimResult
    data object NotFull : PlantRewardClaimResult
    data object AlreadyClaimed : PlantRewardClaimResult
    data object StageMismatch : PlantRewardClaimResult
    data object Completed : PlantRewardClaimResult
}
