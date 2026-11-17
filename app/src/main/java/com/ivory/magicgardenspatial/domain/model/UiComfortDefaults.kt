package com.ivory.magicgardenspatial.domain.model

/**
 * Default heights for UI the player has not placed yet. Pure numbers only: saved placements always
 * win, and nothing here moves a plant or a saved panel.
 *
 * Full Space values are Stage-local metres and assume the Stage origin is at floor level (what the
 * emulator shows; not verified on a headset). A measured eye height is used only when it is
 * plausible for a seated or standing person; anything else falls back to [NominalEyeHeight], so an
 * eye-level tracking origin or a bad sample cannot throw the UI to the floor or the ceiling.
 */
object UiComfortDefaults {
    const val NominalEyeHeight=1.60f
    const val MinEyeHeight=0.95f
    const val MaxEyeHeight=2.05f
    /** Panel bottoms stay above the 1.05 m Magic Tree at its default pose. */
    const val FullMinPanelBottom=1.12f
    const val FullMenuBottomBelowEye=0.20f     // 0.16 m panel: centre about 12 cm below the eyes.
    const val FullToolbarBottomBelowEye=0.32f  // 0.135 m panel: centre about 25 cm below the eyes.
    /**
     * Shared Space: fraction of the volume half-height. The system, not the app, places the volume.
     * Slightly above mid height: at -0.10 the menu (in front) covered the Collapse button of the expanded
     * To-Do panel behind it in the emulator view; at +0.10 its bottom edge clears the plant panels.
     */
    const val SharedMenuHeightFraction=0.10f

    fun eyeHeight(measured:Float?):Float =
        measured?.takeIf { it.isFinite() && it in MinEyeHeight..MaxEyeHeight } ?: NominalEyeHeight
    fun measured(value:Float?)=value!=null && value.isFinite() && value in MinEyeHeight..MaxEyeHeight
    fun fullMenuBottom(eye:Float?)=maxOf(eyeHeight(eye)-FullMenuBottomBelowEye,FullMinPanelBottom)
    fun fullToolbarBottom(eye:Float?)=maxOf(eyeHeight(eye)-FullToolbarBottomBelowEye,FullMinPanelBottom)
    fun sharedMenuReference(half:PotVector)=PotVector(half.x*.72f,half.y*SharedMenuHeightFraction,half.z*.82f)
}
