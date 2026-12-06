package com.ivory.magicgardenspatial.ui.roomgarden.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.content.roomgarden.IvyPlantingUiState
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.pico.spatial.ui.design.Text

/**
 * v1.1: the garden's tool bar, in the place and canvas of the Ivy toolbar. At rest it is one Inventory button.
 * In an Ivy mode it is the unchanged [IvyPlantingToolbar]; while a placed item is selected it
 * is that item's one Take back button. Stateless: every button only reports the choice to the host.
 */
@Composable
internal fun GardenToolbar(ivy: IvyPlantingUiState, mode: DecorMode, ready: Boolean, shown: Boolean, accessHint: String?, plantUnlocked: Boolean,
    onTakeBack: () -> Unit,
    onEnter: () -> Unit, onExit: () -> Unit, onErase: () -> Unit,
    /** v1.1 Magic Door: the button that goes through a door (beside Take back for the selected Magic Door; alone for the house door). */
    door: DoorAction? = null) {
    if (ivy.editing) { IvyPlantingToolbar(ivy, ready, onEnter, onExit, onErase, plantUnlocked, accessHint); return }
    if (mode is DecorMode.Selected) { if (door != null) DoorButtons(mode, ready, door, onTakeBack) else DecorTakeBackButton(mode, ready, onTakeBack); return }
    if (door != null) { DoorButtons(null, ready, door, onTakeBack); return }
    if (!shown) { Box(Modifier.fillMaxSize()); return }
    EnchantedPanel(Modifier.fillMaxSize().semantics { contentDescription = "Garden tools" }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // An Ivy hint exists only inside an Ivy mode; here it is the DEV hint preview.
            val alert: String? = ivy.hint ?: accessHint
            val hint: String = InventoryCopy.IDLE_HINT
            // One fixed line: a blocking reason replaces the routine hint instead of failing silently.
            if (alert != null) Text(alert, color = GardenText.Alert, fontSize = GardenType.Minimum, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { contentDescription = "Garden tools hint: $alert" })
            else Text(hint, color = GardenText.Supporting, fontSize = GardenType.Minimum, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** v1.1 Magic Door: one way through a door. [description] is the test hook and accessibility label, the same in every language. */
internal class DoorAction(val label: String, val description: String, val onPress: () -> Unit)

/**
 * v1.1 Magic Door. [mode] not null: the selected Magic Door's two buttons, the way through and Take back, each
 * half of the canvas. [mode] null: the house door's one button, the whole canvas. They only report the tap.
 */
@Composable
private fun DoorButtons(mode: DecorMode.Selected?, ready: Boolean, door: DoorAction, onTakeBack: () -> Unit) {
    Row(Modifier.fillMaxSize().semantics { contentDescription = "Door controls" }, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        val width = if (mode != null) 372.dp else 760.dp
        MagicButton(door.label, door.onPress, enabled = ready && mode?.busy != true, accessibilityLabel = door.description,
            widthOverride = width, heightOverride = 160.dp, fontSize = 64.sp, singleLine = true)
        if (mode != null) MagicButton(if (mode.error != null) InventoryCopy.TAKE_BACK_RETRY else InventoryCopy.TAKE_BACK, onTakeBack, enabled = ready && !mode.busy,
            style = MagicButtonStyle.Secondary, accessibilityLabel = InventoryCopy.TAKE_BACK_DESCRIPTION,
            widthOverride = width, heightOverride = 160.dp, fontSize = 64.sp, singleLine = true)
    }
}

/**
 * Headset round (2026-12-03): the one small button that floats above a tapped item. It fills the whole canvas
 * (760 x 160, shown about 0.20 m wide), so no empty canvas is in the way of a ray. It only reports the tap.
 */
@Composable
private fun DecorTakeBackButton(mode: DecorMode.Selected, ready: Boolean, onTakeBack: () -> Unit) {
    Box(Modifier.fillMaxSize().semantics { contentDescription = "Item controls" }) {
        MagicButton(if (mode.error != null) InventoryCopy.TAKE_BACK_RETRY else InventoryCopy.TAKE_BACK, onTakeBack, enabled = ready && !mode.busy,
            style = MagicButtonStyle.Secondary, accessibilityLabel = InventoryCopy.TAKE_BACK_DESCRIPTION,
            widthOverride = 760.dp, heightOverride = 160.dp, fontSize = 64.sp)
    }
}
