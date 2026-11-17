package com.ivory.magicgardenspatial.domain.bottle

/** Requirements from stage 3 onward; the final configured value repeats indefinitely. */
class MagicBottleConfig(laterStageRequirements: List<Int> = listOf(3, 4, 5), stageRequirements: List<Int>? = null) {
    private val later = laterStageRequirements.toList()
    private val explicit = stageRequirements?.toList()

    init {
        require(later.isNotEmpty()) { "Configure at least one later stage" }
        require(later.all { it in 1..5 }) { "Energy requirements must be between 1 and 5" }
        require(explicit == null || (explicit.isNotEmpty() && explicit.all { it in 1..5 }))
    }

    fun requiredEnergy(stage: Int): Int {
        require(stage >= 1) { "Stages start at 1" }
        explicit?.let { return it[(stage-1).coerceAtMost(it.lastIndex)] }
        return when (stage) {
            1 -> 1
            2 -> 2
            else -> later[(stage - 3).coerceAtMost(later.lastIndex)]
        }
    }
}

/** Pure, immutable progression. No reward delivery, clocks, UI or persistence. */
data class MagicBottleState(
    val rewardStage: Int = 1,
    val energy: Int = 0,
    val config: MagicBottleConfig = MagicBottleConfig(),
) {
    val requiredEnergy: Int get() = config.requiredEnergy(rewardStage)
    val awaitingRewardClaim: Boolean get() = energy == requiredEnergy

    init {
        require(rewardStage >= 1) { "Stages start at 1" }
        require(energy in 0..requiredEnergy) { "Energy must fit the current stage" }
    }

    fun addEnergy(): MagicBottleState =
        if (awaitingRewardClaim) this else copy(energy = energy + 1)

    /** Incomplete claims and the representational stage limit safely leave state unchanged. */
    fun claimReward(): MagicBottleState =
        if (!awaitingRewardClaim || rewardStage == Int.MAX_VALUE) this
        else copy(rewardStage = rewardStage + 1, energy = 0)
}
