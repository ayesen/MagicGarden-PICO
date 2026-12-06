package com.ivory.magicgardenspatial.domain.progression

const val MAX_SEEDS_PER_TYPE = 1_000_000

/** Pure shared reducer used for validation, historical receipt replay and atomic live claims. */
internal data class RewardGrants(val plants: Set<PlantTypeId>,val features: Set<FeatureId>,
    val capacity: Int,val seeds: Map<PlantTypeId,Int>) {
    fun apply(stage: PlantRewardStage, strict: Boolean = true): RewardGrants {
        val plants=plants.toMutableSet(); val features=features.toMutableSet(); val seeds=seeds.toMutableMap()
        var capacity=capacity
        require(stage.rewards.count {it is PlantReward.UpgradeMagicIvyCapacity || it is PlantReward.SetMagicIvyCapacity || it is PlantReward.AddMagicIvyCapacity}<=1) {"Conflicting capacity rewards"}
        if(strict) stage.rewards.forEach {reward -> when(reward) {
            is PlantReward.UnlockPlant -> require(reward.type in RewardRegistry.plants) {"Unknown plant: ${reward.type.value}"}
            is PlantReward.GrantSeeds -> require(reward.type in RewardRegistry.plants) {"Unknown seed plant: ${reward.type.value}"}
            is PlantReward.UnlockFeature -> require(reward.feature in RewardRegistry.features) {"Unknown feature: ${reward.feature.value}"}
            else -> Unit
        }}
        // Bundle order does not make a seed/capacity reward fail just because its unlock is listed later.
        stage.rewards.filterIsInstance<PlantReward.UnlockPlant>().forEach {
            require(plants.add(it.type)) {"Plant already unlocked: ${it.type.value}"}
            if(it.type==PlantTypes.MagicIvy) capacity=IvyRewardCapacity.Initial
        }
        for(reward in stage.rewards) when(reward) {
            is PlantReward.UnlockPlant -> Unit
            is PlantReward.UnlockFeature -> require(features.add(reward.feature)) {"Feature already unlocked: ${reward.feature.value}"}
            is PlantReward.GrantSeeds -> {
                require(reward.type in plants) {"Seed plant must be unlocked"}
                val count=Math.addExact(seeds[reward.type] ?: 0,reward.quantity)
                require(count<=MAX_SEEDS_PER_TYPE) {"Seed quantity overflow"}; seeds[reward.type]=count
            }
            is PlantReward.UpgradeMagicIvyCapacity -> {
                require(PlantTypes.MagicIvy in plants && reward.capacity>capacity) {"Ivy upgrade must increase capacity"}
                capacity=reward.capacity
            }
            is PlantReward.SetMagicIvyCapacity -> {
                require(PlantTypes.MagicIvy in plants && reward.capacity>=capacity) {"Ivy SET cannot downgrade or precede unlock"}
                capacity=reward.capacity
            }
            is PlantReward.AddMagicIvyCapacity -> {
                require(PlantTypes.MagicIvy in plants) {"Ivy ADD requires unlock"}
                capacity=Math.addExact(capacity,reward.amount)
                require(capacity<=IvyRewardCapacity.AbsoluteMaximum) {"Ivy capacity exceeds 10"}
            }
        }
        return RewardGrants(plants,features,capacity,seeds)
    }
    companion object { fun initial()=RewardGrants(setOf(PlantTypes.ToDoTree),emptySet(),0,mapOf(PlantTypes.ToDoTree to 1)) }
}

object RewardRegistry {
    val plants: Set<PlantTypeId> = java.util.Collections.unmodifiableSet(setOf(PlantTypes.ToDoTree,PlantTypes.PomodoroPlant,PlantTypes.MagicIvy,PlantTypes.MushroomCluster,PlantTypes.MoonbellLantern))
    val features: Set<FeatureId> = java.util.Collections.unmodifiableSet(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection))
}
