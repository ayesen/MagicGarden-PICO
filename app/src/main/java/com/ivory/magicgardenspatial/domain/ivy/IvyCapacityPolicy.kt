package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.progression.IvyRewardCapacity
import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState

enum class IvyCapacitySource { Progression, DevelopmentAccess, DeveloperOverride }
data class IvyCapacitySelection(val limit: Int, val source: IvyCapacitySource)

/** Read-only bridge: neither QA overrides nor current development access grant progression rewards. */
object IvyCapacityPolicy {
    /**
     * MVP B4: Plant Ivy is locked for every profile until the Magic Ivy reward is claimed (capacity above 0).
     * Capacity math is unchanged: Ivy drawn before the lock stays visible and erasable.
     */
    fun canPlant(state:PlantProgressionState)=state.ivyCapacity>0
    fun resolve(state: PlantProgressionState, debuggable: Boolean, override: Int? = null): IvyCapacitySelection {
        if (debuggable && override != null) {
            require(override in setOf(2,3,10)) { "QA capacity override must be 2, 3 or 10" }
            return IvyCapacitySelection(override,IvyCapacitySource.DeveloperOverride)
        }
        // Before the reward, planting is locked (canPlant); this limit only keeps earlier strokes rendered.
        val unlocked=state.ivyCapacity
        return if(unlocked==0) IvyCapacitySelection(IvyRewardCapacity.Initial,IvyCapacitySource.DevelopmentAccess)
        else {
            require(unlocked in IvyRewardCapacity.Initial..IvyStrokeTuning.MAX_IVY_STROKES)
            IvyCapacitySelection(unlocked,IvyCapacitySource.Progression)
        }
    }
}
