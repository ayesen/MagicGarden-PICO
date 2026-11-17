package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class GardenContrastTest {
    private fun luminance(c: Color): Double {
        fun linear(v: Float) = if(v<=0.04045f) v/12.92 else ((v+0.055)/1.055).pow(2.4)
        return 0.2126*linear(c.red)+0.7152*linear(c.green)+0.0722*linear(c.blue)
    }
    private fun contrast(a: Color,b: Color): Double {
        val x=luminance(a); val y=luminance(b)
        return (maxOf(x,y)+0.05)/(minOf(x,y)+0.05)
    }
    @Test fun textAndStateAccentsAreReadableEvenOverBrightPassthrough() {
        val background=GardenPalette.ForestInk
        val bright=Color(background.red*0.98f+0.02f,background.green*0.98f+0.02f,background.blue*0.98f+0.02f)
        for(text in listOf(GardenPalette.Parchment,GardenPalette.SageGreen,GardenPalette.TomatoCoral,GardenPalette.MysticLilac,GardenPalette.MagicGold,GardenPalette.DreamBlue)) {
            assertTrue("Active text contrast must be >=4.5",contrast(text,bright)>=4.5)
        }
    }
    @Test fun everySemanticTextRoleIsReadableOnThePanelSurface() {
        // Polish: UI text uses GardenText roles. Panel roles must be light on the dark surface.
        for(role in listOf(GardenText.Primary,GardenText.Supporting,GardenText.Title,GardenText.Alert)) {
            assertTrue("panel role contrast must be >=4.5",contrast(role,GardenPalette.ForestInk)>=4.5)
            assertTrue("panel roles are light, never dark ink",luminance(role)>0.3)
        }
        // The panel default content colour is the primary role (>= 7:1, AAA for body text).
        assertTrue(contrast(GardenText.Primary,GardenPalette.ForestInk)>=7.0)
        // Dark ink is reserved for filled controls.
        assertTrue(contrast(GardenText.OnControl,GardenPalette.MagicGold)>=4.5)
        assertTrue(contrast(GardenText.OnControl,GardenPalette.SageGreen)>=4.5)
        assertTrue(contrast(GardenPalette.DisabledContent,GardenPalette.DisabledContainer)>=4.5)
        assertTrue(GardenType.Minimum.value>=20f)
    }
    @Test fun activeControllerButtonLabelsHaveStrongContrast() {
        assertTrue(contrast(GardenPalette.ForestInk,GardenPalette.MagicGold)>=4.5)
        assertTrue(contrast(GardenPalette.ForestInk,GardenPalette.SageGreen)>=4.5)
    }
}
