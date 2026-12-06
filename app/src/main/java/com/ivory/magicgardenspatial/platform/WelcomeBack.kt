package com.ivory.magicgardenspatial.platform

import com.ivory.magicgardenspatial.domain.onboarding.OnboardingFinish
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingFlags
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingOrigin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 1.1.0 (2026-12-06): the "Welcome back" card of the Workspace and the "Start over" confirm step.
 * Decided once per app start; in memory only. The card itself changes nothing: Continue hides it, and only the
 * confirmed Start over calls [DeveloperProfiles.startOver].
 */
object WelcomeBack {
    /** Lives as long as the app: Start over replaces the screen that asked for it. */
    val scope by lazy { kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main) }
    enum class Stage { Hidden, Ask, Confirm, Working }
    data class State(val stage: Stage = Stage.Hidden, /** The confirm step was opened from the card (Cancel goes back to it). */ val fromCard: Boolean = false, val failed: Boolean = false)

    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    /** Test runners that are not about this card start without it (their cloned profiles have progress). */
    @Volatile var skipCard = false

    /** Pure: a profile whose intro was started or finished, or that is older than the intro. Unreadable state: no card. */
    fun hasProgress(flags: OnboardingFlags?): Boolean = flags != null &&
        (flags.origin == OnboardingOrigin.Legacy || flags.welcomeSeen || flags.todoSeedPlanted || flags.finished != OnboardingFinish.No)

    /** App start. */
    fun install(services: GardenDataServices) {
        val show = !skipCard && !services.isTest && services.blocked == null && hasProgress(services.onboarding.state.value)
        mutable.value = State(if (show) Stage.Ask else Stage.Hidden)
        android.util.Log.i("MagicGardenProgression", "WELCOME_BACK shown=$show skip=$skipCard test=${services.isTest}")
    }
    fun keepGarden() { mutable.value = State() }
    /** Opens the confirm step: from the card, or from the settings page. */
    fun askStartOver() { val s = mutable.value; if (s.stage != Stage.Working) mutable.value = State(Stage.Confirm, fromCard = s.stage == Stage.Ask || (s.stage == Stage.Confirm && s.fromCard)) }
    fun cancel() { val s = mutable.value; if (s.stage == Stage.Confirm) mutable.value = State(if (s.fromCard) Stage.Ask else Stage.Hidden) }
    fun working() { mutable.value = mutable.value.copy(stage = Stage.Working, failed = false) }
    fun done() { mutable.value = State() }
    fun failed() { mutable.value = mutable.value.copy(stage = Stage.Confirm, failed = true) }
}
