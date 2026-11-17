package com.ivory.magicgardenspatial.platform

/** Local development opt-in: change to true and rebuild to exercise placeholder pots. */
internal object DeveloperFeatures {
    const val experimentalFlowerpots = false
    /** Legacy hidden standalone panel. Diagnostics now open from DEV in debug APKs without rebuilding. */
    const val surfacePlacementDebugUi = false
    /** Local QA only: null = normal progression; debug APKs may opt into 2, 3 or 10. Rebuild to change. */
    val ivyCapacityOverride: Int? = null
}
