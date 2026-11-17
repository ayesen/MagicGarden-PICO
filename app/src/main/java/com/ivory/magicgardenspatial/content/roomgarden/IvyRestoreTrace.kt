package com.ivory.magicgardenspatial.content.roomgarden

/** Submission markers are not optical visibility. Host frame sampling measures presentation separately. */
internal object IvyRestoreTrace {
    fun mark(stage:String,detail:String="") {
        android.util.Log.i("MagicGardenIvyRestore","stage=$stage monoMs=${android.os.SystemClock.elapsedRealtime()} thread=${Thread.currentThread().name} $detail")
    }
}
