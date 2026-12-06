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
    private fun over(top: Color, base: Color): Color { val a=top.alpha
        return Color(top.red*a+base.red*(1-a),top.green*a+base.green*(1-a),top.blue*a+base.blue*(1-a)) }
    /** The colour the player sees for a pair: its background drawn over the panel, its text drawn over that. */
    private fun assertPair(name: String, pair: GardenSurface) {
        val background=over(pair.background,GardenPalette.ForestInk)
        for((role,colour) in listOf("text" to pair.text,"muted" to pair.muted)) {
            val seen=over(colour,background)
            assertTrue("$name $role contrast ${contrast(seen,background)} must be >=4.5",contrast(seen,background)>=4.5)
            // Direction rule: dark ink on light fills, light text on dark surfaces. Never the same side.
            if(luminance(background)>0.3) assertTrue("$name $role must be dark on a light fill",luminance(seen)<0.15)
            else assertTrue("$name $role must be light on a dark surface",luminance(seen)>0.3)
        }
    }
    @Test fun everySurfacePairKeepsItsTextReadableOnItsOwnBackground() {
        val names=listOf("Panel","Gold","Sage","Quiet","Disabled")
        GardenSurfaces.all.forEachIndexed { index,pair -> assertPair(names[index],pair) }
        assertTrue(GardenSurfaces.all.size==names.size)
    }
    @Test fun textInputIsDarkInkOnTheYellowFieldInEveryStateTheSdkDraws() {
        // QA: the first fix set light text for a dark resting fill, but the SDK replaces the whole fill
        // with focusedColor (then gold) while focused, and the old test only checked the resting fill.
        // Every fill the field can show is listed in GardenField.states and checked against the text.
        assertTrue(GardenField.states.size==2)
        GardenField.states.forEachIndexed { index,pair ->
            assertPair("field state $index",pair)
            assertTrue("the field is yellow",over(pair.background,GardenPalette.ForestInk)==GardenPalette.MagicGold)
            assertTrue("field text belongs to the fill it is drawn on",GardenField.Text==pair.text && GardenField.Placeholder==pair.muted)
        }
        // Same ink as the Add task button; the placeholder is that ink, translucent.
        assertTrue(GardenField.Text==GardenSurfaces.Gold.text && GardenField.Text==GardenPalette.ForestInk)
        assertTrue(GardenField.Placeholder==GardenPalette.ForestInk.copy(alpha=GardenField.Placeholder.alpha) && GardenField.Placeholder.alpha<1f)
    }
    @Test fun theTodoCheckMarkIsClearOnThePanelAndItsTickIsClearOnTheMark() {
        // Open: cream outline on the dark panel. Done: solid cream with a dark tick.
        assertTrue(contrast(GardenCheck.Mark,GardenSurfaces.Panel.background)>=7.0)
        assertTrue(contrast(GardenCheck.OnMark,GardenCheck.Mark)>=7.0)
        // The guide's gold ring is drawn on the dark panel, not on the cream mark.
        assertTrue(contrast(GardenPalette.MagicGold,GardenSurfaces.Panel.background)>=4.5)
    }
    @Test fun activeControllerButtonLabelsHaveStrongContrast() {
        assertTrue(contrast(GardenPalette.ForestInk,GardenPalette.MagicGold)>=4.5)
        assertTrue(contrast(GardenPalette.ForestInk,GardenPalette.SageGreen)>=4.5)
    }
}
