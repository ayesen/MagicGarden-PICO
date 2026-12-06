package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.ButtonDefaults
import com.pico.spatial.ui.design.Text

enum class MagicButtonStyle { Primary, Secondary, Quiet }

@Composable
fun MagicButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, style: MagicButtonStyle = MagicButtonStyle.Primary,
    compact: Boolean = false, accessibilityLabel: String? = null, widthOverride: androidx.compose.ui.unit.Dp? = null,
    /** A long label on a compact button may use [GardenType.Minimum]; never smaller. */
    fontSize: androidx.compose.ui.unit.TextUnit = GardenType.Body,
    /** A button that fills a small floating canvas (the item's Take back button). */
    heightOverride: androidx.compose.ui.unit.Dp? = null,
    /** The label never wraps onto a second line (the system menu's buttons). */
    singleLine: Boolean = false) {
    val target=if(accessibilityLabel==null) modifier else modifier.semantics { contentDescription=accessibilityLabel }
    val width=widthOverride ?: if(compact) 148.dp else 228.dp
    val height=heightOverride ?: if(compact) 48.dp else GardenSpace.ButtonHeight
    val shape=RoundedCornerShape(GardenSpace.ButtonRadius)
    if(!enabled) {
        // SDK buttonColors customizes enabled colors only. Keep a grey, non-actionable
        // Botanical slot instead of installing a disabled pointer/hover target.
        Box(target.size(width,height).clip(shape).background(GardenSurfaces.Disabled.background)
            .semantics(mergeDescendants=true) { role=Role.Button; disabled() },
            contentAlignment=Alignment.Center) {
            Text(label,color=GardenSurfaces.Disabled.text,fontSize=fontSize,maxLines=if(singleLine) 1 else Int.MAX_VALUE,softWrap=!singleLine)
        }
        return
    }
    val interactionSource=remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // Fill and label always come from one pair, so the label follows the fill in every state.
    val surface=when {
        pressed -> if(style==MagicButtonStyle.Secondary) GardenSurfaces.Gold else GardenSurfaces.Sage
        style==MagicButtonStyle.Primary -> GardenSurfaces.Gold
        style==MagicButtonStyle.Secondary -> GardenSurfaces.Sage
        else -> GardenSurfaces.Quiet
    }
    val fill=surface.background; val ink=surface.text
    // Enabled SDK Button owns spatial hover and pressed semantics. Do not double-apply hover.
    Button(onClick=onClick,modifier=target,enabled=enabled,
        size=ButtonDefaults.buttonSize(width=width,height=height),
        shape=shape,interactionSource=interactionSource,
        colors=ButtonDefaults.buttonColors(containerColor=fill,contentColor=ink)) { Text(label,fontSize=fontSize,maxLines=if(singleLine) 1 else Int.MAX_VALUE,softWrap=!singleLine) }
}
