package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenNavigationState
import com.ivory.magicgardenspatial.ui.roomgarden.RoomGardenPhase

/** One logical menu, with mutually exclusive hosts in the existing window and Stage. */
data class MainMenuPresentation(val sharedHost:Boolean,val fullHost:Boolean,val interactive:Boolean) {
    /** Read in the current language each time it is shown. */
    val primaryLabel:String get()=if(fullHost) Str.BACK_TO_WORKSPACE.text() else Str.ENTER_GARDEN.text()
    companion object {
        fun from(state:RoomGardenNavigationState):MainMenuPresentation {
            val full=state.phase==RoomGardenPhase.Garden || state.phase==RoomGardenPhase.Closing
            return MainMenuPresentation(state.phase==RoomGardenPhase.Workspace,full,!state.busy)
        }
    }
}
