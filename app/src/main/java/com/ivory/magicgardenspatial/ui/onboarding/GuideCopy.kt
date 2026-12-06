package com.ivory.magicgardenspatial.ui.onboarding

import com.ivory.magicgardenspatial.domain.text.Str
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
    val WELCOME_TITLE: String get() = Str.GUIDE_WELCOME_TITLE.text()
    private val welcomeKeys = listOf(Str.GUIDE_WELCOME_1, Str.GUIDE_WELCOME_2, Str.GUIDE_WELCOME_3)
    val welcomePages: List<String> get() = welcomeKeys.map { it.text() }
    /** Tapping one fills the draft; the player still presses Add task. They become ordinary tasks. */
    val taskSuggestions: List<String> get() = listOf(Str.SUGGEST_WATER.text(), Str.SUGGEST_STRETCH.text(), Str.SUGGEST_TIDY.text())

    val SKIP_TITLE: String get() = Str.GUIDE_SKIP_TITLE.text()
    val SKIP_BODY: String get() = Str.GUIDE_SKIP_BODY.text()

    /** Longest title / body the 440 x 280 dp guide layout is sized for (28 sp one line, 24 sp four lines). */
    const val MAX_TITLE = 26
    const val MAX_BODY = 110

    fun card(step: OnboardingStep, space: GuideSpace, page: Int = 0, allTasksTicked: Boolean = false,
        otherSpaceSeen: Boolean = true): GuideCard? = when (step) {
        OnboardingStep.Welcome -> {
            val index = page.coerceIn(0, welcomeKeys.lastIndex)
            val last = index == welcomeKeys.lastIndex
            GuideCard(step, WELCOME_TITLE, welcomeKeys[index].text(), if (last) GuideAction.Begin else GuideAction.NextPage,
                if (last) Str.GUIDE_BEGIN.text() else Str.GUIDE_NEXT.text(), index, welcomeKeys.size)
        }
        OnboardingStep.GiftSeed -> GuideCard(step, Str.GUIDE_GIFT_TITLE.text(),
            Str.GUIDE_GIFT_BODY.text(), GuideAction.Claim)
        OnboardingStep.MeetTodo -> GuideCard(step, Str.GUIDE_MEET_TODO_TITLE.text(),
            Str.GUIDE_MEET_TODO_BODY.text(), GuideAction.None)
        OnboardingStep.AddTask -> GuideCard(step, Str.GUIDE_ADD_TASK_TITLE.text(),
            Str.GUIDE_ADD_TASK_BODY.text(), GuideAction.None)
        OnboardingStep.CompleteTask -> GuideCard(step, Str.GUIDE_COMPLETE_TITLE.text(),
            if (allTasksTicked) Str.GUIDE_ONE_MORE_TASK.text()
            else Str.GUIDE_COMPLETE_BODY.text(), GuideAction.None)
        OnboardingStep.Claim -> GuideCard(step, Str.GUIDE_CLAIM_TITLE.text(),
            Str.GUIDE_CLAIM_BODY.text(), GuideAction.Claim)
        OnboardingStep.MeetPomodoro -> GuideCard(step, Str.GUIDE_MEET_POMODORO_TITLE.text(),
            Str.GUIDE_MEET_POMODORO_BODY.text(), GuideAction.GotIt, Str.GUIDE_GOT_IT.text())
        OnboardingStep.WhatsNext -> GuideCard(step, Str.GUIDE_NEXT_TITLE.text(),
            when {
                otherSpaceSeen -> Str.GUIDE_NEXT_BODY
                space == GuideSpace.Shared -> Str.GUIDE_NEXT_BODY_ROOM
                else -> Str.GUIDE_NEXT_BODY_WORKSPACE
            }.text(), GuideAction.Done, Str.DONE.text())
        // Generic for now: whether Full Space becomes a virtual garden is undecided, so no tool steps yet.
        OnboardingStep.DrawIvy -> if (space == GuideSpace.Shared)
            GuideCard(step, Str.GUIDE_IVY_TITLE.text(), Str.GUIDE_IVY_BODY_WORKSPACE.text(), GuideAction.None)
        else GuideCard(step, Str.GUIDE_IVY_TITLE.text(), Str.GUIDE_IVY_BODY_GARDEN.text(), GuideAction.GotIt, Str.GUIDE_GOT_IT.text())
        // Two pages of one card: the text is longer than one page of the guide layout holds.
        OnboardingStep.MeetInventory -> if (page <= 0)
            GuideCard(step, Str.GUIDE_INVENTORY_TITLE.text(), Str.GUIDE_INVENTORY_BODY_1.text(), GuideAction.NextPage, Str.GUIDE_NEXT.text(), 0, 2)
        else GuideCard(step, Str.GUIDE_INVENTORY_TITLE.text(), Str.GUIDE_INVENTORY_BODY_2.text(), GuideAction.GotIt, Str.GUIDE_GOT_IT.text(), 1, 2)
        OnboardingStep.Done -> null
    }

    /** One line in the open To-Do panel's footer slot. */
    fun todoHint(step: OnboardingStep, allTasksTicked: Boolean = false): String? = when (step) {
        OnboardingStep.AddTask -> Str.GUIDE_TODO_HINT_ADD.text()
        OnboardingStep.CompleteTask ->
            if (allTasksTicked) Str.GUIDE_ONE_MORE_TASK.text() else Str.GUIDE_TODO_HINT_TICK.text()
        else -> null
    }

    /** Caption of the compact To-Do charm while the guide points at the tree. */
    fun todoCharm(step: OnboardingStep): String? = if (step == OnboardingStep.MeetTodo) Str.GUIDE_TODO_CHARM.text() else null
}

/** DEV-only, display-only walk through the guide copy. Never writes a file, the ledger or a task. */
object OnboardingPreview {
    val step = androidx.compose.runtime.mutableStateOf<OnboardingStep?>(null)
    private val order = OnboardingStep.entries.filter { it != OnboardingStep.Done }
    fun next() { step.value = step.value.let { current -> if (current == null) order.first() else order.getOrNull(order.indexOf(current) + 1) } }
    fun reset() { step.value = null }
}
