package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.ui.hud.*
import com.ivory.magicgardenspatial.ui.roomgarden.*
import com.ivory.magicgardenspatial.ui.timer.TomatoTapGate
import com.ivory.magicgardenspatial.ui.magictree.TreePanelPlacement
import com.ivory.magicgardenspatial.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*

class UiLifecycleRegressionTest {
    @Test fun workspaceObservationCannotInterruptAnAcceptedTransition()=runBlocking {
        val nav=RoomGardenNavigation();val entered=CompletableDeferred<Unit>();val finish=CompletableDeferred<Unit>()
        val job=launch {nav.enter {entered.complete(Unit);finish.await();RoomGardenOpenResult.Allowed}}
        entered.await();nav.sceneAttached();nav.workspaceConfirmed()
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        finish.complete(Unit);job.join()
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
    }
    @Test fun onlySustainedSharedStateRecoversAnInterruptedStage() {
        val p=WorkspacePresentation()
        assertFalse(p.recover(true,0));assertFalse(p.recover(true,1999))
        assertFalse(p.recover(false,2000));assertFalse(p.recover(true,5000))
        assertTrue(p.recover(true,7000))
    }
    @Test fun systemStageClosureAndLateOldDisposalCannotHideNewWorkspace() {
        val nav=RoomGardenNavigation();val token=nav.sceneAttached()
        nav.workspaceConfirmed();assertEquals(RoomGardenPhase.Workspace,nav.state.value.phase)
        val newer=nav.sceneAttached();nav.sceneDisposed(token)
        assertEquals(RoomGardenPhase.Garden,nav.state.value.phase)
        nav.sceneDisposed(newer);assertTrue(MainMenuPresentation.from(nav.state.value).sharedHost)
    }
    @Test fun nativeDownRearmsTapAfterCancelledComposeObserver() {
        val gate=TomatoTapGate();gate.cancel();assertFalse(gate.acceptTap())
        gate.begin();assertTrue(gate.acceptTap());assertFalse(gate.acceptTap())
        gate.begin();gate.dragRecognized();assertFalse(gate.acceptTap())
    }
    @Test fun independentPanelRecoveryAndClampDoNotMutateSavedPose() {
        val saved=PotVector(9f,-9f,9f);val half=PotVector(.384f,.384f,.384f)
        val tree=TreePanelPlacement.fit(saved,half)!!
        val menu=MainHudPlacement.constrain(saved,half)!!
        assertEquals(PotVector(9f,-9f,9f),saved)
        assertTrue(tree.x<half.x && tree.y> -half.y && tree.z<half.z)
        assertTrue(menu.x<half.x && menu.y> -half.y && menu.z<half.z)
        assertNull(MainHudPlacement.constrain(PotVector(Float.NaN,0f,0f),half))
    }
}
