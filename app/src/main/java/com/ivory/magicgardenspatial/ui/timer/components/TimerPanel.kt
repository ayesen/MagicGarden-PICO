package com.ivory.magicgardenspatial.ui.timer.components

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.ivory.magicgardenspatial.domain.timer.TimerPhase
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.timer.*
import com.pico.spatial.ui.design.Text

enum class TimerAction { Start, Stop, Focus, ShortBreak, LongBreak, BreakOptions, Selection, Back }

@Composable
internal fun TimerPanel(presentation: TimerPresentation, error: String?, onCollapse: () -> Unit,
    motion: Float = 1f, interactive: Boolean = true, activeHost: Boolean = true,
    page: SessionPage = presentation.page,
    onExpand: () -> Unit = {}, onAction: (TimerAction) -> Unit) {
    if (!PanelInputPolicy.exposeContent(presentation.visible,activeHost,motion)) {
        // Keep the fixed attachment canvas, but no hidden buttons, hover or pointer nodes.
        Box(Modifier.fillMaxSize())
        return
    }
    val visual=TimerVisualStyle.forPhase(presentation.phase,presentation.sessionType)
    val accent=when(visual.accent) {
        TimerAccent.Sage -> GardenPalette.SageGreen
        TimerAccent.Coral -> GardenPalette.TomatoCoral
        TimerAccent.Lilac -> GardenPalette.MysticLilac
        TimerAccent.Gold -> GardenPalette.MagicGold
    }
    val modeColor=if(presentation.sessionType==com.ivory.magicgardenspatial.domain.timer.SessionType.Focus)
        GardenPalette.TomatoCoral else GardenPalette.DreamBlue
    run {
        val surface=Modifier.fillMaxSize().graphicsLayer {
            alpha=motion.coerceIn(0f,1f)
            scaleX=PanelMotionPolicy.scale(motion); scaleY=scaleX
            transformOrigin=TransformOrigin(0.5f,1f)
        }
        if (!presentation.expanded) {
            val canExpand=SessionNavigation.canExpandCompact(false,presentation.phase,interactive) && error==null
            val target=if(canExpand) surface.clip(RoundedCornerShape(GardenSpace.PanelRadius))
                .spatialHoverEffect()
                .clickable(onClickLabel="Open Pomodoro",role=Role.Button,onClick=onExpand)
                else surface
            FloatingCharm(if(presentation.phase==TimerPhase.Completed) Str.TIMER_COMPLETE.text() else presentation.time,
                visual.compactCaption,accent,target,captionColor=modeColor)
        } else {
            EnchantedPanel(surface,accent) {
                val controls=TimerControlPolicy.forScreen(page,presentation.phase,interactive,error!=null)
                Column(Modifier.fillMaxSize().padding(GardenSpace.Medium)) {
                    PomodoroHeader(if(page==SessionPage.BreakOptions) Str.POMODORO_RELAX_TITLE.text() else Str.POMODORO_PLANT.text(),page!=SessionPage.Selection,controls.back,interactive,
                        onBack={ onAction(if(page==SessionPage.BreakOptions) TimerAction.Selection else TimerAction.Back) },
                        onCollapse=onCollapse)
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        if(page!=SessionPage.Timer) {
                            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                Column(horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(GardenSpace.Medium)) {
                                    SessionChoices(page,interactive && error==null && presentation.phase!=null,onAction)
                                    if(error!=null || presentation.phase==null)
                                        Text(error ?: Str.TIMER_LOADING.text(),color=GardenPalette.SageGreen,fontSize=GardenType.Body)
                                    // Role line (5B): after the tutorial, focus and rest sessions both nourish the tree.
                                    else Text(Str.POMODORO_ROLE.text(),color=GardenText.Supporting,fontSize=GardenType.Minimum,maxLines=1)
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally,
                                verticalArrangement=Arrangement.SpaceEvenly) {
                                Text(presentation.time,color=GardenPalette.Parchment,style=TextStyle(fontSize=GardenType.Countdown,lineHeight=128.sp,
                                    fontWeight=FontWeight.Medium,fontFeatureSettings="tnum"))
                                Text(error ?: visual.caption,color=if(error==null) modeColor else accent,style=TextStyle(fontSize=GardenType.Body,lineHeight=32.sp))
                                MagicButton(if(presentation.phase==TimerPhase.Running) Str.STOP.text() else Str.START.text(),
                                    { onAction(if(presentation.phase==TimerPhase.Running) TimerAction.Stop else TimerAction.Start) },
                                    enabled=if(presentation.phase==TimerPhase.Running) controls.stop else controls.start)
                            }
                        }
                    }
                }
            }
        }
    }
}
