package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.model.MainHudPlacement
import com.ivory.magicgardenspatial.domain.model.PotVector

/** Fixed title band and button layout, shared by the canvas and native grab collider. */
object MainHudGrab {
    const val PaddingDp = 24
    const val TitleHeightDp = 64
    const val GapDp = 12
    const val ButtonTopDp = PaddingDp + TitleHeightDp + GapDp
    private const val MetersPerDp = MainHudPlacement.WIDTH / 440f
    val widthMeters = (440 - 2*PaddingDp) * MetersPerDp
    val heightMeters = (TitleHeightDp - 8) * MetersPerDp
    val centerY = MainHudPlacement.HEIGHT/2 - (PaddingDp + TitleHeightDp/2)*MetersPerDp
    const val FrontZ = 0.008f
    const val Depth = 0.008f
    val buttonCenterY = MainHudPlacement.HEIGHT/2 - (ButtonTopDp + 36)*MetersPerDp
    val buttonTopY = MainHudPlacement.HEIGHT/2 - ButtonTopDp*MetersPerDp
}

/** Input latch and bounded movement only. No UI, native events or save ownership. */
class MainHudDragPolicy {
    var dragging = false
        private set
    var suppressEnter = false
        private set
    fun beginPress() { if(!dragging) suppressEnter = false }
    fun start(grabTarget: Boolean): Boolean {
        if(!grabTarget || dragging) return false
        dragging = true; suppressEnter = true
        return true
    }
    fun move(position: PotVector, delta: PotVector, half: PotVector): PotVector? =
        if(!dragging) null else MainHudPlacement.constrain(
            PotVector(position.x+delta.x,position.y+delta.y,position.z+delta.z),half)
    fun release(): Boolean {
        if(!dragging) return false
        dragging = false
        return true
    }
}
