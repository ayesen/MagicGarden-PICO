package com.ivory.magicgardenspatial.domain.developer

import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.TodoTask

enum class DeveloperAction(val title:String,val affected:String) {
    CreateTest("Use isolated test profile","Copy tasks, rewards and timer into an isolated test profile. Protected player files and spatial state stay unchanged."),
    ReturnPlayer("Return to protected player","Stop using the test profile; restore the original player data. No test backups are deleted."),
    Tasks("Reset Tasks","Clear test tasks/completions. Preserve nourishment, receipts, unlocks, capacity and reward-event tombstones."),
    Rewards("Reset Tutorial & Rewards","Reset test tutorial, nourishment, claims, unlocks and capacity. Keep tasks; previously rewarded/completed task IDs remain blocked."),
    All("Reset Test Progress","Clear test tasks, all active/saved/unresolved Ivy, and reset progression to To-Do unlocked, Pomodoro/Ivy locked and nourishment 0/1. Full Space plants are placed on a surface again on the next garden entry. Old task/event IDs remain blocked."),
    RemoveIvy("Remove All Ivy","Immediately remove every active, saved and unresolved Ivy stroke from the CURRENT profile. Pending Ivy callbacks are invalidated. Tasks, rewards and placements are unchanged.");
    val resets get()=this in setOf(Tasks,Rewards,All)
    val clearsIvy get()=this==All || this==RemoveIvy
}

data class DeveloperResetPlan(val tasks:List<TodoTask>,val progression:ProgressionCheckpoint) {
    companion object {
        fun create(action:DeveloperAction,tasks:List<TodoTask>,old:ProgressionCheckpoint,config:PlantRewardConfiguration):DeveloperResetPlan {
            val clear=action==DeveloperAction.Tasks || action==DeveloperAction.All
            val tombstones=old.tasks+tasks.filter {clear || it.completed}.map {it.id}
            val reset=action==DeveloperAction.Rewards || action==DeveloperAction.All
            val progression=if(reset) progressionState(emptyList(),config.stages.first(),0,RewardGrants.initial())
                .checkpoint(config,tombstones,old.sessions)
                else old.copy(tasks=if(action==DeveloperAction.CreateTest || action==DeveloperAction.RemoveIvy) old.tasks else tombstones)
            return DeveloperResetPlan(if(clear) emptyList() else tasks.toList(),progression)
        }
    }
}
