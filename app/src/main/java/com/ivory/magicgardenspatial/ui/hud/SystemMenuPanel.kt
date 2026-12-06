package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.onboarding.GuideStarGeometry
import com.ivory.magicgardenspatial.ui.onboarding.GuideTarget
import com.ivory.magicgardenspatial.ui.onboarding.components.guideTargetGlow
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

/** The small red "new item" mark. Not interactive. */
@Composable
internal fun NewItemDot(modifier: Modifier = Modifier, sizeDp: Int = 18) {
    // domain_visual: user-requested red notification dot, the same red as the seed-ready dot.
    Box(modifier.size(sizeDp.dp).background(GardenPalette.SeedReadyRed, CircleShape).border(2.dp, GardenPalette.Parchment, CircleShape)
        .semantics { contentDescription = SystemMenuCopy.NEW_ITEM_DESCRIPTION })
}

private fun DrawScope.star(centre: Offset, size: Float, color: Color) {
    val p = GuideStarGeometry.points
    val path = Path()
    for (i in 0 until 8) {
        val x = centre.x + p[2 * i] * size; val y = centre.y - p[2 * i + 1] * size
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}

/**
 * The face of the system button: a round storybook seal with the garden's gold star. A real controller ray
 * meets the native target in front of it (tap and grab); this clickable serves accessibility and the case
 * where that target is off. Both report to [onToggle], which ignores the second report of one press.
 */
@Composable
internal fun SystemButtonFace(open: Boolean, dot: Boolean, guideTarget: GuideTarget?, onToggle: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().padding(10.dp).guideTargetGlow(guideTarget.let { if (it == GuideTarget.InventoryButton) GuideTarget.GardenButton else it }, GuideTarget.GardenButton, radius = 46.dp).clip(CircleShape)
            .background(Brush.verticalGradient(listOf(GardenPalette.ForestInk.copy(alpha = 0.995f), GardenPalette.ForestInk.copy(alpha = 0.97f))))
            .border(3.dp, if (open) GardenPalette.SageGreen else GardenPalette.MagicGold, CircleShape)
            .spatialHoverEffect()
            .clickable(onClickLabel = if (open) SystemMenuCopy.CLOSE_DESCRIPTION else SystemMenuCopy.OPEN_DESCRIPTION, role = Role.Button, onClick = onToggle)
            .semantics { contentDescription = if (open) SystemMenuCopy.CLOSE_DESCRIPTION else SystemMenuCopy.OPEN_DESCRIPTION }
            .drawBehind {
                // domain_visual: the launcher icon's four-point star with two small companions.
                val d = size.minDimension
                star(Offset(size.width * 0.47f, size.height * 0.54f), d * 0.50f, GardenPalette.MagicGold)
                star(Offset(size.width * 0.73f, size.height * 0.30f), d * 0.19f, GardenPalette.Parchment)
                star(Offset(size.width * 0.27f, size.height * 0.76f), d * 0.13f, GardenPalette.SageGreen)
            })
        if (dot) NewItemDot(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp), 22)
    }
}

/** The small gear in the menu's corner. It only reports the tap. */
@Composable
private fun GearButton(modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.size(SystemMenuSpec.GEAR_DP.dp).clip(CircleShape).background(GardenSurfaces.Quiet.background)
        .border(2.dp, GardenPalette.MagicGold.copy(alpha = 0.6f), CircleShape).spatialHoverEffect()
        .clickable(onClickLabel = SystemMenuCopy.SETTINGS_DESCRIPTION, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = SystemMenuCopy.SETTINGS_DESCRIPTION }
        .drawBehind {
            // domain_visual: a gear, eight teeth around a ring.
            val c = Offset(size.width / 2, size.height / 2); val r = size.minDimension * 0.23f
            val ink = GardenPalette.Parchment
            for (i in 0 until 8) {
                val a = Math.PI * i / 4
                val d = Offset(kotlin.math.cos(a).toFloat(), kotlin.math.sin(a).toFloat())
                drawLine(ink, c + d * (r * 0.9f), c + d * (r * 1.45f), strokeWidth = r * 0.42f)
            }
            drawCircle(ink, r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(r * 0.5f))
        })
}

/** One button of the menu: every one has the same width, and its label is one line. */
@Composable
private fun MenuButton(label: String, onClick: () -> Unit, description: String, primary: Boolean, enabled: Boolean = true, modifier: Modifier = Modifier) {
    MagicButton(label, onClick, modifier, enabled = enabled, style = if (primary) MagicButtonStyle.Primary else MagicButtonStyle.Secondary,
        compact = !primary, accessibilityLabel = description, widthOverride = SystemMenuSpec.BUTTON_DP.dp, fontSize = GardenType.Minimum, singleLine = true)
}

/**
 * The compact menu the system button opens. Two pages on one canvas:
 * - the main page: two primary buttons of one size side by side ([primaryLabel] and [secondLabel]), the
 *   Inventory entry in the garden, and a gear in the corner;
 * - the settings page the gear opens: Sound, Music, Language, Reset layout, DEV (debug builds) and Close.
 * It keeps only which page is shown, and only while it is open. Every button only reports the choice to the host.
 * [onInventory] null = no Inventory entry (the Workspace, or not unlocked yet); [onDev] null = no DEV entry
 * (release builds).
 */
@Composable
internal fun SystemMenuPanel(primaryLabel: String, ready: Boolean, error: String?, status: String?, onPrimary: () -> Unit,
    /** The second primary button: "Immersive Garden" in the Workspace; the switch to the other garden in the garden. */
    secondLabel: String, secondDescription: String, onSecond: () -> Unit,
    onResetLayout: () -> Unit, onInventory: (() -> Unit)? = null, inventoryEnabled: Boolean = true, inventoryDot: Boolean = false,
    devLabel: String? = null, onDev: (() -> Unit)? = null, guideTarget: GuideTarget? = null, secondEnabled: Boolean = true,
    /** 1.1.0: "Start over" on the settings page (the Workspace). It only opens the confirm step. Null = no entry. */
    onStartOver: (() -> Unit)? = null) {
    val sound by com.ivory.magicgardenspatial.domain.audio.GardenAudio.player.settings.collectAsState()
    val player = com.ivory.magicgardenspatial.domain.audio.GardenAudio.player
    var settings by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // Test only (see SystemMenuDiagnostics.pinOpen): both pages at once, without their title lines.
    val pinned = SystemMenuDiagnostics.pinOpen
    val gap = if (pinned) 8.dp else 12.dp
    EnchantedPanel(Modifier.fillMaxSize().semantics { contentDescription = "Magic Garden Main Menu" }, GardenPalette.SageGreen) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = if (pinned) 16.dp else 20.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(gap)) {
            if (pinned && status != null) Text(status, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 1)
            if (!settings || pinned) {
                if (!pinned) Box(Modifier.fillMaxWidth().height(48.dp)) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(SystemMenuCopy.TITLE, color = GardenPalette.MagicGold, style = PicoTheme.typography.titleMedium, fontFamily = FontFamily.Serif, maxLines = 1)
                        if (status != null) Text(status, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 1)
                    }
                    GearButton(Modifier.align(Alignment.CenterEnd)) { settings = true }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    MenuButton(primaryLabel, onPrimary, primaryLabel, primary = true, enabled = ready, modifier = Modifier.guideTargetGlow(guideTarget, GuideTarget.GardenButton))
                    MenuButton(secondLabel, onSecond, secondDescription, primary = true, enabled = ready && secondEnabled)
                }
                if (onInventory != null) Box(Modifier.guideTargetGlow(guideTarget, GuideTarget.InventoryButton)) {
                    MenuButton(SystemMenuCopy.INVENTORY, onInventory, SystemMenuCopy.INVENTORY, primary = false, enabled = ready && inventoryEnabled)
                    if (inventoryDot) NewItemDot(Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp))
                }
            }
            if (settings || pinned) {
                if (!pinned) Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                    Text(SystemMenuCopy.SETTINGS, color = GardenPalette.MagicGold, style = PicoTheme.typography.titleMedium, fontFamily = FontFamily.Serif, maxLines = 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    MenuButton(MainHudSound.label(sound.muted), { player.setMuted(!sound.muted) }, MainHudSound.description(sound.muted), primary = false)
                    MenuButton(MainHudSound.musicLabel(sound.music), { player.setMusic(!sound.music) }, MainHudSound.musicDescription(sound.music), primary = false)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // v1.1 localization: one button that steps through Follow system, English and 中文. Applies at once.
                    val language = com.ivory.magicgardenspatial.platform.AppLanguage.choice
                    MenuButton(language.label.text(), { com.ivory.magicgardenspatial.platform.AppLanguage.set(language.next()) }, SystemMenuCopy.LANGUAGE_DESCRIPTION, primary = false)
                    MenuButton(MainHudLayout.RESET_LABEL, onResetLayout, MainHudLayout.RESET_DESCRIPTION, primary = false)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // v1.1 "Room meadow": Off hides the Magic Meadow in the room garden only. Saved; applies at once.
                    val meadow = com.ivory.magicgardenspatial.platform.RoomMeadow.on
                    MenuButton((if (meadow) Str.ROOM_MEADOW_ON else Str.ROOM_MEADOW_OFF).text(), { com.ivory.magicgardenspatial.platform.RoomMeadow.set(!meadow) }, SystemMenuCopy.ROOM_MEADOW_DESCRIPTION, primary = false)
                    MenuButton(SystemMenuCopy.CLOSE, { settings = false }, SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION, primary = false)
                }
                if (onStartOver != null || (onDev != null && devLabel != null)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (onStartOver != null) MenuButton(Str.START_OVER.text(), { settings = false; onStartOver() }, "Open start over", primary = false)
                    if (onDev != null && devLabel != null) MenuButton(devLabel, onDev, devLabel, primary = false)
                }
            }
            if (error != null) Text(error, color = GardenPalette.Parchment, style = PicoTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
