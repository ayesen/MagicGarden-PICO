package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.ui.hud.MainMenuPresentation
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SpaceUiLifecycleTest {
    @Test fun attachmentIdentityCannotAliasAcrossSpacesOrReplacementSessions() {
        val shared=UiAttachmentSession(VisualSpace.Shared,"first")
        val full=UiAttachmentSession(VisualSpace.Full,"first")
        val replacement=UiAttachmentSession(VisualSpace.Shared,"second")
        for(role in listOf("developer-access-220x80","developer-panel-760x900","menu")) {
            assertEquals(shared.id(role),shared.id(role))
            assertEquals(3,setOf(shared.id(role),full.id(role),replacement.id(role)).size)
        }
    }
    @Test fun replacingProfileOwnedRootsDoesNotDisposeTheStageSession()=runBlocking {
        val nav=RoomGardenNavigation()
        nav.presentation.observe(VisualSpace.Full)
        val stage=nav.sceneAttached()
        val old=nav.presentation.register(VisualSpace.Full,"Menu") {}
        val pending=old.ticket()
        old.close()
        val current=nav.presentation.register(VisualSpace.Full,"Menu") {}
        assertFalse(old.accepts(pending));assertTrue(current.visible)
        assertEquals(stage,nav.stageSession.value)
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        nav.exit {nav.presentation.observe(VisualSpace.Shared);nav.sceneDisposed(stage)}
        assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase)
        assertEquals(0L,nav.stageSession.value)
        assertEquals("Enter Garden",MainMenuPresentation.from(nav.state.value).primaryLabel)
        assertTrue(MainMenuPresentation.from(nav.state.value).interactive)
    }
    @Test fun callbacksForEverySharedUiRoleAreInvalidAfterExitAndRoundTrip() {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Shared)
        val roles=listOf("Plants","MenuShell","TitleTarget","DEV","MagicTree")
        val owners=roles.map {nav.presentation.register(VisualSpace.Shared,it) {}}
        val tickets=owners.map {it.ticket()}
        repeat(4) {
            nav.presentation.request(null)
            owners.zip(tickets).forEach {(owner,ticket)->assertFalse(owner.accepts(ticket))}
            nav.presentation.observe(VisualSpace.Full);nav.presentation.request(VisualSpace.Full)
            assertTrue(owners.none {it.visible})
            nav.presentation.request(null);nav.presentation.observe(VisualSpace.Shared);nav.presentation.request(VisualSpace.Shared)
            assertTrue(owners.all {it.visible})
            owners.zip(tickets).forEach {(owner,ticket)->assertFalse(owner.accepts(ticket))}
        }
    }
    @Test fun restartedProcessRestoresOnlyTheSdkConfirmedHost() {
        for(space in VisualSpace.entries) {
            val nav=RoomGardenNavigation()
            var shared=false;var full=false
            nav.presentation.register(VisualSpace.Shared,"Menu") {shared=it}
            nav.presentation.register(VisualSpace.Full,"Menu") {full=it}
            assertFalse(shared);assertFalse(full)
            nav.presentation.observe(space)
            if(space==VisualSpace.Full) nav.sceneAttached()
            assertEquals(space==VisualSpace.Shared,shared)
            assertEquals(space==VisualSpace.Full,full)
        }
    }
    @Test fun returningWorkspaceRejectsLateFullAdmissionAndStaleDisposal()=runBlocking {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Full)
        val oldStage=nav.sceneAttached()
        val full=nav.presentation.register(VisualSpace.Full,"DEV") {}
        val pending=full.ticket()
        nav.exit {nav.presentation.observe(VisualSpace.Shared);nav.sceneDisposed(oldStage)}
        assertFalse(full.accepts(pending))
        nav.enter {nav.presentation.observe(VisualSpace.Full);RoomGardenOpenResult.Allowed}
        val currentStage=nav.sceneAttached();nav.sceneDisposed(oldStage)
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        assertFalse(full.accepts(pending))
        nav.sceneDisposed(currentStage)
    }
    @Test fun restartDuringOpeningOrClosingUsesSdkStateInsteadOfOldTransientPhase()=runBlocking {
        fun restartAt(space:VisualSpace) {
            val fresh=RoomGardenNavigation()
            var shared=false;var full=false
            fresh.presentation.register(VisualSpace.Shared,"Menu") {shared=it}
            fresh.presentation.register(VisualSpace.Full,"Menu") {full=it}
            assertFalse(shared);assertFalse(full)
            fresh.presentation.observe(space)
            if(space==VisualSpace.Full) fresh.sceneAttached()
            assertEquals(space==VisualSpace.Shared,shared)
            assertEquals(space==VisualSpace.Full,full)
            assertTrue(MainMenuPresentation.from(fresh.state.value).interactive)
        }
        val old=RoomGardenNavigation();old.presentation.observe(VisualSpace.Shared)
        old.enter {
            assertEquals(RoomGardenPhase.Opening,old.state.value.phase)
            VisualSpace.entries.forEach(::restartAt)
            RoomGardenOpenResult.Allowed
        }
        val token=old.sceneAttached()
        old.exit {
            assertEquals(RoomGardenPhase.Closing,old.state.value.phase)
            VisualSpace.entries.forEach(::restartAt)
            old.sceneDisposed(token)
        }
    }
}
