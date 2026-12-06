package com.ivory.magicgardenspatial.domain.onboarding

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

enum class OnboardingOrigin { Fresh, Legacy }
enum class OnboardingFinish { No, Completed, Skipped }

/**
 * Presentation-only "has seen" facts. Progress, unlocks and rewards stay in the reward ledger and the
 * task store; nothing here may grant, block or repeat a reward.
 */
data class OnboardingFlags(
    val origin: OnboardingOrigin,
    val welcomeSeen: Boolean = false,
    /**
     * Delivery receipt for the free `initial_todo_tree_seed`: the player claimed the first Magic Tree
     * seed. Not a ledger or inventory change; the ledger owns the To-Do Tree from the start.
     */
    val todoSeedPlanted: Boolean = false,
    val otherSpaceSeen: Boolean = false,
    val pomodoroIntroSeen: Boolean = false,
    val finished: OnboardingFinish = OnboardingFinish.No,
    /** The player has seen the "draw in your garden" card that follows the Magic Ivy reward. */
    val ivyIntroSeen: Boolean = false,
) {
    val active: Boolean get() = origin == OnboardingOrigin.Fresh && finished == OnboardingFinish.No

    companion object {
        val Fresh = OnboardingFlags(OnboardingOrigin.Fresh)
        /** Existing players are classified once and never see the tour. */
        val Legacy = OnboardingFlags(OnboardingOrigin.Legacy, finished = OnboardingFinish.Completed)
    }
}

/**
 * MVP B3: there is no "visit the other space" step. Testers were sent to the garden and then asked to finish
 * a task, which read as two competing instructions; the garden is introduced after the task step
 * (WhatsNext, DrawIvy). `otherSpaceSeen` is still recorded and only shortens the WhatsNext copy.
 */
/** [MeetInventory] (2026-12-05) is not a step of [OnboardingProjection]: the room garden shows it once, from its own flags (see `InventoryGuide`). */
enum class OnboardingStep { Welcome, GiftSeed, MeetTodo, AddTask, CompleteTask, Claim, MeetPomodoro, WhatsNext, DrawIvy, MeetInventory, Done }

/** Snapshot of the authoritative state the guide reads. It never writes any of it. */
data class OnboardingFacts(
    val tutorialCompleted: Boolean,
    val awaitingClaim: Boolean,
    val taskCount: Int,
    val openTaskCount: Int,
    val todoPanelOpen: Boolean,
    val progressionAvailable: Boolean = true,
    val tasksReady: Boolean = true,
    /** The stage-0 To-Do Tree gift is still waiting on the Magic Tree (see TodoTreeGift.pending). */
    val giftPending: Boolean = true,
    /** Magic Ivy is unlocked in the reward ledger. */
    val ivyUnlocked: Boolean = false,
)

object OnboardingProjection {
    /**
     * Pure. The step is recomputed from durable state, so a restart, a space switch or an activity
     * recreation shows the same step. Unreadable flags (null) fail open: no guide.
     */
    fun step(flags: OnboardingFlags?, facts: OnboardingFacts): OnboardingStep = when {
        flags == null || !facts.progressionAvailable -> OnboardingStep.Done
        // After the Magic Ivy reward: one card that sends a guided player into the garden to draw. It
        // outlives the main tour (which ends at the Pomodoro Plant) but never shows after a skip or
        // for an existing player.
        flags.origin == OnboardingOrigin.Fresh && flags.finished != OnboardingFinish.Skipped &&
            flags.welcomeSeen && facts.ivyUnlocked && !flags.ivyIntroSeen -> OnboardingStep.DrawIvy
        !flags.active -> OnboardingStep.Done
        !flags.welcomeSeen -> OnboardingStep.Welcome
        // A profile that already has its tree (progress or tasks without the receipt) is not asked to claim it.
        !flags.todoSeedPlanted && facts.giftPending -> OnboardingStep.GiftSeed
        facts.tutorialCompleted && !flags.pomodoroIntroSeen -> OnboardingStep.MeetPomodoro
        facts.tutorialCompleted -> OnboardingStep.WhatsNext
        facts.awaitingClaim -> OnboardingStep.Claim
        !facts.tasksReady -> OnboardingStep.Done
        facts.taskCount == 0 && !facts.todoPanelOpen -> OnboardingStep.MeetTodo
        facts.taskCount == 0 -> OnboardingStep.AddTask
        else -> OnboardingStep.CompleteTask
    }
}

interface OnboardingRepository {
    /** null = no file yet. Throws when the file exists but cannot be trusted; the file is preserved. */
    fun load(): OnboardingFlags?
    fun save(flags: OnboardingFlags)
}

/**
 * Profile-owned guide state. Construct on an IO owner.
 *
 * - Missing file: classified once from existing play evidence ([legacyEvidence]) and saved.
 * - Unreadable file or read-only profile: state is null, the guide stays off, nothing is written.
 * - A failed save never traps the player on a step: the in-memory state still advances for this
 *   session and the step is simply shown again after a restart.
 */
class OnboardingStore(
    private val repository: OnboardingRepository,
    readOnly: Boolean = false,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    legacyEvidence: () -> Boolean,
) {
    private val mutable = MutableStateFlow<OnboardingFlags?>(null)
    val state: StateFlow<OnboardingFlags?> = mutable.asStateFlow()
    @Volatile var error: String? = null; private set
    @Volatile private var writable = !readOnly
    @Volatile private var retired = false

    init {
        if (readOnly) error = "Read-only profile"
        else try {
            val saved = repository.load()
            if (saved != null) mutable.value = saved
            else {
                // Any doubt counts as an existing player: never force the tour on someone with history.
                val legacy = runCatching(legacyEvidence).getOrDefault(true)
                val decided = if (legacy) OnboardingFlags.Legacy else OnboardingFlags.Fresh
                mutable.value = decided
                try { repository.save(decided) } catch (failure: Exception) { error = failure.message ?: "Onboarding state could not be saved" }
            }
        } catch (failure: Exception) {
            writable = false
            error = failure.message ?: "Onboarding state unreadable; file preserved"
        }
    }

    @Synchronized private fun apply(transform: (OnboardingFlags) -> OnboardingFlags) {
        if (retired || !writable) return
        val current = mutable.value ?: return
        val next = transform(current)
        if (next == current) return
        // Save before publication, so an animation or card change never precedes its durable record.
        try { repository.save(next); error = null }
        catch (failure: Exception) { error = failure.message ?: "Onboarding state could not be saved" }
        mutable.value = next
    }

    suspend fun update(transform: (OnboardingFlags) -> OnboardingFlags) = withContext(NonCancellable + io) { apply(transform) }

    /**
     * Strict receipt for the stage-0 To-Do Tree gift: unlike [update], nothing is published unless the
     * save succeeded, so a celebration or popup never precedes its durable record.
     */
    suspend fun claimTodoGift(): Boolean = withContext(NonCancellable + io) { claimGift() }

    @Synchronized private fun claimGift(): Boolean {
        if (retired || !writable) return false
        val current = mutable.value ?: return false
        if (current.todoSeedPlanted) return true
        val next = current.copy(todoSeedPlanted = true)
        return try { repository.save(next); error = null; mutable.value = next; true }
        catch (failure: Exception) { error = failure.message ?: "Onboarding state could not be saved"; false }
    }

    /** Developer tool for an isolated test profile: restart the guide without touching progress. */
    suspend fun restart() = update { OnboardingFlags.Fresh }

    fun retire() { retired = true }
}
