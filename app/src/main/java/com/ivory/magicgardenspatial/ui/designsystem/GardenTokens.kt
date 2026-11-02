package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** User-specified brand palette; never overrides PicoTheme's native ColorScheme roles. */
object GardenPalette {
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
object GardenType {
    val Countdown = 112.sp
    val Title = 28.sp
    val Body = 24.sp
    val Caption = 20.sp
    val CharmTime = 44.sp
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
