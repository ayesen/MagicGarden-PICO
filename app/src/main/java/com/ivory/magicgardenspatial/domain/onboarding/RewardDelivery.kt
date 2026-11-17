package com.ivory.magicgardenspatial.domain.onboarding

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.TaskStatus
import com.ivory.magicgardenspatial.domain.todo.TodoTaskState
import com.ivory.magicgardenspatial.domain.todo.TodoTaskStore
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.*

/**
 * The free To-Do Tree is "stage 0": it sits in front of the reward ledger and is never part of it.
 * The ledger owns the To-Do Tree from the start (unchanged); only its delivery waits for the player's
 * first Claim Seed. The receipt is the guide flag `todoSeedPlanted`.
 */
object TodoTreeGift {
    /** Display/claim identity; never a ledger stage ID and never passed to `claimReward`. */
    val stageId: String = MagicTreeFirstLaunch.freeTodoTreeSeed.grantId

    /**
     * Pure and fail-open: any doubt means "already delivered" (tree visible, no gift). Only a profile
     * classified fresh, with no claimed stage and no task, still has the gift waiting. Skipping the
     * tour does not remove it.
     */
    fun pending(flags: OnboardingFlags?, progression: PlantProgressionState, progressionAvailable: Boolean,
        tasks: TodoTaskState): Boolean =
        flags != null && flags.origin == OnboardingOrigin.Fresh && !flags.todoSeedPlanted &&
            progressionAvailable && progression.claimedStageIds.isEmpty() &&
            (tasks.status == TaskStatus.Loading || (tasks.status == TaskStatus.Ready && tasks.totalCount == 0))
}

enum class RewardItem { TodoTree, PomodoroPlant, MagicIvy, IvyCapacity }

/** One "You received ..." popup. In memory only: a restart shows no popup and withholds nothing. */
data class RewardNotice(val id: Long, val stageId: String, val item: RewardItem, val amount: Int = 0, val readyAtMs: Long = 0) {
    /** The plant that stays out of the scene until Confirm; null for a capacity-only reward. */
    val plant: PlantTypeId? get() = when (item) {
        RewardItem.TodoTree -> PlantTypes.ToDoTree
        RewardItem.PomodoroPlant -> PlantTypes.PomodoroPlant
        RewardItem.MagicIvy -> PlantTypes.MagicIvy
        RewardItem.IvyCapacity -> null
    }

    companion object {
        /** The one popup a granted stage shows: its plant unlock, else its Ivy capacity change. */
        fun item(rewards: List<PlantReward>): Pair<RewardItem, Int>? {
            val plant = rewards.filterIsInstance<PlantReward.UnlockPlant>().firstOrNull()?.type
            return when {
                plant == PlantTypes.PomodoroPlant -> RewardItem.PomodoroPlant to 0
                plant == PlantTypes.MagicIvy -> RewardItem.MagicIvy to 0
                plant == PlantTypes.ToDoTree -> RewardItem.TodoTree to 0
                else -> rewards.firstNotNullOfOrNull { reward ->
                    when (reward) {
                        is PlantReward.AddMagicIvyCapacity -> RewardItem.IvyCapacity to reward.amount
                        is PlantReward.UpgradeMagicIvyCapacity, is PlantReward.SetMagicIvyCapacity -> RewardItem.IvyCapacity to 0
                        else -> null
                    }
                }
            }
        }
    }
}

data class RewardDeliveryState(val notices: List<RewardNotice> = emptyList(), val claiming: Set<PlantTypeId> = emptySet(),
    val giftError: String? = null) {
    /** Owned, but kept out of the scene until the player confirms the popup (or the app restarts). */
    val withheld: Set<PlantTypeId> get() = claiming + notices.mapNotNull { it.plant }
    val busy: Boolean get() = notices.isNotEmpty() || claiming.isNotEmpty()
}

/**
 * Presentation-only delivery of rewards the ledger has already granted: the stage-0 gift and the
 * reveal-after-Confirm hold. It never charges, claims or unlocks in the ledger. Its only durable write
 * is the gift receipt in the guide file.
 */
class RewardDelivery(private val rewards: ProductivityRewards, private val onboarding: OnboardingStore,
    private val tasks: TodoTaskStore, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutable = MutableStateFlow(RewardDeliveryState())
    val state: StateFlow<RewardDeliveryState> = mutable.asStateFlow()
    private val ids = AtomicLong()

    fun giftPendingNow(): Boolean =
        TodoTreeGift.pending(onboarding.state.value, rewards.state.value, rewards.storageError.value == null, tasks.state.value)
    val giftPending: Flow<Boolean> = combine(onboarding.state, rewards.state, rewards.storageError, tasks.state) { flags, progression, error, list ->
        TodoTreeGift.pending(flags, progression, error == null, list)
    }.distinctUntilChanged()

    fun now(): Long = clock()

    /** Before a ledger claim: keep the stage's plant hidden so it cannot flash in ahead of its popup. */
    fun begin(stage: PlantRewardStage?) {
        val plants = stage?.rewards.orEmpty().filterIsInstance<PlantReward.UnlockPlant>().map { it.type }.toSet()
        if (plants.isNotEmpty()) mutable.update { it.copy(claiming = it.claiming + plants) }
    }

    /** The ledger answered. Only a Granted claim creates a popup; anything else just releases the hold. */
    fun finish(result: PlantRewardClaimResult?, popupDelayMs: Long) = mutable.update { current ->
        val granted = result as? PlantRewardClaimResult.Granted
        val item = granted?.let { RewardNotice.item(it.rewards) }
        current.copy(claiming = emptySet(), notices = if (granted == null || item == null) current.notices else
            current.notices + RewardNotice(ids.incrementAndGet(), granted.stageId, item.first, item.second, clock() + popupDelayMs))
    }

    /**
     * The stage-0 claim. The receipt is saved before anything is shown; a failed save changes nothing
     * and can be retried. Returns true only when the receipt is durable.
     */
    suspend fun claimGift(popupDelayMs: Long): Boolean {
        if (!giftPendingNow()) return false
        mutable.update { it.copy(claiming = it.claiming + PlantTypes.ToDoTree, giftError = null) }
        val saved = onboarding.claimTodoGift()
        mutable.update { current ->
            if (saved) current.copy(claiming = current.claiming - PlantTypes.ToDoTree,
                notices = current.notices + RewardNotice(ids.incrementAndGet(), TodoTreeGift.stageId, RewardItem.TodoTree, 0, clock() + popupDelayMs))
            else current.copy(claiming = current.claiming - PlantTypes.ToDoTree, giftError = "The gift could not be saved. Try again.")
        }
        return saved
    }

    fun confirm(id: Long) = mutable.update { it.copy(notices = it.notices.filterNot { notice -> notice.id == id }) }

    companion object {
        private val owners = Collections.synchronizedMap(IdentityHashMap<ProductivityRewards, RewardDelivery>())
        /** The delivery of the profile that owns [rewards]; null for a ledger without one (tests, tools). */
        fun of(rewards: ProductivityRewards): RewardDelivery? = owners[rewards]
        fun bind(rewards: ProductivityRewards, delivery: RewardDelivery) { owners[rewards] = delivery }
        fun unbind(rewards: ProductivityRewards) { owners.remove(rewards) }
    }
}
