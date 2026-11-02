package com.ivory.magicgardenspatial.platform

import android.os.SystemClock
import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/** Monotonic stage telemetry. First-draw means draw submission, not compositor presentation. */
object StartupTrace {
    private val start=SystemClock.elapsedRealtime()
    private val seen=ConcurrentHashMap.newKeySet<String>()
    fun mark(stage: String, detail: String="") {
        Log.i("MagicGardenStartup","stage=$stage elapsedMs=${SystemClock.elapsedRealtime()-start} monoMs=${SystemClock.elapsedRealtime()} pid=${Process.myPid()} thread=${Thread.currentThread().name} $detail")
    }
    fun once(stage: String) { if(seen.add(stage)) mark(stage) }
    fun now()=SystemClock.elapsedRealtime()
}
