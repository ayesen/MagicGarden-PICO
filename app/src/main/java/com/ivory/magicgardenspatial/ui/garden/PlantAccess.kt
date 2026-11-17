package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.domain.progression.PlantProgressionState
import com.ivory.magicgardenspatial.domain.progression.PlantTypes

/** Trust restored grants, not a new-player flag or the current reward-table definition. */
object PlantAccess {
    fun pomodoro(state: PlantProgressionState) = PlantTypes.PomodoroPlant in state.unlockedPlants
}
