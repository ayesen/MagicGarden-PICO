package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState

data class NourishmentUiState(
    val progress: String,
    val status: String,
    val claimStageId: String?,
    val canClaim: Boolean,
    val exhausted: Boolean = false,
    /** Display only: what the current stage grows. Null when nothing is on offer. */
    val nextSeed: String? = null,
    /** True while the claimable seed is the stage-0 To-Do Tree gift, not a ledger stage. */
    val gift: Boolean = false,
) {
    fun showReadyDot(expanded:Boolean)=!expanded && !exhausted && (status=="Seed Ready" || gift) && claimStageId!=null
    companion object {
        fun from(state: PlantProgressionState, storageError: String?, busy: Boolean = false,
            claimsEnabled: Boolean = true, interactive: Boolean = true,
            giftPending: Boolean = false, giftError: String? = null): NourishmentUiState {
            // Stage 0 (5B revision): the free To-Do Tree shows as a full, claimable seed in front of the ledger.
            if(giftPending && storageError==null) return NourishmentUiState("1/1",
                if(busy) "Claiming…" else giftError ?: "Seed Ready",
                com.ivory.magicgardenspatial.domain.onboarding.TodoTreeGift.stageId,
                !busy && claimsEnabled && interactive,nextSeed="To-Do Tree",gift=true)
            val tree=MagicTreePresentation.from(state,storageError==null)
            val status=when {
                storageError!=null -> "Progress unavailable"
                busy -> "Claiming…"
                tree.phase==MagicTreePhase.ProgressionComplete -> "All Rewards Claimed"
                tree.rewardReady -> "Seed Ready"
                else -> "Nourishing"
            }
            return NourishmentUiState(
                if(state.completed) "Complete" else "${tree.currentNourishment}/${tree.requiredNourishment}",
                status,tree.claimableRewardIdentity,
                tree.rewardReady && !busy && claimsEnabled && interactive,state.completed && storageError==null,
                state.currentStage?.let(::nextSeedLabel))
        }
        /** Player-facing name of a stage's main reward. Reads the pinned offer; changes no rule. */
        fun nextSeedLabel(stage: com.ivory.magicgardenspatial.domain.progression.PlantRewardStage): String {
            val rewards=stage.rewards
            val plant=rewards.filterIsInstance<com.ivory.magicgardenspatial.domain.progression.PlantReward.UnlockPlant>().firstOrNull()?.type
            return when {
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.PomodoroPlant -> "Pomodoro Plant"
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.MagicIvy -> "Magic Ivy"
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.ToDoTree -> "To-Do Tree"
                rewards.any {it is com.ivory.magicgardenspatial.domain.progression.PlantReward.AddMagicIvyCapacity ||
                    it is com.ivory.magicgardenspatial.domain.progression.PlantReward.SetMagicIvyCapacity ||
                    it is com.ivory.magicgardenspatial.domain.progression.PlantReward.UpgradeMagicIvyCapacity} -> "More Magic Ivy"
                else -> "A surprise"
            }
        }
    }
}
