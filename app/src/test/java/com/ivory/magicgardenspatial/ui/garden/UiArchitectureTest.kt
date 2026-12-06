package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.ui.hud.*
import com.ivory.magicgardenspatial.ui.magictree.*
import com.ivory.magicgardenspatial.ui.roomgarden.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UiArchitectureTest {
    @get:Rule val dir=TemporaryFolder()
    private fun config()=RewardTableCodec().decode(listOf(File("src/main/assets/config/magic-tree-rewards.json"),
        File("app/src/main/assets/config/magic-tree-rewards.json")).first {it.exists()}.readBytes())
    private fun charge(o:ProductivityRewards,id:String)=o.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun view(o:ProductivityRewards)=NourishmentUiState.from(o.state.value,o.storageError.value)

    @Test fun newPlayerTodoThenExplicitClaimUnlocksPomodoroAndRestoresWithoutRelock() {
        val c=config();val file=File(dir.root,"new-profile")
        var owner=ProductivityRewards(c,FileProgressionRepository(file,c))
        assertFalse(PlantAccess.pomodoro(owner.state.value))
        assertTrue(PlantTypes.ToDoTree in owner.state.value.unlockedPlants)
        assertEquals("0/1",view(owner).progress)
        charge(owner,"first-task")
        assertFalse(PlantAccess.pomodoro(owner.state.value))
        assertEquals("Seed Ready",view(owner).status)
        val expected=view(owner).claimStageId!!
        assertTrue(owner.claimReward(expected) is PlantRewardClaimResult.Granted)
        assertTrue(PlantAccess.pomodoro(owner.state.value))
        assertEquals("0/2",view(owner).progress)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,owner.claimReward(expected))
        owner=ProductivityRewards(c,FileProgressionRepository(file,c))
        assertTrue(PlantAccess.pomodoro(owner.state.value))
        assertFalse(charge(owner,"first-task"));assertEquals("0/2",view(owner).progress)
    }

    @Test fun menuHasOneActiveHostAndCorrectActionForEachTransitionPhase() {
        for(phase in RoomGardenPhase.entries) {
            val state=MainMenuPresentation.from(RoomGardenNavigationState(phase))
            assertFalse(state.sharedHost && state.fullHost)
            assertEquals(phase==RoomGardenPhase.Workspace,state.sharedHost)
            assertEquals(phase==RoomGardenPhase.Garden || phase==RoomGardenPhase.Closing,state.fullHost)
            assertEquals(if(state.fullHost) "Back to Workspace" else "Enter Garden",state.primaryLabel)
            assertEquals(phase==RoomGardenPhase.Workspace || phase==RoomGardenPhase.Garden,state.interactive)
        }
        assertEquals("Enter Garden",MainMenuPresentation.from(RoomGardenNavigationState()).primaryLabel)
    }

    @Test fun treePositionHasNoMenuTransformDependencyAndFitsSupportedVolume() {
        val half=PotVector(0.384f,0.384f,0.384f)
        val tree=TreePanelPlacement.fit(null,half)!!
        assertTrue(tree.x<0 && tree.y>0)
        val drag=MainHudDragPolicy();drag.beginPress();assertTrue(drag.start(true))
        drag.move(PotVector(0.15f,0.17f,0.3f),PotVector(-0.1f,0.1f,0f),half)
        assertEquals(tree,TreePanelPlacement.fit(tree,half))
        assertTrue(kotlin.math.abs(tree.x)+TreePanelPlacement.Width/2<half.x)
        assertTrue(kotlin.math.abs(tree.y)+TreePanelPlacement.Height/2<half.y)
        assertNull(TreePanelPlacement.fit(null,PotVector(0.01f,0.01f,0.01f)))
        assertNull(TreePanelPlacement.fit(PotVector(Float.NaN,0f,0f),half))
    }

    @Test fun exhaustedOnlyAfterActualTableEndAndAppendedStageResumesWithoutRegrant() {
        val c=config();val file=File(dir.root,"completed")
        val old=ProductivityRewards(c,FileProgressionRepository(file,c))
        c.stages.forEach {stage ->
            repeat(stage.requiredEnergy) {charge(old,"${stage.id}-$it")}
            old.claimReward(stage.id)
        }
        assertTrue(view(old).exhausted);assertEquals("All Rewards Claimed",view(old).status)
        val appended=PlantRewardConfiguration.fromRewardTable(c.stages.drop(1)+
            PlantRewardStage("appended_seed",2,listOf(PlantReward.GrantSeeds(PlantTypes.ToDoTree,1))))
        val bytes=file.readBytes()
        val next=ProductivityRewards(appended,FileProgressionRepository(file,appended))
        assertFalse(view(next).exhausted);assertEquals("0/2",view(next).progress)
        assertTrue(PlantAccess.pomodoro(next.state.value))
        assertEquals(6,next.state.value.ivyCapacity)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,next.claimReward(FixedTutorial.Pomodoro.id))
        assertArrayEquals(bytes,file.readBytes())
    }

    @Test fun placementDiagnosticsRequireExplicitDeveloperOptIn() {
        assertFalse(DeveloperUiPolicy.placementControls(true,false))
        assertFalse(DeveloperUiPolicy.placementControls(false,true))
        assertTrue(DeveloperUiPolicy.placementControls(true,true))
    }

    @Test fun storageFailureDoesNotPretendRewardsAreExhausted() {
        val owner=ProductivityRewards(initializationError="invalid configuration")
        assertFalse(view(owner).exhausted)
        assertEquals("Progress unavailable",view(owner).status)
        assertFalse(view(owner).canClaim)
    }
}
