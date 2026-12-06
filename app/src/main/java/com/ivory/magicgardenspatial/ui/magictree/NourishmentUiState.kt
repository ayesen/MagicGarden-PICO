package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState

/** What [NourishmentUiState.status] says, for code that must not compare a text that changes with the language. */
enum class NourishmentStatus { SeedReady, Unavailable, Claiming, AllClaimed, Nourishing, Other }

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
    /** The meaning of [status]; the text itself is in the current language. */
    val kind: NourishmentStatus = NourishmentStatus.Other,
) {
    fun showReadyDot(expanded:Boolean)=!expanded && !exhausted && (kind==NourishmentStatus.SeedReady || gift) && claimStageId!=null
    companion object {
        fun from(state: PlantProgressionState, storageError: String?, busy: Boolean = false,
            claimsEnabled: Boolean = true, interactive: Boolean = true,
            giftPending: Boolean = false, giftError: String? = null): NourishmentUiState {
            // Stage 0 (5B revision): the free To-Do Tree shows as a full, claimable seed in front of the ledger.
            if(giftPending && storageError==null) return NourishmentUiState("1/1",
                if(busy) Str.STATUS_CLAIMING.text() else giftError ?: Str.STATUS_SEED_READY.text(),
                com.ivory.magicgardenspatial.domain.onboarding.TodoTreeGift.stageId,
                !busy && claimsEnabled && interactive,nextSeed=Str.TODO_TREE.text(),gift=true,
                kind=if(busy) NourishmentStatus.Claiming else if(giftError!=null) NourishmentStatus.Other else NourishmentStatus.SeedReady)
            val tree=MagicTreePresentation.from(state,storageError==null)
            val kind=when {
                storageError!=null -> NourishmentStatus.Unavailable
                busy -> NourishmentStatus.Claiming
                tree.phase==MagicTreePhase.ProgressionComplete -> NourishmentStatus.AllClaimed
                tree.rewardReady -> NourishmentStatus.SeedReady
                else -> NourishmentStatus.Nourishing
            }
            val status=when(kind) {
                NourishmentStatus.Unavailable -> Str.STATUS_PROGRESS_UNAVAILABLE.text()
                NourishmentStatus.Claiming -> Str.STATUS_CLAIMING.text()
                NourishmentStatus.AllClaimed -> Str.STATUS_ALL_CLAIMED.text()
                NourishmentStatus.SeedReady -> Str.STATUS_SEED_READY.text()
                else -> Str.STATUS_NOURISHING.text()
            }
            return NourishmentUiState(
                if(state.completed) Str.PROGRESS_COMPLETE.text() else "${tree.currentNourishment}/${tree.requiredNourishment}",
                status,tree.claimableRewardIdentity,
                tree.rewardReady && !busy && claimsEnabled && interactive,state.completed && storageError==null,
                state.currentStage?.let(::nextSeedLabel),kind=kind)
        }
        /** Player-facing name of a stage's main reward. Reads the pinned offer; changes no rule. */
        fun nextSeedLabel(stage: com.ivory.magicgardenspatial.domain.progression.PlantRewardStage): String {
            val rewards=stage.rewards
            val plant=rewards.filterIsInstance<com.ivory.magicgardenspatial.domain.progression.PlantReward.UnlockPlant>().firstOrNull()?.type
            return when {
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.PomodoroPlant -> Str.POMODORO_PLANT.text()
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.MagicIvy -> Str.MAGIC_IVY.text()
                plant==com.ivory.magicgardenspatial.domain.progression.PlantTypes.ToDoTree -> Str.TODO_TREE.text()
                rewards.any {it is com.ivory.magicgardenspatial.domain.progression.PlantReward.AddMagicIvyCapacity ||
                    it is com.ivory.magicgardenspatial.domain.progression.PlantReward.SetMagicIvyCapacity ||
                    it is com.ivory.magicgardenspatial.domain.progression.PlantReward.UpgradeMagicIvyCapacity} -> Str.MORE_MAGIC_IVY.text()
                else -> Str.A_SURPRISE.text()
            }
        }
    }
}
