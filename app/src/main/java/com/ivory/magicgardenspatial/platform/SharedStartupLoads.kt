package com.ivory.magicgardenspatial.platform

import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One plant-import owner at a time; Shared may have two child imports, Full stays serial.
 * Holding the lease until cleanup also protects Shared retry after an early Full Space exit.
 * No Entity or resource is cached here.
 */
internal class SharedImportLifetime {
    private val serial=Mutex()
    private val active=AtomicReference<Job?>()

    suspend fun <T> run(block:suspend ()->T):T=serial.withLock {
        val owner=currentCoroutineContext().job
        check(active.compareAndSet(null,owner))
        try {block()} finally {check(active.compareAndSet(owner,null))}
    }

    /** Wait for synchronous IO imports AND their NonCancellable/Main cleanup before Full imports. */
    suspend fun cancelAndJoin() {
        val owner=active.get() ?: return
        check(owner!==currentCoroutineContext().job) {"An import must not join itself"}
        owner.cancelAndJoin()
    }
}

internal object SharedStartupLoads {
    val lifetime=SharedImportLifetime()
}
