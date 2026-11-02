package com.ivory.magicgardenspatial.ui.timer.components

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.Text

@Composable
internal fun PomodoroHeader(title: String, showBack: Boolean, backEnabled: Boolean, collapseEnabled: Boolean, onBack: () -> Unit, onCollapse: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(48.dp),verticalAlignment=Alignment.CenterVertically) {
            if(showBack)
                MagicButton("<",onBack,enabled=backEnabled,style=MagicButtonStyle.Quiet,compact=true,accessibilityLabel="Back")
            Spacer(Modifier.weight(1f))
            MagicButton("\u2014",onCollapse,enabled=collapseEnabled,style=MagicButtonStyle.Quiet,compact=true,accessibilityLabel="Collapse")
        }
        Box(Modifier.fillMaxWidth().padding(top=GardenSpace.Small).height(48.dp),contentAlignment=Alignment.Center) {
            Text(title,color=GardenPalette.MagicGold,fontSize=32.sp,fontFamily=FontFamily.Serif,maxLines=1)
        }
    }
}
