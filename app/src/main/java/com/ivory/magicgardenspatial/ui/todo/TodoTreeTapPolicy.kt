package com.ivory.magicgardenspatial.ui.todo

import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate

/** Uses the same press latch as Pomodoro; duplicate releases, grabs and cancels cannot toggle. */
object TodoTreeTapPolicy {
    fun treeTap(expanded: Boolean, gate: TomatoTapGate): Boolean =
        if (gate.acceptTap()) !expanded else expanded
}
