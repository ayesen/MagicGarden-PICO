package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.LocalContentColor

@Composable
fun EnchantedPanel(modifier: Modifier = Modifier, accent: Color = GardenPalette.MagicGold,
    content: @Composable BoxScope.() -> Unit) {
    val shape=RoundedCornerShape(GardenSpace.PanelRadius)
    // User explicitly requests a bounded dark botanical projection and restrained gold border.
    Box(modifier.clip(shape)
        .background(Brush.verticalGradient(listOf(GardenPalette.ForestInk.copy(alpha=0.995f),GardenPalette.ForestInk.copy(alpha=0.98f))))
        .border(1.5.dp,GardenPalette.MagicGold.copy(alpha=0.72f),shape)) {
        BotanicalCorners(Modifier.matchParentSize(),accent)
        // Text without an explicit colour used the theme default (dark) and was unreadable on the dark
        // surface. The panel now owns the default content colour; explicit roles still win.
        CompositionLocalProvider(LocalContentColor provides GardenText.Primary) { content() }
    }
}

@Composable
private fun BotanicalCorners(modifier: Modifier, accent: Color) {
    Canvas(modifier) {
        val inset=12.dp.toPx(); val length=42.dp.toPx(); val stroke=1.5.dp.toPx()
        for (bottom in listOf(false,true)) {
            val x=if(bottom) size.width-inset else inset
            val y=if(bottom) size.height-inset else inset
            val direction=if(bottom) -1f else 1f
            val stem=Path().apply {
                moveTo(x,y+direction*length)
                quadraticBezierTo(x+direction*6.dp.toPx(),y+direction*8.dp.toPx(),x+direction*length,y)
            }
            drawPath(stem,GardenPalette.MagicGold.copy(alpha=0.32f),style=androidx.compose.ui.graphics.drawscope.Stroke(stroke))
            for (i in 1..3) {
                val t=i/4f; val px=x+direction*length*t; val py=y+direction*length*(1-t)
                val leaf=Path().apply {
                    moveTo(px,py)
                    quadraticBezierTo(px+direction*15.dp.toPx(),py-direction*14.dp.toPx(),px+direction*18.dp.toPx(),py-direction*3.dp.toPx())
                    quadraticBezierTo(px+direction*8.dp.toPx(),py+direction*3.dp.toPx(),px,py)
                }
                drawPath(leaf,accent.copy(alpha=0.25f))
            }
        }
        drawCircle(accent.copy(alpha=0.55f),2.dp.toPx(),Offset(size.width/2,7.dp.toPx()))
    }
}

/**
 * A short status line that must stay readable over passthrough or an empty volume: it carries its
 * own dark surface instead of relying on whatever is behind it.
 */
@Composable
fun GardenNotice(text: String, modifier: Modifier = Modifier, color: Color = GardenText.Primary) {
    val shape=RoundedCornerShape(GardenSpace.ButtonRadius)
    Box(modifier.clip(shape).background(GardenPalette.ForestInk.copy(alpha=0.98f))
        .border(1.dp,GardenPalette.MagicGold.copy(alpha=0.55f),shape)
        .padding(horizontal=GardenSpace.Medium,vertical=GardenSpace.Small)) {
        com.pico.spatial.ui.design.Text(text,color=color,fontSize=GardenType.Body)
    }
}
