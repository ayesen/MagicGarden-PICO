package com.ivory.magicgardenspatial.domain.onboarding

import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.decor.GrassPatches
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

enum class RewardItem { TodoTree, PomodoroPlant, MagicIvy, IvyCapacity, MushroomCluster, MoonbellLantern }

/** One "You received ..." popup. In memory only: a restart shows no popup and withholds nothing. */
data class RewardNotice(val id: Long, val stageId: String, val item: RewardItem, val amount: Int = 0, val readyAtMs: Long = 0,
    /** Grass Patches this claim added to what the profile owns (worked out, see [GrassPatches]); shown as an extra line. */
    val grass: Int = 0) {
    /** Decorations of which the profile owns more after this claim: their Inventory slots get a red dot. */
    val decor: Set<DecorType> get() = buildSet {
        if (item == RewardItem.MushroomCluster) add(DecorType.MushroomCluster)
        if (item == RewardItem.MoonbellLantern) add(DecorType.MoonbellLantern)
        if (grass > 0) add(DecorType.GrassPatch)
    }
    /** The plant that stays out of the scene until Confirm; null for a capacity-only reward. */
    val plant: PlantTypeId? get() = when (item) {
        RewardItem.TodoTree -> PlantTypes.ToDoTree
        RewardItem.PomodoroPlant -> PlantTypes.PomodoroPlant
        RewardItem.MagicIvy -> PlantTypes.MagicIvy
        RewardItem.IvyCapacity -> null
        // A decorative item waits in the Inventory; nothing is withheld from the scene.
        RewardItem.MushroomCluster, RewardItem.MoonbellLantern -> null
    }

    companion object {
        /**
         * The one popup a granted stage shows: its plant unlock, else its seed grant, else its Ivy capacity
         * change. For a decorative item the amount is the number of seeds the stage grants (0 = none).
         */
        fun item(rewards: List<PlantReward>): Pair<RewardItem, Int>? {
            val plant = rewards.filterIsInstance<PlantReward.UnlockPlant>().firstOrNull()?.type
            fun seeds(type: PlantTypeId) = rewards.filterIsInstance<PlantReward.GrantSeeds>().filter { it.type == type }.sumOf { it.quantity }
            return when {
                plant == PlantTypes.MushroomCluster -> RewardItem.MushroomCluster to seeds(PlantTypes.MushroomCluster)
                plant == PlantTypes.MoonbellLantern -> RewardItem.MoonbellLantern to seeds(PlantTypes.MoonbellLantern)
                plant == null && seeds(PlantTypes.MoonbellLantern) > 0 -> RewardItem.MoonbellLantern to seeds(PlantTypes.MoonbellLantern)
                plant == null && seeds(PlantTypes.MushroomCluster) > 0 -> RewardItem.MushroomCluster to seeds(PlantTypes.MushroomCluster)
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
    val giftError: String? = null,
    /** v1.1 red dots, in memory only: Inventory items whose popup was confirmed and whose slot was not looked at yet. */
    val fresh: Set<RewardItem> = emptySet(),
    /** The Inventory was not opened since the last confirmed popup that brought an item (dot on the system button). */
    val unseen: Boolean = false,
    /**
     * Decorations whose owned count rose with a confirmed popup and whose Inventory slot was not opened since.
     * In memory only; display only.
     */
    val newDecor: Set<DecorType> = emptySet()) {
    /** The red dot on the system button and on the menu's Inventory entry. */
    val dot: Boolean get() = unseen || newDecor.isNotEmpty()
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

    /** Grass Patches the profile owns now. Read only: the count is worked out from the gift receipt and the claimed stages. */
    private fun grassNow(): Int = GrassPatches.granted(!giftPendingNow(), rewards.state.value.claimedStageIds.size)
    @Volatile private var grassBefore: Int? = null

    /** Before a ledger claim: keep the stage's plant hidden so it cannot flash in ahead of its popup. */
    fun begin(stage: PlantRewardStage?) {
        val plants = stage?.rewards.orEmpty().filterIsInstance<PlantReward.UnlockPlant>().map { it.type }.toSet() - PlantTypes.MushroomCluster - PlantTypes.MoonbellLantern
        grassBefore = grassNow()
        if (plants.isNotEmpty()) mutable.update { it.copy(claiming = it.claiming + plants) }
    }

    /** The ledger answered. Only a Granted claim creates a popup; anything else just releases the hold. */
    fun finish(result: PlantRewardClaimResult?, popupDelayMs: Long) {
        val granted = result as? PlantRewardClaimResult.Granted
        // Patches added by this claim: the worked-out count after it minus the count noted in [begin].
        val grass = grassBefore?.takeIf { granted != null }?.let { (grassNow() - it).coerceAtLeast(0) } ?: 0
        grassBefore = null
        mutable.update { current ->
            val item = granted?.let { RewardNotice.item(it.rewards) }
            current.copy(claiming = emptySet(), notices = if (granted == null || item == null) current.notices else
                current.notices + RewardNotice(ids.incrementAndGet(), granted.stageId, item.first, item.second, clock() + popupDelayMs, grass))
        }
    }

    /**
     * The stage-0 claim. The receipt is saved before anything is shown; a failed save changes nothing
     * and can be retried. Returns true only when the receipt is durable.
     */
    suspend fun claimGift(popupDelayMs: Long): Boolean {
        if (!giftPendingNow()) return false
        val before = grassNow()
        mutable.update { it.copy(claiming = it.claiming + PlantTypes.ToDoTree, giftError = null) }
        val saved = onboarding.claimTodoGift()
        val grass = if (saved) (grassNow() - before).coerceAtLeast(0) else 0
        mutable.update { current ->
            if (saved) current.copy(claiming = current.claiming - PlantTypes.ToDoTree,
                notices = current.notices + RewardNotice(ids.incrementAndGet(), TodoTreeGift.stageId, RewardItem.TodoTree, 0, clock() + popupDelayMs, grass))
            else current.copy(claiming = current.claiming - PlantTypes.ToDoTree, giftError = com.ivory.magicgardenspatial.domain.text.Str.GIFT_SAVE_FAILED.text())
        }
        return saved
    }

    fun confirm(id: Long) = mutable.update { current ->
        val notice = current.notices.firstOrNull { it.id == id }
        val item = notice?.item?.takeIf { it in inventoryItems }
        // The Inventory is there from the start (2026-12-05), so every decoration's slot can carry its dot.
        val decor = notice?.decor.orEmpty()
        current.copy(notices = current.notices.filterNot { notice -> notice.id == id },
            fresh = if (item == null) current.fresh else current.fresh + item, unseen = current.unseen || item != null,
            newDecor = current.newDecor + decor)
    }

    /** The player opened a decoration's Inventory slot (tapped it, or left it after it was the selected one): its dot goes. */
    fun slotOpened(type: DecorType) = mutable.update { if (type in it.newDecor) it.copy(newDecor = it.newDecor - type) else it }

    /** The player opened the Inventory: the dot on the system button and on the menu's Inventory entry goes. */
    fun inventoryOpened() = mutable.update { if (it.unseen) it.copy(unseen = false) else it }
    /** The player closed the Inventory: its slots have been seen, their dots go. */
    fun inventoryClosed() = mutable.update { if (it.fresh.isEmpty() && !it.unseen) it else it.copy(fresh = emptySet(), unseen = false) }

    companion object {
        /** Rewards that put something new to use or place into the Inventory. */
        val inventoryItems: Set<RewardItem> = setOf(RewardItem.MagicIvy, RewardItem.MushroomCluster, RewardItem.MoonbellLantern)
        private val owners = Collections.synchronizedMap(IdentityHashMap<ProductivityRewards, RewardDelivery>())
        /** The delivery of the profile that owns [rewards]; null for a ledger without one (tests, tools). */
        fun of(rewards: ProductivityRewards): RewardDelivery? = owners[rewards]
        fun bind(rewards: ProductivityRewards, delivery: RewardDelivery) { owners[rewards] = delivery }
        fun unbind(rewards: ProductivityRewards) { owners.remove(rewards) }
    }
}
