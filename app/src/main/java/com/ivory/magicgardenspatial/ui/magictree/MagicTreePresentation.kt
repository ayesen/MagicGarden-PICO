package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.progression.*
import java.util.Collections

enum class MagicTreePhase { Nourishing, RewardReady, ProgressionComplete, Unavailable }
enum class HollowGlowState { Off, RewardReady }

/** Fill is 0..1 within one of ten visual segments, ordered 0..9; no mesh/angular convention yet. */
class RuneSegment internal constructor(val index: Int, val fillFraction: Double)

class MagicTreeRewardOffer internal constructor(stage: PlantRewardStage) {
    /** Pass this unchanged to the existing claimReward(expectedStageId) operation on an IO owner. */
    val stageId: String = stage.id
    val rewards: List<PlantReward> = stage.rewards
    val seeds: List<PlantSeedPresentation> = Collections.unmodifiableList(stage.rewards.mapNotNull { reward ->
        (reward as? PlantReward.UnlockPlant)?.let {
            PlantSeedPresentation("${stage.id}:${it.type.value}", it.type)
        }
    })
}

/** Pure read-only contract for tutorial, rune/hollow effects and seed presentation. No asset/SDK IO. */
class MagicTreePresentation private constructor(
    val currentNourishment: Int,
    val requiredNourishment: Int,
    val progressFraction: Double,
    val runeSegments: List<RuneSegment>,
    val phase: MagicTreePhase,
    val claimableReward: MagicTreeRewardOffer?,
) {
    val rewardReady: Boolean get() = phase == MagicTreePhase.RewardReady
    val hollowGlow: HollowGlowState get() = if (rewardReady) HollowGlowState.RewardReady else HollowGlowState.Off
    val claimableRewardIdentity: String? get() = claimableReward?.stageId

    companion object {
        const val RUNE_SEGMENT_COUNT = 10

        /** Future bindings pass storageError == null as progressionAvailable; never enable a failed-load claim. */
        fun from(state: PlantProgressionState, progressionAvailable: Boolean = true): MagicTreePresentation {
            val current = state.bottle?.energy ?: 0
            val required = state.bottle?.requiredEnergy ?: 0
            val fraction = if (required == 0) 0.0 else current.toDouble() / required
            val phase = when {
                !progressionAvailable -> MagicTreePhase.Unavailable
                state.completed -> MagicTreePhase.ProgressionComplete
                state.bottle?.awaitingRewardClaim == true -> MagicTreePhase.RewardReady
                else -> MagicTreePhase.Nourishing
            }
            // Integer numerators avoid rounding at exact segment boundaries (e.g. 3/5 -> six).
            val segments = List(RUNE_SEGMENT_COUNT) { index ->
                val fill = if (required == 0) 0.0 else
                    (current * RUNE_SEGMENT_COUNT - index * required).coerceIn(0, required).toDouble() / required
                RuneSegment(index, fill)
            }
            return MagicTreePresentation(current, required, fraction, Collections.unmodifiableList(segments), phase,
                if (phase == MagicTreePhase.RewardReady) MagicTreeRewardOffer(checkNotNull(state.currentStage)) else null)
        }
    }
}
