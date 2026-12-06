package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
    primaryLabel:String="Enter Garden",grabbable:Boolean=true,recordSharedDiagnostics:Boolean=grabbable,
    /** A soft one-line note under the title, in the place of "Grab to move" (the canvas has no free line below the buttons). */
    status:String?=null,
    /** True on the wide Full Space canvas (640 x 200 dp): one row. The Shared canvas (440 x 260 dp) uses two rows. */
    wide:Boolean=false,
    /** v1.1: puts every movable panel of this space back to its default place. Null hides the button. */
    onResetLayout:(()->Unit)?=null) {
    // v1.1: the player's sound setting (saved by AudioSettingsPersistence). One button, both spaces.
    val sound by com.ivory.magicgardenspatial.domain.audio.GardenAudio.player.settings.collectAsState()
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
            val reset:@Composable (Modifier)->Unit={ modifier ->
                if(onResetLayout!=null) MagicButton(MainHudLayout.RESET_LABEL,onResetLayout,modifier,style=MagicButtonStyle.Quiet,compact=true,
                    accessibilityLabel=MainHudLayout.RESET_DESCRIPTION,fontSize=GardenType.Minimum)
            }
            Box(Modifier.fillMaxWidth().height((if(grabbable) MainHudGrab.TitleHeightDp else 32).dp)) {
                Column(Modifier.fillMaxSize()
                    .semantics { contentDescription=if(grabbable) "Magic Garden title bar — grab to move" else "Magic Garden title" },
                    horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
                    Text("Magic Garden", color = GardenPalette.MagicGold,
                        style = PicoTheme.typography.titleMedium, fontFamily = FontFamily.Serif)
                    if(status!=null) Text(status,color=GardenPalette.Parchment,style=PicoTheme.typography.bodySmall,maxLines=1)
                    else if(grabbable) Text("Grab to move",color=GardenPalette.SageGreen,style=PicoTheme.typography.bodySmall)
                }
                // Wide canvas: the row below is full, so the button sits at the right end of the title line.
                // The native grab target there ends before it (see RoomGardenScreen).
                if(wide) reset(Modifier.align(Alignment.CenterEnd))
            }
            val player=com.ivory.magicgardenspatial.domain.audio.GardenAudio.player
            val toggles:@Composable ()->Unit={
                MagicButton(MainHudSound.label(sound.muted),{player.setMuted(!sound.muted)},
                    style=MagicButtonStyle.Secondary,compact=true,accessibilityLabel=MainHudSound.description(sound.muted))
                MagicButton(MainHudSound.musicLabel(sound.music),{player.setMusic(!sound.music)},
                    style=MagicButtonStyle.Secondary,compact=true,accessibilityLabel=MainHudSound.musicDescription(sound.music))
            }
            if(wide) {
                Row(horizontalArrangement=Arrangement.spacedBy(MainHudGrab.GapDp.dp),verticalAlignment=Alignment.CenterVertically) {
                    MagicButton(primaryLabel, onEnter, enabled = ready, accessibilityLabel = primaryLabel)
                    toggles()
                }
                error?.let { Text(it, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 2) }
            } else {
                Row(horizontalArrangement=Arrangement.spacedBy(MainHudGrab.GapDp.dp),verticalAlignment=Alignment.CenterVertically) {
                    MagicButton(primaryLabel, onEnter, enabled = ready, accessibilityLabel = primaryLabel)
                    reset(Modifier)
                }
                // The Shared canvas has one more line: an error message takes it; otherwise the two settings.
                if(error!=null) Text(error, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 2)
                else Row(horizontalArrangement=Arrangement.spacedBy(MainHudGrab.GapDp.dp),verticalAlignment=Alignment.CenterVertically) { toggles() }
            }
        }
    }
}

/** Copy of the menu's layout button. */
object MainHudLayout {
    val RESET_LABEL:String get()=Str.RESET_LAYOUT.text()
    const val RESET_DESCRIPTION="Reset layout. Puts the panels back in their default places. Plants and progress do not change."
}

/** Copy of the menu's sound button. */
object MainHudSound {
    fun label(muted:Boolean)=if(muted) Str.SOUND_OFF.text() else Str.SOUND_ON.text()
    fun description(muted:Boolean)=if(muted) "Sound is off. Press to turn sound on." else "Sound is on. Press to turn sound off."
    fun musicLabel(on:Boolean)=if(on) Str.MUSIC_ON.text() else Str.MUSIC_OFF.text()
    fun musicDescription(on:Boolean)=if(on) "Garden music is on. Press to turn music off." else "Garden music is off. Press to turn music on."
}
