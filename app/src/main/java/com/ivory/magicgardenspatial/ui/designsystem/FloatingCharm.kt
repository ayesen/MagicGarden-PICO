package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text

@Composable
fun FloatingCharm(primary: String, caption: String, accent: Color, modifier: Modifier = Modifier, captionColor: Color = accent) {
    EnchantedPanel(modifier,accent) {
        Column(Modifier.fillMaxSize().padding(horizontal=GardenSpace.Medium,vertical=GardenSpace.Small),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.Center) {
            Text(caption,color=captionColor,style=TextStyle(fontSize=GardenType.Caption,lineHeight=28.sp))
            Text(primary,color=GardenPalette.Parchment,style=TextStyle(fontSize=GardenType.CharmTime,lineHeight=52.sp,fontWeight=FontWeight.Medium))
        }
    }
}
