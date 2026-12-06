package com.ivory.magicgardenspatial.ui.roomgarden.components

import com.ivory.magicgardenspatial.domain.text.Str
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.content.roomgarden.IvyPlantingUiState
import com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.Text

/** Stage-owned AttachmentPanel tools; window-attached Augment/Toolbar requires a WindowContainer. */
@Composable
internal fun IvyPlantingToolbar(state:IvyPlantingUiState,ready:Boolean,onEnter:()->Unit,onExit:()->Unit,onErase:()->Unit,plantUnlocked:Boolean=true,
    /** MVP B1: spatial data access is missing. Shown under an unlocked Plant Ivy and while editing. */
    accessHint:String?=null) {
    EnchantedPanel(Modifier.fillMaxSize().semantics { contentDescription="Wall planting tools" }) {
        Column(Modifier.fillMaxSize().padding(horizontal=10.dp,vertical=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                MagicButton(Str.PLANT_IVY.text(),onEnter,enabled=ready && plantUnlocked && !state.planting)
                if(state.editing) MagicButton(if(state.erasing) Str.EXIT_ERASING.text() else Str.EXIT_PLANTING.text(),onExit,style=MagicButtonStyle.Secondary)
                MagicButton(Str.ERASE_IVY.text(),onErase,enabled=ready && !state.erasing,style=MagicButtonStyle.Quiet)
            }
            // One fixed line: a blocking reason replaces the routine status instead of failing silently.
            val hint=accessHint?.takeIf { state.editing } ?: state.hint
                ?: IvyPlayerHint.Locked.text.takeIf { ready && !plantUnlocked && !state.editing } ?: accessHint
            if(hint!=null) Text(hint,color=GardenText.Alert,fontSize=GardenType.Minimum,maxLines=1,overflow=TextOverflow.Ellipsis,
                modifier=Modifier.semantics { contentDescription="Ivy hint: $hint" })
            // MVP B4: player guidance only. The raw session status (path counts, unresolved/parked) stays in DEV.
            else Text(state.guidance ?: " ",color=GardenText.Supporting,fontSize=GardenType.Minimum,maxLines=1,
                overflow=TextOverflow.Ellipsis)
        }
    }
}
