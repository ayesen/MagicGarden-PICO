package com.ivory.magicgardenspatial.ui.designsystem

/** Presentation dimensions only; no timer/session dependency. */
data class ProjectionProfile(val widthDp: Int, val heightDp: Int, val widthMeters: Float) {
    // SDK attachment sizes are creation-time values; a different canvas needs a different identity.
    val attachmentId get() = "tomato-timer-${widthDp}x${heightDp}"
    val heightMeters get() = widthMeters * heightDp / widthDp
}
object GardenProjection {
    val Expanded = ProjectionProfile(760,520,0.46f)
    val Compact = ProjectionProfile(360,112,0.20f)
    const val PlantGapMeters = 0.024f
    const val RevealMillis = 200
    fun profile(expanded: Boolean) = if(expanded) Expanded else Compact
}
