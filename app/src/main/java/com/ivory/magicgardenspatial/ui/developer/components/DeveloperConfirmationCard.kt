package com.ivory.magicgardenspatial.ui.developer.components

import android.util.Log
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.*

/** Pixel bounds in the native attachment canvas, rather than just semantics presence. */
internal fun Modifier.confirmationBounds(part:String):Modifier=onGloballyPositioned {
    Log.i("MagicGardenDeveloper","DEV_CONFIRM_BOUNDS part=$part measured=${it.size} root=${it.boundsInRoot()}")
}

/** A bounded card within the existing Stage canvas; neither the shell nor body fills its height. */
@Composable
internal fun DeveloperConfirmationCard(action:DeveloperAction,onCancel:()->Unit,onConfirm:()->Unit,
    modifier:Modifier=Modifier,descriptionOverride:String?=null) {
    val summary=when(action) {
        DeveloperAction.Rewards -> "Resets tutorial progress, nourishment, rewards and unlocks for the current test profile."
        DeveloperAction.Tasks -> "Clears tasks and completion states for the current test profile."
        DeveloperAction.All -> "Clears tasks, all Ivy artwork/saved/unresolved records, tutorial progress, nourishment, rewards and unlocks."
        DeveloperAction.RemoveIvy -> "Immediately removes all active, saved and unresolved Ivy from the current profile. Pending Ivy work is invalidated."
        DeveloperAction.CreateTest -> "Copies tasks, progression and timer into an isolated test profile."
        DeveloperAction.ReturnPlayer -> "Returns to your protected player profile. Test progress is not merged."
    }
    val preserved=when(action) {
        DeveloperAction.Rewards -> "Tasks, placements and Ivy artwork will be kept. A backup will be created."
        DeveloperAction.Tasks -> "Nourishment, rewards, unlocks, placements and Ivy will be kept. A backup will be created."
        DeveloperAction.All -> "Placements and other profiles are preserved. A verified backup will be created before reset."
        DeveloperAction.RemoveIvy -> "Tasks, rewards, placements and other profiles stay unchanged. A verified Ivy backup is required."
        DeveloperAction.CreateTest -> "The protected player, placements and Ivy stay unchanged. A backup will be created."
        DeveloperAction.ReturnPlayer -> "Your test profile and backups are kept. Placements and Ivy stay unchanged."
    }
    EnchantedPanel(modifier.widthIn(max=640.dp).fillMaxWidth().heightIn(max=520.dp)
        .semantics {paneTitle="Confirm ${action.title}";contentDescription="Developer reset confirmation"}
        .confirmationBounds("card"),GardenPalette.MagicGold) {
        Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text(if(action==DeveloperAction.RemoveIvy) "Confirm Ivy Removal" else if(action.resets) "Confirm Reset" else "Confirm Profile",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
            Text("${action.title}?",style=PicoTheme.typography.bodyMedium,color=GardenPalette.Parchment)
            Column(Modifier.fillMaxWidth().heightIn(max=200.dp).verticalScroll(rememberScrollState())
                .confirmationBounds("description"),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(descriptionOverride ?: summary,style=PicoTheme.typography.bodyMedium,color=GardenPalette.Parchment)
                Text(preserved,style=PicoTheme.typography.bodyMedium,color=GardenPalette.SageGreen)
                Text(if(action==DeveloperAction.RemoveIvy) "Timers are unchanged." else "Running timers pause without granting a reward.",style=PicoTheme.typography.bodySmall,color=GardenPalette.Parchment)
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                Button(onClick=onCancel,modifier=Modifier.weight(1f).heightIn(min=72.dp).confirmationBounds("cancel")) {Text("Cancel")}
                Button(onClick=onConfirm,modifier=Modifier.weight(1f).heightIn(min=72.dp).confirmationBounds("confirm")) {
                    Text(if(action.resets) "Confirm Reset" else "Confirm")
                }
            }
        }
    }
}
