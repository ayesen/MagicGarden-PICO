package com.ivory.magicgardenspatial.ui.magictree

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.ui.magictree.components.NourishmentProgress
import kotlinx.coroutines.launch

/** Reparent this binding unchanged to a future tree attachment in either space. */
@Composable
internal fun NourishmentBinding(rewards: ProductivityRewards, claimsEnabled: Boolean = true,
    modifier: Modifier = Modifier, compact: Boolean = false, interactive: Boolean = true,
    allowClaimNow: ()->Boolean = { true },onCollapse:(()->Unit)?=null) {
    val controller=remember(rewards) { NourishmentController(rewards) }
    val state by rewards.state.collectAsState()
    val error by rewards.storageError.collectAsState()
    val busy by controller.busy.collectAsState()
    val scope=rememberCoroutineScope()
    val view=NourishmentUiState.from(state,error,busy,claimsEnabled,interactive)
    NourishmentProgress(view,onClaim={ id -> if(allowClaimNow()) scope.launch { controller.claim(id) } },
        claimsEnabled=claimsEnabled,modifier=modifier,compact=compact,onCollapse=onCollapse)
}
