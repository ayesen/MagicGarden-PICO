package com.ivory.magicgardenspatial.platform

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SharedStartupLoadsTest {
    @Test fun transitionWaitsForUninterruptibleImportAndCleanup()=runBlocking {
        val lifetime=SharedImportLifetime();val started=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        var cleaned=false
        val job=launch {lifetime.run {
            try {withContext(NonCancellable) {started.complete(Unit);finish.await()}}
            finally {withContext(NonCancellable) {yield();cleaned=true}}
        }}
        started.await()
        val transition=async {lifetime.cancelAndJoin()}
        yield();assertFalse(transition.isCompleted);assertFalse(cleaned)
        finish.complete(Unit);transition.await()
        assertTrue(cleaned);assertTrue(job.isCompleted)
        lifetime.run {assertTrue(cleaned)}
    }
    @Test fun retryCannotOverwriteAnImportStillCleaningUp()=runBlocking {
        val lifetime=SharedImportLifetime();val started=CompletableDeferred<Unit>();val release=CompletableDeferred<Unit>()
        val retryEntered=CompletableDeferred<Unit>();var cleaned=false
        val first=launch {lifetime.run {
            try {withContext(NonCancellable) {started.complete(Unit);release.await()}}
            finally {cleaned=true}
        }}
        started.await();first.cancel()
        val retry=launch {lifetime.run {assertTrue(cleaned);retryEntered.complete(Unit)}}
        yield();assertFalse(retryEntered.isCompleted)
        release.complete(Unit);first.join();retry.join();assertTrue(retryEntered.isCompleted)
    }
    @Test fun finishedOrFailedSessionDoesNotRetainItsCoroutine()=runBlocking {
        val lifetime=SharedImportLifetime()
        assertEquals(42,lifetime.run {42})
        lifetime.cancelAndJoin() // Must not accidentally cancel this caller.
        try {lifetime.run<Unit> {error("test failure")};fail("Expected failure")} catch(_:IllegalStateException) {}
        lifetime.cancelAndJoin()
        assertTrue(currentCoroutineContext().isActive)
        assertEquals(7,lifetime.run {7})
    }
}
