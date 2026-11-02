package com.ivory.magicgardenspatial.ui.roomgarden

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RoomGardenNavigationTest {
    @Test fun repeatedEntryAndExitOwnOneSession() = runBlocking {
        val nav=RoomGardenNavigation()
        var opens=0; var closes=0
        repeat(5) {
            nav.enter { opens++; RoomGardenOpenResult.Allowed }
            nav.enter { error("Duplicate entry") }
            assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
            nav.exit { closes++ }
            nav.exit { error("Duplicate exit") }
            assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase)
        }
        assertEquals(5,opens); assertEquals(5,closes)
    }

    @Test fun concurrentEntryIsIgnored() = runBlocking {
        val nav=RoomGardenNavigation()
        val started=CompletableDeferred<Unit>(); val finish=CompletableDeferred<Unit>()
        val job=launch { nav.enter { started.complete(Unit); finish.await(); RoomGardenOpenResult.Allowed } }
        started.await()
        assertTrue(nav.state.value.busy)
        nav.enter { error("Concurrent entry") }
        finish.complete(Unit); job.join()
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
    }

    @Test fun deniedAndFailedEntryCanRetry() = runBlocking {
        val nav=RoomGardenNavigation()
        nav.enter { RoomGardenOpenResult.NotAllowed }
        assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase); assertNotNull(nav.state.value.error)
        nav.enter { throw IllegalStateException("Service unavailable") }
        assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase); assertNotNull(nav.state.value.error)
        nav.enter { RoomGardenOpenResult.Allowed }
        assertNull(nav.state.value.error)
    }

    @Test fun failedExitKeepsReturnControlUsable() = runBlocking {
        val nav=RoomGardenNavigation()
        nav.enter { RoomGardenOpenResult.Allowed }
        nav.exit { throw IllegalStateException("Service unavailable") }
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        assertFalse(nav.state.value.busy); assertNotNull(nav.state.value.error)
        nav.exit { }
        assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase)
    }

    @Test fun oldSceneDisposalCannotResetNewScene() {
        val nav=RoomGardenNavigation()
        val old=nav.sceneAttached(); val current=nav.sceneAttached()
        nav.sceneDisposed(old)
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        nav.sceneDisposed(current); nav.sceneDisposed(current)
        assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase)
    }

    @Test fun entryWaitsForClosingSceneToReleaseItsRoot() = runBlocking {
        val nav=RoomGardenNavigation()
        val token=nav.sceneAttached()
        nav.exit { }
        assertEquals(RoomGardenPhase.Closing,nav.state.value.phase)
        nav.enter { error("Closing root must be released before another entry") }
        nav.sceneDisposed(token)
        nav.enter { RoomGardenOpenResult.Allowed }
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
    }

    @Test fun initiatingCompositionCancellationDoesNotInterruptAcceptedTransition() = runBlocking {
        val nav=RoomGardenNavigation()
        val started=CompletableDeferred<Unit>(); val finish=CompletableDeferred<Unit>()
        val job=launch { nav.enter { started.complete(Unit); finish.await(); RoomGardenOpenResult.Allowed } }
        started.await(); job.cancel(); finish.complete(Unit); job.join()
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
    }
}
