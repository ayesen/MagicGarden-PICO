package com.ivory.magicgardenspatial.ui.onboarding

import com.ivory.magicgardenspatial.domain.onboarding.OnboardingStep

enum class GuideSpace { Shared, Full }

/** What the card's main button does. [Claim] shows the existing Claim Seed button instead of a guide button. */
enum class GuideAction { None, NextPage, Begin, Claim, GotIt, Done }

data class GuideCard(val step: OnboardingStep, val title: String, val body: String,
    val action: GuideAction, val actionLabel: String? = null, val page: Int = 0, val pages: Int = 1)

/**
 * Pure guide text. Draft copy (decision D7 pending), except the welcome, which is the product document's
 * section 4 text word for word, one sentence per page because of the panel's line length.
 */
object GuideCopy {
    const val WELCOME_TITLE = "Welcome to Magic Garden!"
    val welcomePages = listOf(
        "A mysterious magic has found its way to you.",
        "This enchanted tree can turn your everyday accomplishments into wonderful new life.",
        "Nurture it with your achievements, and watch your very own magical garden grow.",
    )
    /** Tapping one fills the draft; the player still presses Add task. They become ordinary tasks. */
    val taskSuggestions = listOf("Drink a glass of water", "Stretch for one minute", "Tidy one thing on my desk")

    const val SKIP_TITLE = "Skip the tour?"
    const val SKIP_BODY = "You can still earn every seed."

    /** Longest title / body the 440 x 280 dp guide layout is sized for (28 sp one line, 24 sp four lines). */
    const val MAX_TITLE = 26
    const val MAX_BODY = 110

    fun card(step: OnboardingStep, space: GuideSpace, page: Int = 0, allTasksTicked: Boolean = false,
        otherSpaceSeen: Boolean = true): GuideCard? = when (step) {
        OnboardingStep.Welcome -> {
            val index = page.coerceIn(0, welcomePages.lastIndex)
            val last = index == welcomePages.lastIndex
            GuideCard(step, WELCOME_TITLE, welcomePages[index], if (last) GuideAction.Begin else GuideAction.NextPage,
                if (last) "Begin" else "Next", index, welcomePages.size)
        }
        OnboardingStep.GiftSeed -> GuideCard(step, "A gift to begin",
            "The tree has grown a seed for you. Press Claim Seed to receive it.", GuideAction.Claim)
        OnboardingStep.MeetTodo -> GuideCard(step, "You grew a To-Do Tree",
            "It holds your tasks. Select the tree to open it.", GuideAction.None)
        OnboardingStep.AddTask -> GuideCard(step, "Add one small task",
            "Pick something you can finish right now.", GuideAction.None)
        OnboardingStep.TakeItWithYou -> GuideCard(step, "Your trees travel with you",
            if (space == GuideSpace.Shared) "They also live in your room. Press Enter Garden on the menu."
            else "They also live in your workspace. Press Back to Workspace on the menu.", GuideAction.None)
        OnboardingStep.CompleteTask -> GuideCard(step, "Now do it",
            if (allTasksTicked) "Add one more small task and finish it."
            else "When it's done, tick the box. Finished tasks feed the Magic Tree.", GuideAction.None)
        OnboardingStep.Claim -> GuideCard(step, "A seed is ready!",
            "The ring is full. Press Claim Seed to receive it.", GuideAction.Claim)
        OnboardingStep.MeetPomodoro -> GuideCard(step, "You grew a Pomodoro Plant",
            "Select it to time your focus and rest. Finished sessions feed the Magic Tree too.", GuideAction.GotIt, "Got it")
        OnboardingStep.WhatsNext -> GuideCard(step, "Keep growing",
            "Two more tasks or sessions grow the next seed: Magic Ivy." + when {
                otherSpaceSeen -> ""
                space == GuideSpace.Shared -> " Your trees also live in your room."
                else -> " Your trees also live in your workspace."
            }, GuideAction.Done, "Done")
        // Generic for now: whether Full Space becomes a virtual garden is undecided, so no tool steps yet.
        OnboardingStep.DrawIvy -> if (space == GuideSpace.Shared)
            GuideCard(step, "Magic Ivy is yours", "Draw magic vines in your garden. Press Enter Garden on the menu.", GuideAction.None)
        else GuideCard(step, "Magic Ivy is yours", "Draw magic vines in your garden. Try your first stroke.", GuideAction.GotIt, "Got it")
        OnboardingStep.Done -> null
    }

    /** One line in the open To-Do panel's footer slot. */
    fun todoHint(step: OnboardingStep, allTasksTicked: Boolean = false): String? = when (step) {
        OnboardingStep.AddTask -> "Tap a suggestion, then Add task."
        OnboardingStep.TakeItWithYou, OnboardingStep.CompleteTask ->
            if (allTasksTicked) "Add one more small task and finish it." else "Tick the box when it's done."
        else -> null
    }

    /** Caption of the compact To-Do charm while the guide points at the tree. */
    fun todoCharm(step: OnboardingStep): String? = if (step == OnboardingStep.MeetTodo) "Select me" else null
}

/** DEV-only, display-only walk through the guide copy. Never writes a file, the ledger or a task. */
object OnboardingPreview {
    val step = androidx.compose.runtime.mutableStateOf<OnboardingStep?>(null)
    private val order = OnboardingStep.entries.filter { it != OnboardingStep.Done }
    fun next() { step.value = step.value.let { current -> if (current == null) order.first() else order.getOrNull(order.indexOf(current) + 1) } }
    fun reset() { step.value = null }
}
