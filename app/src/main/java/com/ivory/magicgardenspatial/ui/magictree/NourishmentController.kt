package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery
import com.ivory.magicgardenspatial.domain.onboarding.TodoTreeGift
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlin.coroutines.CoroutineContext

/** Explicit claim adapter. No energy, reward or persistence state is duplicated here. */
class NourishmentController(val rewards: ProductivityRewards, private val io: CoroutineContext = Dispatchers.IO) {
    private val mutex=Mutex()
    private val mutableBusy=MutableStateFlow(false)
    val busy=mutableBusy.asStateFlow()

    /** Capture the DISPLAYED stage ID; a delayed callback must never claim a newly filled next stage. */
    suspend fun claim(expectedStageId: String): PlantRewardClaimResult? {
        if(!mutex.tryLock()) return null
        mutableBusy.value=true
        return try {
            // Finish an accepted durable transaction even if navigation disposes this panel.
            // v1.1 audio: the claim sound follows the answer; it changes nothing.
            withContext(NonCancellable+io) {
                val delivery=RewardDelivery.of(rewards)
                val owner=System.identityHashCode(rewards).toString()
                if(expectedStageId==TodoTreeGift.stageId) {
                    // Stage 0 (5B revision): the free To-Do Tree. Never reaches the ledger; the durable
                    // receipt is saved first, then the same celebration plays.
                    if(delivery?.claimGift(POPUP_DELAY_MS)==true) {
                        RuneSeedCelebrations.granted(owner,expectedStageId)
                        PlantRewardClaimResult.Granted(expectedStageId,emptyList())
                    } else PlantRewardClaimResult.StorageUnavailable
                } else {
                    // The stage's plant stays out of the scene from before the ledger publishes the
                    // unlock until the player confirms the popup. Display only; the ledger is unchanged.
                    delivery?.begin(rewards.state.value.currentStage?.takeIf {it.id==expectedStageId})
                    var result:PlantRewardClaimResult?=null
                    try {
                        result=rewards.claimReward(expectedStageId)
                        // Visual only (Phase D): the seed celebration plays after a Granted claim, once per stage.
                        if(result is PlantRewardClaimResult.Granted) RuneSeedCelebrations.granted(owner,result.stageId)
                        result
                    } finally { delivery?.finish(result,POPUP_DELAY_MS) }
                }
            }.also {com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.claimed(it)}
        } finally { mutableBusy.value=false; mutex.unlock() }
    }
    companion object {
        /** The popup follows the seed celebration (default timeline) by a short beat. */
        val POPUP_DELAY_MS:Long=RuneSeedMotion.Timeline.Default.duration+300
    }
}
