package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.domain.model.PotVector

/** Volume-local meters; never follows the menu, head pose, nourishment or reward stage. */
object TreePanelPlacement {
    const val Width=0.28f
    const val Height=Width*280f/440f
    fun fit(current:PotVector?,half:PotVector):PotVector? {
        val limit=PotVector(half.x-Width/2-0.008f,half.y-Height/2-0.008f,half.z-0.02f)
        if(listOf(limit.x,limit.y,limit.z).any {!it.isFinite() || it<0}) return null
        val desired=current ?: PotVector(-half.x*0.55f,half.y*0.68f,half.z*0.8f)
        if(listOf(desired.x,desired.y,desired.z).any {!it.isFinite()}) return null
        return PotVector(desired.x.coerceIn(-limit.x,limit.x),desired.y.coerceIn(-limit.y,limit.y),desired.z.coerceIn(-limit.z,limit.z))
    }
}
