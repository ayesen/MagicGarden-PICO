package com.ivory.magicgardenspatial.domain.progression

import com.ivory.magicgardenspatial.domain.bottle.MagicBottleConfig
import com.ivory.magicgardenspatial.domain.bottle.MagicBottleState

/** Schema 2 adds immutable claim receipts, pinned active offer and seed quantities. Null receipts mean schema 1. */
data class ProgressionCheckpoint(
    val configuration: String, val claimedStages: List<String>, val stage: Int, val energy: Int,
    val requiredEnergy: Int, val plants: Set<String>, val features: Set<String>, val ivyCapacity: Int,
    val tasks: Set<String>, val sessions: Set<String>,
    val claimedDefinitions: List<PlantRewardStage>? = null,
    val activeDefinition: PlantRewardStage? = null,
    val seeds: Map<String,Int>? = null,
) {
    fun restore(config: PlantRewardConfiguration, includeNewStages: Boolean = true): PlantProgressionState {
        val legacy=if(claimedDefinitions==null) configuration.split(";").map(::stageFromKey) else null
        if(legacy!=null) {
            require(legacy.isNotEmpty() && stageKey(legacy.first())==stageKey(FixedTutorial.Pomodoro)) {"Invalid legacy tutorial"}
            require(legacy.map {it.id}.distinct().size==legacy.size)
            require(claimedStages==legacy.take(claimedStages.size).map {it.id}) {"Invalid legacy claims"}
            require(claimedStages.size<=legacy.size)
        }
        val history=claimedDefinitions ?: legacy!!.take(claimedStages.size)
        require(history.size<=10_000 && history.map {it.id}==claimedStages && claimedStages.distinct().size==claimedStages.size) {"Invalid claim receipts"}
        if(history.isNotEmpty()) require(stageKey(history.first())==stageKey(FixedTutorial.Pomodoro)) {"Tutorial receipt changed"}
        var grants=RewardGrants.initial()
        for(receipt in history) grants=grants.apply(receipt,config.strictRegistry)
        require(plants==grants.plants.map {it.value}.toSet() && features==grants.features.map {it.value}.toSet()) {"Unlocks do not match receipts"}
        require(ivyCapacity==grants.capacity) {"Capacity does not match receipts"}
        if(claimedDefinitions!=null) require(seeds==grants.seeds.mapKeys {it.key.value}) {"Seed quantities do not match receipts"}
        require((tasks+sessions).all {it.isNotBlank() && it.length<=1024}) {"Invalid reward identity"}
        val pinned=if(legacy!=null) legacy.getOrNull(history.size) else activeDefinition
        require(stage==if(pinned==null) 0 else history.size+1)
        require(requiredEnergy==(pinned?.requiredEnergy ?: 0)) {"Invalid bottle target"}
        require(if(pinned==null) energy==0 else energy in 0..pinned.requiredEnergy)
        require(pinned==null || pinned.id !in claimedStages) {"Active offer already claimed"}
        if(history.isEmpty()) require(pinned!=null && stageKey(pinned)==stageKey(FixedTutorial.Pomodoro)) {"Fixed tutorial required"}
        else require(pinned?.id!=FixedTutorial.Pomodoro.id)
        // A completed old table can gain new stages, without replaying or reinterpreting any receipt.
        val active=pinned ?: if(includeNewStages) config.stages.firstOrNull {it.id !in claimedStages} else null
        if(active!=null) grants.apply(active,config.strictRegistry) // Table/history conflicts fail closed.
        return progressionState(history,active,if(pinned==null) 0 else energy,grants)
    }
}

internal fun progressionState(history: List<PlantRewardStage>,active: PlantRewardStage?,energy: Int,grants: RewardGrants): PlantProgressionState {
    val bottle=active?.let { MagicBottleState(history.size+1,energy,
        MagicBottleConfig(stageRequirements=history.map {it.requiredEnergy}+it.requiredEnergy)) }
    return PlantProgressionState(bottle,active,grants.plants,grants.features,grants.capacity,
        history.map {it.id}.toSet(),history,grants.seeds)
}

internal fun stageKey(stage: PlantRewardStage): String = stage.id+":"+stage.requiredEnergy+":"+stage.rewards.joinToString(",") {reward -> when(reward) {
    is PlantReward.UnlockPlant -> "plant="+reward.type.value
    is PlantReward.UnlockFeature -> "feature="+reward.feature.value
    is PlantReward.UpgradeMagicIvyCapacity -> "ivy="+reward.capacity
    is PlantReward.SetMagicIvyCapacity -> "set_ivy="+reward.capacity
    is PlantReward.AddMagicIvyCapacity -> "add_ivy="+reward.amount
    is PlantReward.GrantSeeds -> "seed="+reward.type.value+"="+reward.quantity
} }

internal fun stageFromKey(key: String): PlantRewardStage {
    val parts=key.split(":"); require(parts.size==3)
    return PlantRewardStage(parts[0],parts[1].toInt(),parts[2].split(",").map {
        val pair=it.split("=")
        require(pair.size==2 || (pair.size==3 && pair[0]=="seed"))
        when(pair[0]) {
            "plant" -> PlantReward.UnlockPlant(PlantTypeId(pair[1]))
            "feature" -> PlantReward.UnlockFeature(FeatureId(pair[1]))
            "ivy" -> PlantReward.UpgradeMagicIvyCapacity(pair[1].toInt())
            "set_ivy" -> PlantReward.SetMagicIvyCapacity(pair[1].toInt())
            "add_ivy" -> PlantReward.AddMagicIvyCapacity(pair[1].toInt())
            "seed" -> PlantReward.GrantSeeds(PlantTypeId(pair[1]),pair[2].toInt())
            else -> throw IllegalArgumentException("Unknown saved reward")
        }
    })
}
internal fun PlantRewardConfiguration.persistenceKey(): String = stages.joinToString(";",transform=::stageKey)

interface ProgressionRepository {
    fun load(): ProgressionCheckpoint?
    fun save(checkpoint: ProgressionCheckpoint)
}
internal fun PlantProgressionState.checkpoint(config: PlantRewardConfiguration,tasks:Set<String>,sessions:Set<String>) =
    ProgressionCheckpoint(config.persistenceKey(),claimedRewards.map {it.id},bottle?.rewardStage ?: 0,
        bottle?.energy ?: 0,bottle?.requiredEnergy ?: 0,unlockedPlants.map {it.value}.toSet(),
        unlockedFeatures.map {it.value}.toSet(),ivyCapacity,tasks.toSet(),sessions.toSet(),
        claimedRewards.toList(),currentStage,seedQuantities.mapKeys {it.key.value})
