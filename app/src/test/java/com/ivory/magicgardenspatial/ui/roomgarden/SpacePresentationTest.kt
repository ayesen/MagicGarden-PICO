package com.ivory.magicgardenspatial.ui.roomgarden

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SpacePresentationTest {
    @Test fun newRootForSameRoleInvalidatesRetainedSessionWithoutAffectingOtherRoles() {
        val modes=SpacePresentation();modes.observe(VisualSpace.Full);modes.request(VisualSpace.Full)
        var oldVisible=false;var newVisible=false;var menu=false
        val old=modes.register(VisualSpace.Full,"Plants") {oldVisible=it}
        val ticket=old.ticket()
        modes.register(VisualSpace.Full,"Menu") {menu=it}
        modes.register(VisualSpace.Full,"Plants") {newVisible=it}
        assertFalse(oldVisible);assertFalse(old.registered);assertFalse(old.accepts(ticket));assertTrue(newVisible);assertTrue(menu)
    }
    @Test fun unknownStartupAndRestoredFullStateCannotExposeSharedRoots() {
        val modes=SpacePresentation();var shared=true
        modes.register(VisualSpace.Shared) {shared=it}
        assertFalse(shared);modes.observe(VisualSpace.Full);assertFalse(shared)
        modes.request(VisualSpace.Full);assertEquals(SpaceVisibility(full=true),modes.state.value)
    }
    @Test fun transitionBarrierHidesSharedBeforeOpenAndFullBeforeRestore()=runBlocking {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Shared)
        var shared=false;var full=false
        nav.presentation.register(VisualSpace.Shared) {shared=it}
        nav.presentation.register(VisualSpace.Full) {full=it}
        nav.enter {assertFalse(shared);assertFalse(full);nav.presentation.observe(VisualSpace.Full);RoomGardenOpenResult.Allowed}
        assertTrue(full);assertFalse(shared)
        nav.exit {assertFalse(shared);assertFalse(full);nav.presentation.observe(VisualSpace.Shared)}
        assertTrue(shared);assertFalse(full)
    }
    @Test fun lateCallbackFromPreviousSharedGenerationCannotAttachAfterRoundTrip() {
        val modes=SpacePresentation();modes.observe(VisualSpace.Shared)
        val lease=modes.register(VisualSpace.Shared) {}
        val pending=lease.ticket();assertTrue(lease.accepts(pending))
        modes.request(null);modes.observe(VisualSpace.Full);modes.request(VisualSpace.Full)
        assertFalse(lease.accepts(pending))
        modes.request(null);modes.observe(VisualSpace.Shared);modes.request(VisualSpace.Shared)
        assertTrue(lease.visible);assertFalse(lease.accepts(pending));assertTrue(lease.accepts(lease.ticket()))
    }
    @Test fun staleDisposalAndDuplicateRefreshCannotAffectNewOwner() {
        val modes=SpacePresentation();modes.observe(VisualSpace.Shared)
        var current=false
        val old=modes.register(VisualSpace.Shared) {};val ticket=old.ticket();old.close()
        val next=modes.register(VisualSpace.Shared) {current=it}
        old.close();assertTrue(current);assertFalse(next.accepts(ticket))
        val accepted=next.ticket();repeat(10) {modes.observe(VisualSpace.Shared);modes.request(VisualSpace.Shared)}
        assertTrue(next.accepts(accepted))
    }
    @Test fun disableAllOldRootsBeforeEnablingAnyNewModeRoot() {
        val modes=SpacePresentation();modes.observe(VisualSpace.Shared)
        var full=false;var shared=false
        modes.register(VisualSpace.Full) {full=it;assertFalse(full && shared)}
        modes.register(VisualSpace.Shared) {shared=it;assertFalse(full && shared)}
        repeat(20) {modes.observe(VisualSpace.Full);modes.request(VisualSpace.Full);modes.observe(VisualSpace.Shared);modes.request(VisualSpace.Shared)}
    }
    @Test fun deniedAndFailedEntryRestoreSameSharedOwners()=runBlocking {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Shared)
        var visible=false;nav.presentation.register(VisualSpace.Shared) {visible=it}
        nav.enter {RoomGardenOpenResult.NotAllowed};assertTrue(visible)
        nav.enter {error("denied")};assertTrue(visible)
    }
    @Test fun sdkSharedHidesRetainedFullRootsUntilNavigationRecovers() {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Full);nav.sceneAttached()
        var full=false;var shared=false
        nav.presentation.register(VisualSpace.Full) {full=it};nav.presentation.register(VisualSpace.Shared) {shared=it}
        assertTrue(full);nav.presentation.observe(VisualSpace.Shared);assertFalse(full);assertFalse(shared)
        nav.workspaceConfirmed();assertTrue(shared);assertFalse(full)
    }
    @Test fun repeatedSpaceEntriesKeepNewTicketsAndNoCrossModeVisibility()=runBlocking {
        val nav=RoomGardenNavigation();nav.presentation.observe(VisualSpace.Shared)
        val shared=nav.presentation.register(VisualSpace.Shared) {}
        repeat(30) {
            val old=shared.ticket()
            nav.enter {nav.presentation.observe(VisualSpace.Full);RoomGardenOpenResult.Allowed}
            nav.enter {error("duplicate")};assertFalse(shared.accepts(old))
            nav.exit {nav.presentation.observe(VisualSpace.Shared)}
            assertTrue(shared.visible);assertFalse(shared.accepts(old))
        }
    }
}
