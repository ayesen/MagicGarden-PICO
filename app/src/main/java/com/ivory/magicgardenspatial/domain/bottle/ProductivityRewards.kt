package com.ivory.magicgardenspatial.domain.bottle

import com.ivory.magicgardenspatial.domain.timer.SessionType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.ivory.magicgardenspatial.domain.progression.*

sealed interface ProductivityRewardEvent {
    data class TaskCompleted(val taskId: String) : ProductivityRewardEvent
    data class SessionEnded(val sessionId: String, val type: SessionType, val reason: EndReason) : ProductivityRewardEvent
}

enum class EndReason { Stopped, Completed }

/** One shared ledger. With a repository, every mutation is durable before publication. IO-owner API. */
class ProductivityRewards(private val configuration: PlantRewardConfiguration = PlantRewardConfiguration(),
    private val repository: ProgressionRepository? = null, initializationError: String? = null) {
    private val tasks = mutableSetOf<String>()
    private val sessions = mutableSetOf<String>()
    private val mutable = MutableStateFlow(PlantProgressionState(
        MagicBottleState(config = configuration.bottleConfig), configuration.stages.first(),
        setOf(PlantTypes.ToDoTree), emptySet(), 0, emptySet()))
    val state = mutable.asStateFlow()
    private val mutableStorageError = MutableStateFlow<String?>(null)
    val storageError = mutableStorageError.asStateFlow()
    private var loadBlocked = false
    private var retired = false

    init {
        try {
            repository?.load()?.let { saved ->
                tasks.addAll(saved.tasks); sessions.addAll(saved.sessions)
                // Keep trusted historical grants/capacity visible even if a NEW offer conflicts.
                mutable.value = saved.restore(configuration,includeNewStages=false)
                mutable.value = saved.restore(configuration)
            }
            require(initializationError==null) { initializationError ?: "Invalid reward table" }
        } catch (failure: Exception) {
            loadBlocked = true
            mutableStorageError.value = failure.message ?: "Progression could not be restored; save preserved"
        }
    }

    private fun commit(next: PlantProgressionState, nextTasks: Set<String>, nextSessions: Set<String>): Boolean {
        if (loadBlocked || retired) return false
        try {
            repository?.save(next.checkpoint(configuration, nextTasks, nextSessions))
        } catch (failure: Exception) {
            mutableStorageError.value = failure.message ?: "Progression could not be saved"
            return false
        }
        tasks.clear(); tasks.addAll(nextTasks)
        sessions.clear(); sessions.addAll(nextSessions)
        mutable.value = next
        mutableStorageError.value = null
        return true
    }

    @Synchronized fun accept(event: ProductivityRewardEvent): Boolean {
        if (loadBlocked || retired) return false
        val nextTasks = tasks.toMutableSet()
        val nextSessions = sessions.toMutableSet()
        val fresh = when (event) {
            is ProductivityRewardEvent.TaskCompleted -> event.taskId.isNotBlank() && event.taskId.length <= 1024 && nextTasks.add(event.taskId)
            is ProductivityRewardEvent.SessionEnded -> event.sessionId.isNotBlank() && event.sessionId.length <= 1024 && nextSessions.add(event.sessionId)
        }
        // Consume even while full: there is no backlog and no automatic reward claim.
        if (!fresh) return false
        val current=mutable.value
        val qualifying=current.tutorialCompleted || event is ProductivityRewardEvent.TaskCompleted
        val charged=if(qualifying) current.bottle?.addEnergy() else current.bottle
        val next = if (charged === current.bottle) current else PlantProgressionState(charged,current.currentStage,
            current.unlockedPlants,current.unlockedFeatures,current.ivyCapacity,current.claimedStageIds,
            current.claimedRewards,current.seedQuantities)
        return commit(next, nextTasks, nextSessions)
    }

    /** The expected ID makes delayed/repeated UI callbacks safe even after another stage fills. */
    @Synchronized fun claimReward(expectedStageId: String): PlantRewardClaimResult {
        if (loadBlocked || retired) return PlantRewardClaimResult.StorageUnavailable
        val current=mutable.value
        if(expectedStageId in current.claimedStageIds) return PlantRewardClaimResult.AlreadyClaimed
        val stage=current.currentStage ?: return PlantRewardClaimResult.Completed
        if(stage.id!=expectedStageId) return PlantRewardClaimResult.StageMismatch
        val bottle=checkNotNull(current.bottle)
        if(!bottle.awaitingRewardClaim) return PlantRewardClaimResult.NotFull
        val next = try {
            val grants=RewardGrants(current.unlockedPlants,current.unlockedFeatures,current.ivyCapacity,current.seedQuantities)
                .apply(stage,configuration.strictRegistry)
            val history=current.claimedRewards+stage
            val claimed=current.claimedStageIds+stage.id
            val nextStage=configuration.stages.firstOrNull {it.id !in claimed}
            if(nextStage!=null) grants.apply(nextStage,configuration.strictRegistry)
            val nextBottle=if(nextStage==null) null else bottle.copy(config=MagicBottleConfig(
                stageRequirements=history.map {it.requiredEnergy}+nextStage.requiredEnergy)).claimReward()
            PlantProgressionState(nextBottle,nextStage,grants.plants,grants.features,grants.capacity,claimed,history,grants.seeds)
        } catch(failure:IllegalArgumentException) {
            loadBlocked=true
            mutableStorageError.value=failure.message ?: "Reward table conflicts with saved grants"
            return PlantRewardClaimResult.StorageUnavailable
        }
        if (!commit(next,tasks.toSet(),sessions.toSet())) return PlantRewardClaimResult.StorageUnavailable
        return PlantRewardClaimResult.Granted(stage.id,stage.rewards)
    }

    @Synchronized fun rewardedTaskIds(): Set<String> = tasks.toSet()

    /** Lock order for profile transactions: timer -> tasks -> rewards. No UI/native calls here. */
    @Synchronized internal fun <T> developerSnapshot(block: (ProgressionCheckpoint) -> T): T {
        check(!retired && !loadBlocked && mutableStorageError.value==null) { "Progression needs recovery before developer operations" }
        return block(mutable.value.checkpoint(configuration,tasks,sessions))
    }
    @Synchronized internal fun retireForDeveloperProfile() { retired=true;mutableStorageError.value="Inactive developer profile" }
}
