package com.ivory.magicgardenspatial.domain.ivy

/**
 * Player-facing reasons why Plant / Erase Ivy cannot work right now. Pure and read-only: it only
 * explains state that the Ivy session already has; it never changes drawing, binding or storage.
 */
enum class IvyPlayerHint(val text:String) {
    Locked("Ivy is locked. Claim its seed at the Magic Tree first."),
    TrackingDenied("Room scanning is not allowed. Allow it in Settings, then re-enter."),
    TrackingUnavailable("Wall tracking is unavailable. Complete room setup, then re-enter."),
    TrackingStarting("Still looking for your room. Complete room setup if this stays."),
    NoWall("No wall detected. Please complete room setup, then try again."),
    NoController("No controller available. Use a controller to draw Ivy.");

    /** Snapshot of existing session state. [sinceEnterMs] is the time since Plant/Erase was entered. */
    data class Input(val planting:Boolean,val erasing:Boolean,val trackingRunning:Boolean,val trackingStatus:String,
        val eligibleWalls:Int,val controllerSupported:Boolean?,val sinceEnterMs:Long)

    companion object {
        /** Tracking normally reports RUNNING within a moment of entering; do not flash a hint before that. */
        const val TRACKING_GRACE_MS=3_000L
        /** Initial planes arrive shortly after RUNNING (bounded 3 s seed load in the plane session). */
        const val WALL_GRACE_MS=3_500L

        fun resolve(input:Input):IvyPlayerHint? {
            if(!input.planting && !input.erasing) return null
            if(!input.trackingRunning) {
                val status=input.trackingStatus
                val failed=status.startsWith("Plane tracking unavailable") || status.startsWith("Plane tracking failed")
                return when {
                    failed && (status.contains("Security",true) || status.contains("Permission",true)) -> TrackingDenied
                    failed -> TrackingUnavailable
                    input.sinceEnterMs>=TRACKING_GRACE_MS -> TrackingStarting
                    else -> null
                }
            }
            // Erasing targets existing strokes (restored walls included); only planting needs a live wall.
            if(!input.planting) return null
            if(input.eligibleWalls==0) return if(input.sinceEnterMs>=WALL_GRACE_MS) NoWall else null
            if(input.controllerSupported==false) return NoController
            return null
        }
    }
}
