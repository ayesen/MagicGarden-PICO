package com.ivory.magicgardenspatial.ui.hud

/** Require a stable SDK Shared Space observation before recovering an interrupted transition. */
class WorkspacePresentation {
    private var sharedSince:Long?=null
    fun recover(shared:Boolean,now:Long):Boolean {
        if(!shared) {sharedSince=null;return false}
        val start=sharedSince ?: now.also {sharedSince=it}
        return now-start>=2_000L
    }
}
