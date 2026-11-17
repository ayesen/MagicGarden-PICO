package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState

data class NourishmentUiState(
    val progress: String,
    val status: String,
    val claimStageId: String?,
    val canClaim: Boolean,
    val exhausted: Boolean = false,
) {
    fun showReadyDot(expanded:Boolean)=!expanded && !exhausted && status=="Seed Ready" && claimStageId!=null
    companion object {
        fun from(state: PlantProgressionState, storageError: String?, busy: Boolean = false,
            claimsEnabled: Boolean = true, interactive: Boolean = true): NourishmentUiState {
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
                tree.rewardReady && !busy && claimsEnabled && interactive,state.completed && storageError==null)
        }
    }
}
