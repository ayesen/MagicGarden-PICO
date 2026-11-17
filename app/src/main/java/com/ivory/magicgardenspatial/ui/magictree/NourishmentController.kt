package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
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
            withContext(NonCancellable+io) {
                rewards.claimReward(expectedStageId).also { result ->
                    // Visual only (Phase D): the seed celebration plays after a Granted claim, once per stage.
                    if(result is PlantRewardClaimResult.Granted)
                        RuneSeedCelebrations.granted(System.identityHashCode(rewards).toString(),result.stageId)
                }
            }
        } finally { mutableBusy.value=false; mutex.unlock() }
    }
}
