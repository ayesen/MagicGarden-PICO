package com.ivory.magicgardenspatial.ui.reward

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
    const val TITLE = "You received"
    const val CONFIRM = "Confirm"
    /** Longest name / description the 520 x 440 dp popup is sized for (one 32 sp line, two 24 sp lines). */
    const val MAX_NAME = 22
    const val MAX_LINE = 60

    fun name(notice: RewardNotice): String = when (notice.item) {
        RewardItem.TodoTree -> "To-Do Tree"
        RewardItem.PomodoroPlant -> "Pomodoro Plant"
        RewardItem.MagicIvy -> "Magic Ivy"
        RewardItem.IvyCapacity -> if (notice.amount > 0) "Ivy capacity +${notice.amount}" else "More Ivy capacity"
    }
    fun line(notice: RewardNotice): String = when (notice.item) {
        RewardItem.TodoTree -> "Turn your tasks into growth."
        RewardItem.PomodoroPlant -> "Time your focus and your rest."
        RewardItem.MagicIvy -> "Draw living ivy on your walls."
        RewardItem.IvyCapacity -> "Your garden can hold more ivy."
    }
    fun icon(item: RewardItem): Int = when (item) {
        RewardItem.TodoTree -> R.drawable.reward_todo_tree
        RewardItem.PomodoroPlant -> R.drawable.reward_pomodoro_plant
        RewardItem.MagicIvy, RewardItem.IvyCapacity -> R.drawable.reward_magic_ivy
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
        if (notice != null) { delay((notice.readyAtMs - delivery.now()).coerceAtLeast(0)); dueId = notice.id }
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
            Image(painterResource(RewardCopy.icon(notice.item)), contentDescription = null, modifier = Modifier.size(132.dp))
            Text(RewardCopy.line(notice), modifier = Modifier.fillMaxWidth().weight(1f), color = GardenText.Primary,
                style = TextStyle(fontSize = GardenType.Body, lineHeight = 32.sp, textAlign = TextAlign.Center), maxLines = 2)
            MagicButton(RewardCopy.CONFIRM, onConfirm, accessibilityLabel = "Confirm reward")
        }
    }
}
