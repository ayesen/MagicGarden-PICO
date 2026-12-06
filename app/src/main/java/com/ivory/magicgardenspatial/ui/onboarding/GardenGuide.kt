package com.ivory.magicgardenspatial.ui.onboarding

import android.util.Log
import androidx.compose.runtime.*
import com.ivory.magicgardenspatial.domain.onboarding.*
import com.ivory.magicgardenspatial.domain.todo.TaskStatus
import com.ivory.magicgardenspatial.platform.GardenDataServices
import kotlinx.coroutines.launch

/**
 * One guide per scene. Reads the ledger, the task store and the profile's guide flags; writes only the
 * guide flags. It never claims, charges, creates a task or moves a plant.
 */
@Stable
internal class GardenGuide(val step: OnboardingStep, val card: GuideCard?, val confirmingSkip: Boolean,
    val preview: Boolean, val todoHint: String?, val todoCharm: String?,
    val onAction: () -> Unit, val onSkip: () -> Unit, val onConfirmSkip: () -> Unit, val onKeepGoing: () -> Unit,
    private val todoPanelOpen: Boolean = false, private val timerPanelOpen: Boolean = false, private val allTasksTicked: Boolean = false,
    /** v1.1: the room garden's star button is highlighted until the Inventory has been opened once. */
    val starCue: Boolean = false) {
    /** Changes whenever the Magic Tree panel should open once for a new step. */
    val openKey: String? get() = card?.let { it.step.name + if (preview) ":preview" else "" }
    /**
     * v1.1: what the visible step asks the player to act on, or null. Display only. Nothing is highlighted
     * while the card is held back (reward popup pending) or the skip question is showing.
     */
    fun target(magicExpanded: Boolean): GuideTarget? =
        if (confirmingSkip) null
        else (if (card == null) null else GuideAttention.target(step, magicExpanded, todoPanelOpen, timerPanelOpen, allTasksTicked))
            ?: GuideTarget.InventoryButton.takeIf { starCue }
}

@Composable
internal fun rememberGardenGuide(services: GardenDataServices, space: GuideSpace, spaceVisible: Boolean,
    todoPanelOpen: Boolean, timerPanelOpen: Boolean, previewAllowed: Boolean,
    /** The real-room garden is the open space (not the Workspace, not the Immersive Garden). */
    roomGarden: Boolean = false): GardenGuide {
    val store = services.onboarding
    val flags by store.state.collectAsState()
    val progression by services.rewards.state.collectAsState()
    val storageError by services.rewards.storageError.collectAsState()
    val tasks by services.tasks.state.collectAsState()
    val giftPending by remember(services) { services.delivery.giftPending }.collectAsState(services.delivery.giftPendingNow())
    val scope = rememberCoroutineScope()
    val facts = OnboardingFacts(progression.tutorialCompleted, progression.bottle?.awaitingRewardClaim == true,
        tasks.totalCount, tasks.incompleteCount, todoPanelOpen, storageError == null, tasks.status == TaskStatus.Ready, giftPending,
        com.ivory.magicgardenspatial.domain.progression.PlantTypes.MagicIvy in progression.unlockedPlants)
    val tourStep = OnboardingProjection.step(flags, facts)
    // v1.1: on the first visit to the room garden one card introduces the Inventory and the Magic Door. It comes
    // before the tour's own card there, once; its flags are its own file.
    val inventoryFlags by services.inventoryGuide.state.collectAsState()
    val inventoryCard = roomGarden && spaceVisible && InventoryGuide.cardDue(flags, inventoryFlags)
    val real = if (inventoryCard) OnboardingStep.MeetInventory else tourStep
    val previewStep = OnboardingPreview.step.value.takeIf { previewAllowed }
    val step = previewStep ?: real
    var page by remember(services.epoch, step) { mutableIntStateOf(0) }
    var confirmingSkip by remember(services.epoch) { mutableStateOf(false) }
    val allTicked = facts.taskCount > 0 && facts.openTaskCount == 0
    // 5B revision: while a reward popup is waiting for Confirm (or a claim is in flight) the guide holds
    // its next card; it appears after the player confirms. The DEV preview is display only and not held.
    val delivery by services.delivery.state.collectAsState()
    val card = if (delivery.busy && previewStep == null) null else GuideCopy.card(step, space, page, allTicked, flags?.otherSpaceSeen != false)

    LaunchedEffect(real, services.epoch) { Log.i("MagicGardenGuide", "GUIDE_STEP space=$space step=$real origin=${flags?.origin} finished=${flags?.finished}") }
    // The app launches into Shared, so being in Full during the tour means both spaces were seen.
    LaunchedEffect(space, spaceVisible, flags?.active, flags?.welcomeSeen, flags?.otherSpaceSeen) {
        val current = flags
        if (space == GuideSpace.Full && spaceVisible && current != null && current.active && current.welcomeSeen && !current.otherSpaceSeen)
            store.update { it.copy(otherSpaceSeen = true) }
    }
    LaunchedEffect(real, timerPanelOpen) {
        if (real == OnboardingStep.MeetPomodoro && timerPanelOpen) store.update { it.copy(pomodoroIntroSeen = true) }
    }
    val action: () -> Unit = {
        if (previewStep == null) when (card?.action) {
            GuideAction.NextPage -> page++
            GuideAction.Begin -> scope.launch { store.update { it.copy(welcomeSeen = true) } }
            GuideAction.GotIt -> scope.launch {
                // The Ivy card also closes a tour that was never ended with Done.
                if (real == OnboardingStep.MeetInventory) services.inventoryGuide.update { it.copy(cardSeen = true) }
                else if (real == OnboardingStep.DrawIvy) store.update { it.copy(ivyIntroSeen = true,
                    finished = if (it.finished == OnboardingFinish.No) OnboardingFinish.Completed else it.finished) }
                else store.update { it.copy(pomodoroIntroSeen = true) }
            }
            GuideAction.Done -> scope.launch { store.update { it.copy(finished = OnboardingFinish.Completed) } }
            else -> Unit
        } else if (card?.action == GuideAction.NextPage) page++
    }
    return GardenGuide(step, card, confirmingSkip && previewStep == null, previewStep != null,
        GuideCopy.todoHint(step, allTicked), GuideCopy.todoCharm(step), action,
        onSkip = { if (previewStep == null) confirmingSkip = true },
        onConfirmSkip = { confirmingSkip = false; scope.launch { store.update { it.copy(finished = OnboardingFinish.Skipped) } } },
        onKeepGoing = { confirmingSkip = false },
        todoPanelOpen = todoPanelOpen, timerPanelOpen = timerPanelOpen, allTasksTicked = allTicked,
        starCue = roomGarden && spaceVisible && previewStep == null && InventoryGuide.starCue(flags, inventoryFlags))
}
