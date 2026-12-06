package com.ivory.magicgardenspatial.ui.inventory

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.R
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.onboarding.RewardItem
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.hud.NewItemDot
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

internal fun inventoryIcon(type: DecorType): Int = when (type) {
    DecorType.MushroomCluster -> R.drawable.reward_mushroom_cluster
    DecorType.GrassPatch -> R.drawable.inventory_grass_patch
    DecorType.MoonbellLantern -> R.drawable.reward_moonbell_lantern
    DecorType.MagicDoor -> R.drawable.inventory_magic_door
    DecorType.Meadow -> R.drawable.inventory_grass_patch // Legacy type, never shown.
}

/**
 * v1.1 Inventory tray (Full Space): a row of square slots, then the selected slot's name, line and actions.
 * The selected slot is the only state it keeps, and only while it is open ([openKey] = one opening). Every
 * button only reports the choice to the host. It reads no store and writes nothing.
 */
@Composable
internal fun InventoryPanel(cards: List<InventoryCard>, fresh: Set<RewardItem>, openKey: Any?, blocked: String?, accessHint: String?,
    onClose: () -> Unit, onDraw: () -> Unit, onErase: () -> Unit,
    /** The player tapped a decoration slot: one item of that type is put into the garden, ready to edit. */
    onPlace: (DecorType) -> Unit, modifier: Modifier = Modifier,
    /** Decorations of which the player owns more since their slot was last opened (red dot). */
    newDecor: Set<DecorType> = emptySet(),
    /** The player opened a decoration slot: tapped it, or leaves it (another slot, tray closed) after it was the selected one. */
    onSlotOpened: (DecorType) -> Unit = {}) {
    var chosen by remember(openKey) { mutableIntStateOf(-1) }
    val index = if (chosen in cards.indices) chosen else InventoryPresentation.defaultSelection(cards, fresh, newDecor)
    val card = cards.getOrNull(index)
    val shownType = (card as? InventoryCard.Item)?.type
    val opened by rememberUpdatedState(onSlotOpened)
    DisposableEffect(openKey, shownType) { onDispose { shownType?.let { opened(it) } } }
    EnchantedPanel(modifier.fillMaxSize().semantics { contentDescription = "Inventory" }) {
        Column(Modifier.fillMaxSize().padding(horizontal = GardenSpace.Medium, vertical = GardenSpace.Regular),
            verticalArrangement = Arrangement.spacedBy(GardenSpace.Small)) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(InventoryCopy.TITLE, modifier = Modifier.weight(1f), color = GardenText.Title,
                    style = TextStyle(fontSize = GardenType.Title, lineHeight = 36.sp), maxLines = 1)
                MagicButton(InventoryCopy.CLOSE, onClose, style = MagicButtonStyle.Quiet, compact = true, accessibilityLabel = "Close Inventory")
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(GardenSpace.Regular), verticalAlignment = Alignment.CenterVertically) {
                cards.forEachIndexed { i, slot -> Slot(slot, i == index, InventoryPresentation.isNew(slot, fresh, newDecor)) {
                    chosen = i
                    if (slot is InventoryCard.Item) onSlotOpened(slot.type)
                    // Only a tap places an item: the slot that is selected when the tray opens places nothing.
                    if (slot is InventoryCard.Item && slot.canPlace) onPlace(slot.type)
                } }
            }
            val notice = blocked ?: accessHint.takeIf { card is InventoryCard.Ivy }
            Row(Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GardenSpace.Regular)) {
                when (card) {
                    is InventoryCard.Ivy -> Detail(InventoryCopy.IVY_NAME, notice ?: InventoryCopy.IVY_LINE, notice != null, InventoryCopy.count(card)) {
                        MagicButton(InventoryCopy.DRAW, onDraw, enabled = card.canDraw, compact = true, accessibilityLabel = "Draw Magic Ivy")
                        MagicButton(InventoryCopy.ERASE, onErase, enabled = card.canErase, style = MagicButtonStyle.Quiet, compact = true,
                            accessibilityLabel = "Erase Magic Ivy")
                    }
                    is InventoryCard.Item -> Detail(InventoryCopy.name(card.type),
                        notice ?: InventoryCopy.hint(card), notice != null, InventoryCopy.count(card)) {}
                    InventoryCard.Locked -> Detail(InventoryCopy.LOCKED_NAME, notice ?: InventoryCopy.LOCKED_LINE, notice != null, null) {}
                    null -> Detail(InventoryCopy.EMPTY_NAME, notice ?: InventoryCopy.LOCKED_LINE, notice != null, null) {}
                }
            }
        }
    }
}

/** The icon's share of its slot (84 dp of 132 dp less the 4 dp margin at each side). */
private const val ICON_FRACTION = 84f / 124f

@Composable
private fun RowScope.Slot(card: InventoryCard, selected: Boolean, new: Boolean, onSelect: () -> Unit) {
    val name = InventoryCopy.slotName(card)
    val shape = RoundedCornerShape(GardenSpace.ButtonRadius)
    // 132 dp square as before while the row has room (up to four slots); with more items (v1.1: Magic Door, Meadow)
    // the slots share the row's width equally, still square, so none is squeezed out of the tray.
    Box(Modifier.weight(1f, fill = false).widthIn(max = 132.dp).aspectRatio(1f)) {
        Box(Modifier.fillMaxSize().padding(4.dp).clip(shape)
            .background(GardenPalette.Parchment.copy(alpha = if (selected) 0.14f else 0.06f))
            .border(if (selected) 3.dp else 1.dp, GardenPalette.MagicGold.copy(alpha = if (selected) 1f else 0.35f), shape)
            .spatialHoverEffect()
            .clickable(role = Role.Button, onClickLabel = "Select $name", onClick = onSelect)
            .semantics { contentDescription = "Inventory slot: $name"; this.selected = selected },
            contentAlignment = Alignment.Center) {
            when (card) {
                // domain_visual: the reward icon of the item; its name is in the slot's description.
                is InventoryCard.Ivy -> Image(painterResource(R.drawable.reward_magic_ivy), contentDescription = null, modifier = Modifier.fillMaxSize(ICON_FRACTION))
                is InventoryCard.Item -> Image(painterResource(inventoryIcon(card.type)), contentDescription = null, modifier = Modifier.fillMaxSize(ICON_FRACTION))
                // domain_visual: a sleeping seed for an item the Magic Tree still holds.
                InventoryCard.Locked -> Box(Modifier.size(64.dp, 76.dp).clip(RoundedCornerShape(50)).background(GardenPalette.SageGreen.copy(alpha = 0.28f)),
                    contentAlignment = Alignment.Center) { Text("z z", color = GardenText.Supporting, fontSize = GardenType.Minimum, maxLines = 1) }
            }
            InventoryCopy.badge(card)?.let { badge ->
                Text(badge, color = GardenText.Primary, fontSize = GardenType.Minimum, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(10.dp))
                        .background(GardenPalette.ForestInk.copy(alpha = 0.92f)).padding(horizontal = 8.dp, vertical = 2.dp)
                        .semantics { contentDescription = "$name badge: $badge" })
            }
        }
        if (new) NewItemDot(Modifier.align(Alignment.TopEnd), 22)
    }
}

@Composable
private fun RowScope.Detail(name: String, line: String, alert: Boolean, count: String?, buttons: @Composable RowScope.() -> Unit) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, color = GardenText.Title, style = TextStyle(fontSize = GardenType.Body, lineHeight = 30.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, color = if (alert) GardenText.Alert else GardenText.Primary, style = TextStyle(fontSize = GardenType.Minimum, lineHeight = 26.sp),
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = if (alert) Modifier.semantics { contentDescription = "Inventory notice: $line" } else Modifier)
    }
    if (count != null) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(GardenSpace.Small)) {
        Text(count, color = GardenText.Supporting, fontSize = GardenType.Minimum, maxLines = 1,
            modifier = Modifier.semantics { contentDescription = "$name: $count" })
        Row(horizontalArrangement = Arrangement.spacedBy(GardenSpace.Small), content = buttons)
    }
}
