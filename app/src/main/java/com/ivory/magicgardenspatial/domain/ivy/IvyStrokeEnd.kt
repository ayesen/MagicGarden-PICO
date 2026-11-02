package com.ivory.magicgardenspatial.domain.ivy

enum class IvyEndCategory { TriggerRelease, MissingWallHit, TrackingTimeout, ExcessiveDistance,
    PlaneChanged, GeometryInvalid, InputGap, ModeExit, InputLifecycle, Capacity, InputError }

/** One record per real end, including discarded marks. No SDK/render state or invented raw points. */
data class IvyStrokeEnd(val id:Long,val planeId:String,val targetPlaneId:String?,val reason:String,
    val timeMs:Long,val sampleIntervalMs:Long,val distance:Float,val allowedDistance:Float,
    val missDurationMs:Long,val rawCount:Int,val pointCount:Int,
    val maxSampleIntervalMs:Long,val maxSampleDistance:Float,val maxSampleSpeed:Float) {
    val category:IvyEndCategory get()=when(reason) {
        "release" -> IvyEndCategory.TriggerRelease
        "ray_gap_timeout" -> IvyEndCategory.MissingWallHit
        "tracking_gap_timeout" -> IvyEndCategory.TrackingTimeout
        "input_jump","gap_too_large" -> IvyEndCategory.ExcessiveDistance
        "changed_wall" -> IvyEndCategory.PlaneChanged
        "coordinate_invalid","wall_removed_or_invalid","surface_gap","plane_pose_jump" -> IvyEndCategory.GeometryInvalid
        "input_gap" -> IvyEndCategory.InputGap
        "exit" -> IvyEndCategory.ModeExit
        "fresh_down_after_missing_up" -> IvyEndCategory.InputLifecycle
        "raw_limit","point_limit","session_point_limit" -> IvyEndCategory.Capacity
        else -> IvyEndCategory.InputError
    }
}
