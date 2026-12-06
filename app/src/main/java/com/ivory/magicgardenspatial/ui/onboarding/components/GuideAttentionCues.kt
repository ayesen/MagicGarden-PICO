package com.ivory.magicgardenspatial.ui.onboarding.components

import android.util.Log
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.ui.designsystem.GardenPalette
import com.ivory.magicgardenspatial.ui.designsystem.GardenSpace
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttention
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionPreview
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning
import com.ivory.magicgardenspatial.ui.onboarding.GuideTarget
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pulse strength (0..1) for one scene's Magic Tree panel. It restarts when the guide shows a new step
 * ([stepKey] changes), when the player collapses the panel while a step is still waiting
 * ([collapsedWaiting] turns true: the compact summary then pulses), and on the DEV replay. The expanded and
 * the compact canvas read the same value, so whichever one is showing pulses. Display only.
 */
@Composable
internal fun rememberGuidePulse(space: String, epoch: String, stepKey: String?, collapsedWaiting: Boolean): () -> Float {
    val strength = remember { mutableFloatStateOf(0f) }
    var trigger by remember { mutableIntStateOf(0) }
    val replay = GuideAttentionPreview.pulse.intValue
    val seenReplay = remember { intArrayOf(replay) }
    LaunchedEffect(epoch, stepKey) { if (stepKey != null) trigger++ }
    LaunchedEffect(collapsedWaiting) { if (collapsedWaiting) trigger++ }
    LaunchedEffect(replay) { if (replay != seenReplay[0]) { seenReplay[0] = replay; trigger++ } }
    LaunchedEffect(trigger) {
        if (trigger == 0) return@LaunchedEffect
        GuideAttentionDiagnostics.pulses.getOrPut(space) { AtomicInteger() }.incrementAndGet()
        Log.i("MagicGardenGuide", "GUIDE_PULSE space=$space step=$stepKey collapsed=$collapsedWaiting durationMs=${GuideAttention.pulseDurationMs}")
        try {
            val start = withFrameNanos { it }
            while (true) {
                val elapsed = (withFrameNanos { it } - start) / 1_000_000
                strength.floatValue = GuideAttention.pulse(elapsed)
                if (elapsed >= GuideAttention.pulseDurationMs) break
            }
        } finally { strength.floatValue = 0f } // A restarted or cancelled pulse never leaves the panel lit.
    }
    return remember { { strength.floatValue } }
}

/**
 * Soft gold border glow plus a faint wash, drawn over a panel with the botanical panel radius. [strength] is
 * read in the draw phase only, so a pulse redraws the panel without recomposing it. Adds no pointer input.
 */
internal fun Modifier.guidePulse(strength: () -> Float): Modifier = drawWithContent {
    drawContent()
    val s = strength()
    if (s <= 0.001f) return@drawWithContent
    val tuning = GuideAttentionTuning
    val radius = CornerRadius(GardenSpace.PanelRadius.toPx())
    drawRoundRect(GardenPalette.MagicGold.copy(alpha = tuning.PULSE_WASH_ALPHA * s), cornerRadius = radius)
    val band = tuning.PULSE_BORDER_DP.dp.toPx()
    // The stroke is centred on the panel edge, so half of each width shows inside the panel.
    for ((width, alpha) in listOf(6f to 0.10f, 4f to 0.22f, 2f to 0.50f, 1f to 1f))
        drawRoundRect(GardenPalette.MagicGold.copy(alpha = tuning.PULSE_BORDER_ALPHA * alpha * s), cornerRadius = radius,
            style = Stroke(band * width))
}

/**
 * The control the guide step asks for gets the panel's soft gold border, pulsing for as long as [shown] is
 * [self]; any other value draws nothing and costs nothing. The control keeps its size, label, click target
 * and semantics: this only draws, in the draw phase.
 *
 * [inside] false draws the border around the control (a filled gold button would hide a border on itself);
 * true keeps it within the control's bounds, for a control whose list clips what is drawn outside it.
 */
@Composable
internal fun Modifier.guideTargetGlow(shown: GuideTarget?, self: GuideTarget, radius: Dp = GardenSpace.ButtonRadius,
    inside: Boolean = false): Modifier {
    if (shown != self) return this
    val strength = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (true) strength.floatValue = GuideAttention.glow((withFrameNanos { it } - start) / 1_000_000)
    }
    DisposableEffect(self) {
        val count = GuideAttentionDiagnostics.glows.getOrPut(self.name) { AtomicInteger() }
        count.incrementAndGet()
        Log.i("MagicGardenGuide", "GUIDE_TARGET_GLOW target=${self.name} shown=true")
        onDispose { count.decrementAndGet(); Log.i("MagicGardenGuide", "GUIDE_TARGET_GLOW target=${self.name} shown=false") }
    }
    return drawWithContent {
        drawContent()
        val s = strength.floatValue
        if (s <= 0.001f) return@drawWithContent
        val tuning = GuideAttentionTuning
        val band = tuning.TARGET_GLOW_DP.dp.toPx()
        // Outside: strokes centred one band outside the edge. Inside: centred two bands inside it, so the
        // widest stroke (4 bands) still ends at the edge.
        val shift = if (inside) -2f * band else band
        val corner = (radius.toPx() + shift).coerceAtLeast(0f)
        for ((width, alpha) in listOf(4f to 0.12f, 2.5f to 0.30f, 1f to 1f))
            drawRoundRect(GardenPalette.MagicGold.copy(alpha = tuning.TARGET_GLOW_ALPHA * alpha * s),
                topLeft = Offset(-shift, -shift), size = Size(size.width + 2 * shift, size.height + 2 * shift),
                cornerRadius = CornerRadius(corner), style = Stroke(band * width))
    }
}
