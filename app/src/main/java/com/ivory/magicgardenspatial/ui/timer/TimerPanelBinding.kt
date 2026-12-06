package com.ivory.magicgardenspatial.ui.timer

import com.ivory.magicgardenspatial.domain.text.Str
import android.util.Log
import androidx.compose.runtime.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import com.ivory.magicgardenspatial.platform.PomodoroRuntime
import com.ivory.magicgardenspatial.ui.timer.components.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun TimerPanelBinding(runtime: PomodoroRuntime, expanded: Boolean, onCollapse: () -> Unit, motion: Float = 1f, interactive: Boolean = true, onExpand: () -> Unit = {}, activeHost: Boolean = true) {
    val timer by runtime.state.collectAsState()
    val runtimeError by runtime.error.collectAsState()
    var commandError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(interactive) { if(interactive) commandError = null }
    val scope = rememberCoroutineScope()
    TimerPanel(TimerPresentation.from(expanded, timer), runtimeError ?: commandError, onCollapse, motion, interactive,
        page=SessionNavigation.page(timer),onExpand=onExpand,activeHost=activeHost) { action ->
        scope.launch {
            try {
                when (action) {
                    TimerAction.Start -> runtime.start()
                    TimerAction.Stop -> runtime.stop()
                    TimerAction.Focus -> runtime.select(SessionType.Focus)
                    TimerAction.ShortBreak -> runtime.select(SessionType.ShortBreak)
                    TimerAction.LongBreak -> runtime.select(SessionType.LongBreak)
                    TimerAction.Back -> runtime.back()
                    TimerAction.BreakOptions -> runtime.showBreakOptions()
                    TimerAction.Selection -> runtime.back()
                }
                commandError = null
                Log.i("MagicGardenTimer", "TIMER_UI_ACTION action=$action phase=${runtime.state.value?.phase}")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                commandError = Str.TIMER_ACTION_FAILED.text()
                Log.e("MagicGardenTimer", "TIMER_UI_ACTION_FAILED action=$action", e)
            }
        }
    }
}
