package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** User-specified brand palette; never overrides PicoTheme's native ColorScheme roles. */
object GardenPalette {
    val SeedReadyRed = Color(0xFFEE4444) // design-style: fixed-figma-color user-requested red seed-ready notification
    // Neutral disabled controls requested by the UI QA specification.
    val DisabledContainer = Color(0xFF454545) // design-style: fixed-figma-color user-requested neutral disabled container (QA token)
    val DisabledContent = Color(0xFFB5B5B5) // design-style: fixed-figma-color user-requested neutral disabled label (QA token)
    val DreamBlue = Color(0xFF8DBDD3) // design-style: fixed-figma-color user-specified Rest mode text #8DBDD3
    val ForestInk = Color(0xFF20382F) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
    val Parchment = Color(0xFFFFF3D9) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
    val SageGreen = Color(0xFF9BC6A4) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
    val MagicGold = Color(0xFFEFCB80) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
    val TomatoCoral = Color(0xFFE78772) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
    val MysticLilac = Color(0xFFC7B3E8) // design-style: fixed-figma-color existing Enchanted Botanical design-system token
}
/**
 * Semantic text roles for content on the dark botanical surface ([GardenPalette.ForestInk]).
 * UI code picks a role, not a raw colour. Every role keeps >= 4.5:1 contrast on the surface
 * (pinned by GardenContrastTest). Never place [GardenPalette.ForestInk] text on the panel itself.
 */
object GardenText {
    /** Default body text. Also the panel's default content colour (see EnchantedPanel). */
    val Primary = GardenPalette.Parchment
    /** Supporting captions and quiet status lines. */
    val Supporting = GardenPalette.SageGreen
    /** Section titles and positive emphasis. */
    val Title = GardenPalette.MagicGold
    /** Player-facing problems that need action. */
    val Alert = GardenPalette.TomatoCoral
    /** Text on a filled gold / sage control. Prefer the pair in [GardenSurfaces]. */
    val OnControl = GardenPalette.ForestInk
}
/**
 * The To-Do tick mark on the dark botanical panel: a cream outline circle when open, a solid cream circle when
 * done. One light role for both states, so the mark is as readable as body text (GardenContrastTest).
 */
object GardenCheck {
    val Mark = GardenText.Primary
    /** The tick drawn inside the solid circle. */
    val OnMark = GardenText.OnControl
    /** Whole touch target, the circle inside it and the outline width (dp). */
    const val TARGET_DP = 64
    const val CIRCLE_DP = 36
    const val OUTLINE_DP = 3
    /** Dark panel left between the circle and the edge of the target: the guide's gold ring is drawn there. */
    const val RING_ROOM_DP = (TARGET_DP - CIRCLE_DP) / 2
}
/**
 * A background and the text colours that belong on it. Text colour always follows the background the
 * player actually sees: light text on the dark panel, dark ink on yellow / sage fills. UI code takes
 * both colours from one pair and never combines a text colour with another pair's background.
 * [background] may be translucent; it is then drawn over [GardenSurfaces.Panel].
 */
data class GardenSurface(val background: Color, val text: Color, val muted: Color)

object GardenSurfaces {
    /** The dark botanical panel (EnchantedPanel, GardenNotice). */
    val Panel = GardenSurface(GardenPalette.ForestInk, GardenText.Primary, GardenText.Supporting)
    /** Yellow fill: primary buttons and text inputs. */
    val Gold = GardenSurface(GardenPalette.MagicGold, GardenPalette.ForestInk, GardenPalette.ForestInk.copy(alpha = 0.80f))
    /** Sage fill: secondary and pressed buttons. */
    val Sage = GardenSurface(GardenPalette.SageGreen, GardenPalette.ForestInk, GardenPalette.ForestInk.copy(alpha = 0.90f))
    /** Faint gold wash over the panel: quiet buttons. Still a dark surface, so light text. */
    val Quiet = GardenSurface(GardenPalette.MagicGold.copy(alpha = 0.14f), GardenText.Primary, GardenText.Supporting)
    val Disabled = GardenSurface(GardenPalette.DisabledContainer, GardenPalette.DisabledContent, GardenPalette.DisabledContent)
    val all = listOf(Panel, Gold, Sage, Quiet, Disabled)
}

/**
 * Text input. The SDK field draws `backgroundColor` at rest and replaces the whole fill with
 * `focusedColor` while focused, so both states are surfaces and both must pair with the same text.
 * The field is yellow in both states, with the same dark ink as the Add task button.
 */
object GardenField {
    val Rest = GardenSurfaces.Gold
    val Focused = GardenSurfaces.Gold
    /** Every fill the SDK can draw behind the field text. */
    val states = listOf(Rest, Focused)
    val Text = Rest.text
    val Placeholder = Rest.muted
}
object GardenType {
    val Countdown = 112.sp
    val Title = 28.sp
    val Body = 24.sp
    val Caption = 20.sp
    val CharmTime = 44.sp
    /** Smallest size allowed for player-facing text on a panel. */
    val Minimum = 20.sp
}
object GardenSpace {
    val Small = 8.dp
    val Regular = 16.dp
    val Medium = 24.dp
    val Large = 32.dp
    val PanelRadius = 32.dp
    val ButtonRadius = 18.dp
    val ButtonHeight = 72.dp
}
