package com.ivory.magicgardenspatial.ui.timer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import android.util.Log
import com.ivory.magicgardenspatial.domain.timer.TimerPhase

// One selected surface, including throughout interruption/reversal; never a crossfade of two canvases.
enum class PanelSurface { Hidden, Expanded, Compact }
data class PanelMotionPlan(val exitMillis: Int, val enterMillis: Int)
object PanelMotionPolicy {
    fun desired(expanded: Boolean, phase: TimerPhase?) = when {
        expanded -> PanelSurface.Expanded
        phase!=null && phase!=TimerPhase.Idle -> PanelSurface.Compact
        else -> PanelSurface.Hidden
    }
    fun plan(from: PanelSurface,to: PanelSurface) = when {
        from==to -> PanelMotionPlan(0,240)
        from==PanelSurface.Compact && to==PanelSurface.Expanded -> PanelMotionPlan(40,220)
        from==PanelSurface.Expanded && to==PanelSurface.Compact -> PanelMotionPlan(160,40)
        to==PanelSurface.Hidden -> PanelMotionPlan(180,0)
        else -> PanelMotionPlan(0,240)
    }
    fun scale(progress: Float)=0.92f+0.08f*progress.coerceIn(0f,1f)
}
data class PanelMotion(val surface: PanelSurface,val progress: Float,val interactive: Boolean)

@Composable
fun rememberPanelMotion(desired: PanelSurface): PanelMotion {
    var surface by remember { mutableStateOf(PanelSurface.Hidden) }
    val progress=remember { Animatable(0f) }
    LaunchedEffect(desired) {
        val plan=PanelMotionPolicy.plan(surface,desired)
        Log.i("MagicGardenUI","PANEL_TRANSITION_BEGIN from=$surface to=$desired")
        if(surface!=desired) {
            if(surface!=PanelSurface.Hidden) progress.animateTo(0f,tween((plan.exitMillis*progress.value).toInt().coerceAtLeast(1)))
            surface=desired
            if(surface!=PanelSurface.Hidden) {
                progress.snapTo(0f)
                withFrameNanos { } // bind the fixed-size selected canvas before its reveal
                progress.animateTo(1f,tween(plan.enterMillis))
            }
        } else if(surface!=PanelSurface.Hidden) {
            progress.animateTo(1f,tween((plan.enterMillis*(1f-progress.value)).toInt().coerceAtLeast(1)))
        }
        Log.i("MagicGardenUI","PANEL_TRANSITION_END surface=$surface")
    }
    return PanelMotion(surface,progress.value,surface==desired && !progress.isRunning && progress.value>=0.999f)
}
