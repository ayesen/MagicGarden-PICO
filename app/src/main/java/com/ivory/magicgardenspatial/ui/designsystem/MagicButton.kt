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
    compact: Boolean = false, accessibilityLabel: String? = null) {
    val target=if(accessibilityLabel==null) modifier else modifier.semantics { contentDescription=accessibilityLabel }
    val width=if(compact) 148.dp else 228.dp
    val height=if(compact) 48.dp else GardenSpace.ButtonHeight
    val shape=RoundedCornerShape(GardenSpace.ButtonRadius)
    if(!enabled) {
        // SDK buttonColors customizes enabled colors only. Keep a grey, non-actionable
        // Botanical slot instead of installing a disabled pointer/hover target.
        Box(target.size(width,height).clip(shape).background(GardenPalette.DisabledContainer)
            .semantics(mergeDescendants=true) { role=Role.Button; disabled() },
            contentAlignment=Alignment.Center) {
            Text(label,color=GardenPalette.DisabledContent,fontSize=GardenType.Body)
        }
        return
    }
    val interactionSource=remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val fill=when {
        pressed -> if(style==MagicButtonStyle.Secondary) GardenPalette.MagicGold else GardenPalette.SageGreen
        style==MagicButtonStyle.Primary -> GardenPalette.MagicGold
        style==MagicButtonStyle.Secondary -> GardenPalette.SageGreen
        else -> GardenPalette.MagicGold.copy(alpha=0.14f)
    }
    val ink=if(pressed || style!=MagicButtonStyle.Quiet) GardenPalette.ForestInk else GardenPalette.Parchment
    // Enabled SDK Button owns spatial hover and pressed semantics. Do not double-apply hover.
    Button(onClick=onClick,modifier=target,enabled=enabled,
        size=ButtonDefaults.buttonSize(width=width,height=height),
        shape=shape,interactionSource=interactionSource,
        colors=ButtonDefaults.buttonColors(containerColor=fill,contentColor=ink)) { Text(label,fontSize=GardenType.Body) }
}
