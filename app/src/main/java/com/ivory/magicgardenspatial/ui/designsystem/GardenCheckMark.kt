package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

/**
 * The To-Do tick mark. Open: a cream outline circle. Done: a solid cream circle with a dark tick.
 * The SDK checkbox draws a dark circle that is hard to see on the dark green panel, so the mark is drawn here
 * with the design-system roles ([GardenCheck]). Behaviour is a plain checkbox: role, state, hover, one toggle.
 */
@Composable
fun GardenCheckMark(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Box(modifier.size(GardenCheck.TARGET_DP.dp).clip(CircleShape).spatialHoverEffect()
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onCheckedChange),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(GardenCheck.CIRCLE_DP.dp)) {
            val mark = if (enabled) GardenCheck.Mark else GardenSurfaces.Disabled.text
            val outline = GardenCheck.OUTLINE_DP.dp.toPx()
            if (checked) {
                drawCircle(mark)
                val w = size.width; val h = size.height
                val tick = Stroke(width = outline * 1.2f, cap = StrokeCap.Round)
                drawLine(GardenCheck.OnMark, Offset(w * 0.28f, h * 0.53f), Offset(w * 0.44f, h * 0.68f), tick.width, StrokeCap.Round)
                drawLine(GardenCheck.OnMark, Offset(w * 0.44f, h * 0.68f), Offset(w * 0.73f, h * 0.35f), tick.width, StrokeCap.Round)
            } else drawCircle(mark, radius = (size.minDimension - outline) / 2, style = Stroke(width = outline))
        }
    }
}
