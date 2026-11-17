package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenNavigationState
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase

/** One logical menu, with mutually exclusive hosts in the existing window and Stage. */
data class MainMenuPresentation(val primaryLabel:String,val sharedHost:Boolean,val fullHost:Boolean,val interactive:Boolean) {
    companion object {
        fun from(state:RoomGardenNavigationState):MainMenuPresentation {
            val full=state.phase==RoomGardenPhase.Garden || state.phase==RoomGardenPhase.Closing
            return MainMenuPresentation(if(full) "Back to Workspace" else "Enter Garden",
                state.phase==RoomGardenPhase.Workspace,full,!state.busy)
        }
    }
}
