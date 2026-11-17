package com.ivory.magicgardenspatial.ui.hud

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.drawWithContent
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/** Stable compact canvas; future status/shortcut content belongs here, not in plant panels. */
@Composable
internal fun MainHudPanel(ready: Boolean, error: String?, onPress: () -> Unit, onEnter: () -> Unit,
    primaryLabel:String="Enter Garden",grabbable:Boolean=true,recordSharedDiagnostics:Boolean=grabbable) {
    EnchantedPanel(Modifier.fillMaxSize()
        .semantics { contentDescription="Magic Garden Main Menu" }
        .onSizeChanged { if(recordSharedDiagnostics) MainHudDiagnostics.measured(it.width,it.height) }
        .drawWithContent { drawContent(); if(recordSharedDiagnostics) MainHudDiagnostics.painted() }
        .pointerInput(Unit) {
        awaitPointerEventScope {
            while(true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if(event.changes.any { it.pressed && !it.previousPressed }) onPress()
            }
        }
    }, GardenPalette.SageGreen) {
        Column(Modifier.fillMaxSize().padding(MainHudGrab.PaddingDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MainHudGrab.GapDp.dp)) {
            Column(Modifier.fillMaxWidth().height((if(grabbable) MainHudGrab.TitleHeightDp else 32).dp)
                .semantics { contentDescription=if(grabbable) "Magic Garden title bar — grab to move" else "Magic Garden title" },
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                Text("Magic Garden", color = GardenPalette.MagicGold,
                    style = PicoTheme.typography.titleMedium, fontFamily = FontFamily.Serif)
                if(grabbable) Text("Grab to move",color=GardenPalette.SageGreen,style=PicoTheme.typography.bodySmall)
            }
            MagicButton(primaryLabel, onEnter, enabled = ready, accessibilityLabel = primaryLabel)
            error?.let { Text(it, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 2) }
        }
    }
}
