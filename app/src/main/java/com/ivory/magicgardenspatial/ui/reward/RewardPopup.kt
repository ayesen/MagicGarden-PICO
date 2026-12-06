package com.ivory.magicgardenspatial.ui.reward

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.R
import com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery
import com.ivory.magicgardenspatial.domain.onboarding.RewardItem
import com.ivory.magicgardenspatial.domain.onboarding.RewardNotice
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.delay

/** Pure popup text. Draft copy (the user may replace it). */
object RewardCopy {
    val TITLE: String get() = Str.REWARD_TITLE.text()
    val CONFIRM: String get() = Str.CONFIRM.text()
    /** Longest name / description the 520 x 440 dp popup is sized for (one 32 sp line, two 24 sp lines). */
    const val MAX_NAME = 22
    const val MAX_LINE = 60

    fun name(notice: RewardNotice): String = when (notice.item) {
        RewardItem.TodoTree -> Str.TODO_TREE.text()
        RewardItem.PomodoroPlant -> Str.POMODORO_PLANT.text()
        RewardItem.MagicIvy -> Str.MAGIC_IVY.text()
        RewardItem.IvyCapacity -> if (notice.amount > 0) Str.IVY_CAPACITY_PLUS.text(notice.amount) else Str.MORE_IVY_CAPACITY.text()
        RewardItem.MushroomCluster -> if (notice.amount > 1) Str.NAME_TIMES.text(Str.MUSHROOM_CLUSTER.text(), notice.amount) else Str.MUSHROOM_CLUSTER.text()
        RewardItem.MoonbellLantern -> if (notice.amount > 1) Str.NAME_TIMES.text(Str.MOONBELL_LANTERN.text(), notice.amount) else Str.MOONBELL_LANTERN.text()
    }
    fun line(notice: RewardNotice): String = when (notice.item) {
        RewardItem.TodoTree -> Str.REWARD_LINE_TODO.text()
        RewardItem.PomodoroPlant -> Str.REWARD_LINE_POMODORO.text()
        RewardItem.MagicIvy -> Str.IVY_LINE.text()
        RewardItem.IvyCapacity -> Str.REWARD_LINE_CAPACITY.text()
        RewardItem.MushroomCluster -> Str.REWARD_LINE_MUSHROOM.text()
        RewardItem.MoonbellLantern -> Str.REWARD_LINE_LANTERN.text()
    }
    /** The extra line of a claim that also added Grass Patches; null when it added none. */
    fun bonus(notice: RewardNotice): String? = when {
        notice.grass <= 0 -> null
        notice.grass == 1 -> Str.GRASS_BONUS_ONE.text()
        else -> Str.GRASS_BONUS_MANY.text(notice.grass)
    }
    val BONUS_ICON: Int get() = R.drawable.inventory_grass_patch
    fun icon(item: RewardItem): Int = when (item) {
        RewardItem.TodoTree -> R.drawable.reward_todo_tree
        RewardItem.PomodoroPlant -> R.drawable.reward_pomodoro_plant
        RewardItem.MagicIvy, RewardItem.IvyCapacity -> R.drawable.reward_magic_ivy
        RewardItem.MushroomCluster -> R.drawable.reward_mushroom_cluster
        RewardItem.MoonbellLantern -> R.drawable.reward_moonbell_lantern
    }
}

/**
 * The first waiting popup once its seed celebration has had time to play; null before that and when
 * nothing waits. Both spaces read the same profile-owned list, so a space switch shows it again.
 */
@Composable
internal fun rememberDueReward(delivery: RewardDelivery): RewardNotice? {
    val state by delivery.state.collectAsState()
    val notice = state.notices.firstOrNull()
    var dueId by remember(delivery) { mutableStateOf<Long?>(null) }
    LaunchedEffect(delivery, notice?.id) {
        if (notice != null) {
            delay((notice.readyAtMs - delivery.now()).coerceAtLeast(0)); dueId = notice.id
            com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.rewardPopupShown(delivery, notice.id)
        }
    }
    return notice?.takeIf { it.id == dueId }
}

/** Stateless "item received" dialog. Confirm only clears the in-memory hold; it grants nothing. */
@Composable
internal fun RewardPopupPanel(notice: RewardNotice, onConfirm: () -> Unit, modifier: Modifier = Modifier) {
    EnchantedPanel(modifier.fillMaxSize().semantics { contentDescription = "Reward received: ${RewardCopy.name(notice)}" }, GardenPalette.MagicGold) {
        Column(Modifier.fillMaxSize().padding(GardenSpace.Medium), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(GardenSpace.Small)) {
            Text(RewardCopy.TITLE, color = GardenText.Supporting, style = TextStyle(fontSize = GardenType.Body, lineHeight = 30.sp), maxLines = 1)
            Text(RewardCopy.name(notice), color = GardenText.Title, style = TextStyle(fontSize = 32.sp, lineHeight = 40.sp), maxLines = 1)
            // domain_visual: the reward icon rendered from the plant model; decorative beside its name.
            val bonus = RewardCopy.bonus(notice)
            // The fixed canvas keeps its size: with the extra line the icon is a little smaller.
            Image(painterResource(RewardCopy.icon(notice.item)), contentDescription = null, modifier = Modifier.size(if (bonus == null) 132.dp else 104.dp))
            if (bonus != null) Row(Modifier.height(40.dp).semantics { contentDescription = "Also received: $bonus" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(GardenSpace.Small)) {
                // domain_visual: the Grass Patch icon beside its count.
                Image(painterResource(RewardCopy.BONUS_ICON), contentDescription = null, modifier = Modifier.size(40.dp))
                Text(bonus, color = GardenText.Title, style = TextStyle(fontSize = GardenType.Body, lineHeight = 30.sp), maxLines = 1)
            }
            Text(RewardCopy.line(notice), modifier = Modifier.fillMaxWidth().weight(1f), color = GardenText.Primary,
                style = TextStyle(fontSize = GardenType.Body, lineHeight = 32.sp, textAlign = TextAlign.Center), maxLines = 2)
            MagicButton(RewardCopy.CONFIRM, onConfirm, accessibilityLabel = "Confirm reward")
        }
    }
}
