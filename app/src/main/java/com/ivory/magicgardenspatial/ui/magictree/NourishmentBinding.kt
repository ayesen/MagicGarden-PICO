package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery
import com.ivory.magicgardenspatial.domain.onboarding.RewardDeliveryState
import com.ivory.magicgardenspatial.ui.magictree.components.NourishmentProgress
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/** Live nourishment view of one ledger, including the stage-0 gift of the profile that owns it. */
@Composable
internal fun rememberNourishmentUiState(rewards: ProductivityRewards, busy: Boolean,
    claimsEnabled: Boolean = true, interactive: Boolean = true): NourishmentUiState {
    val state by rewards.state.collectAsState()
    val error by rewards.storageError.collectAsState()
    val delivery=remember(rewards) { RewardDelivery.of(rewards) }
    val gift by remember(delivery) { delivery?.giftPending ?: flowOf(false) }.collectAsState(delivery?.giftPendingNow()==true)
    val held by remember(delivery) { delivery?.state ?: flowOf(RewardDeliveryState()) }.collectAsState(delivery?.state?.value ?: RewardDeliveryState())
    return NourishmentUiState.from(state,error,busy || held.claiming.isNotEmpty(),claimsEnabled,interactive,gift,held.giftError)
}

/** The existing explicit claim, as a single button for the guide's claim step. Same stage capture and guards. */
@Composable
internal fun ClaimSeedButton(rewards: ProductivityRewards) {
    val controller=remember(rewards) { NourishmentController(rewards) }
    val busy by controller.busy.collectAsState()
    val scope=rememberCoroutineScope()
    val view=rememberNourishmentUiState(rewards,busy)
    com.ivory.magicgardenspatial.ui.designsystem.MagicButton(Str.CLAIM_SEED.text(),{ view.claimStageId?.let { id -> scope.launch { controller.claim(id) } } },
        enabled=view.canClaim,compact=true,accessibilityLabel="Claim Seed")
}

/** Reparent this binding unchanged to a future tree attachment in either space. */
@Composable
internal fun NourishmentBinding(rewards: ProductivityRewards, claimsEnabled: Boolean = true,
    modifier: Modifier = Modifier, compact: Boolean = false, interactive: Boolean = true,
    allowClaimNow: ()->Boolean = { true },onCollapse:(()->Unit)?=null) {
    val controller=remember(rewards) { NourishmentController(rewards) }
    val busy by controller.busy.collectAsState()
    val scope=rememberCoroutineScope()
    val view=rememberNourishmentUiState(rewards,busy,claimsEnabled,interactive)
    NourishmentProgress(view,onClaim={ id -> if(allowClaimNow()) scope.launch { controller.claim(id) } },
        claimsEnabled=claimsEnabled,modifier=modifier,compact=compact,onCollapse=onCollapse)
}
