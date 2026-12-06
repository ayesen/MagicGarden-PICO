package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.text.Str

/**
 * Player-facing reasons why Plant / Erase Ivy cannot work right now. Pure and read-only: it only
 * explains state that the Ivy session already has; it never changes drawing, binding or storage.
 */
enum class IvyPlayerHint(private val key:Str) {
    Locked(Str.IVY_HINT_LOCKED),
    TrackingDenied(Str.IVY_HINT_DENIED),
    TrackingUnavailable(Str.IVY_HINT_UNAVAILABLE),
    TrackingStarting(Str.IVY_HINT_STARTING),
    NoWall(Str.IVY_HINT_NO_WALL),
    NoController(Str.IVY_HINT_NO_CONTROLLER);

    /** The hint in the current language. */
    val text:String get()=key.text()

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
