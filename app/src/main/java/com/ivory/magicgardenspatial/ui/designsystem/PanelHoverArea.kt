package com.ivory.magicgardenspatial.ui.designsystem

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.ivory.magicgardenspatial.domain.model.PanelHover

/**
 * v1.1 drag bars: reports to [PanelHover] that the ray is on the movable panel [key]. It only observes pointer
 * events on their way to the content (Initial pass) and never consumes one, so buttons, fields and hover
 * effects inside behave exactly as without it.
 */
/** A panel canvas's theme and its hover report in one: `PicoTheme { PanelHoverArea(key) { ... } }`. */
@Composable
fun HoverTheme(key: String, content: @Composable BoxScope.() -> Unit) {
    com.pico.spatial.ui.design.PicoTheme { PanelHoverArea(key, content) }
}

@Composable
fun PanelHoverArea(key: String, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().pointerInput(key) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val now = SystemClock.uptimeMillis()
                if (event.type == PointerEventType.Exit) PanelHover.left(key, now)
                else PanelHover.moved(key, event.changes.any { it.pressed }, now)
            }
        }
    }, content = content)
}
