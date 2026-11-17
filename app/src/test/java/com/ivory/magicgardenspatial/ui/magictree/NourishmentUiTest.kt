package com.ivory.magicgardenspatial.ui.magictree

import com.ivory.magicgardenspatial.data.repository.FileProgressionRepository
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.timer.SessionType
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NourishmentUiTest {
    @get:Rule val dir=TemporaryFolder()
    private fun charge(owner:ProductivityRewards,id:String)=owner.accept(ProductivityRewardEvent.TaskCompleted(id))
    private fun view(owner:ProductivityRewards)=NourishmentUiState.from(owner.state.value,owner.storageError.value)

    @Test fun realEventsAndClaimsDriveBothSpacePresentations()=runBlocking {
        val owner=ProductivityRewards()
        val shared=NourishmentController(owner); val room=NourishmentController(owner)
        assertSame(shared.rewards,room.rewards)
        assertEquals("0/1",view(shared.rewards).progress)
        charge(owner,"task")
        assertEquals("Seed Ready",view(room.rewards).status)
        val stage=view(shared.rewards).claimStageId!!
        assertTrue(shared.claim(stage) is PlantRewardClaimResult.Granted)
        assertEquals("0/2",view(room.rewards).progress)
        assertFalse(charge(owner,"task"))
        owner.accept(ProductivityRewardEvent.SessionEnded("focus",SessionType.Focus,EndReason.Stopped))
        assertEquals("1/2",view(shared.rewards).progress)
        owner.accept(ProductivityRewardEvent.SessionEnded("rest",SessionType.ShortBreak,EndReason.Completed))
        assertEquals("Seed Ready",view(room.rewards).status)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,room.claim(stage))
        assertEquals("2/2",view(shared.rewards).progress)
        assertTrue(room.claim(view(room.rewards).claimStageId!!) is PlantRewardClaimResult.Granted)
        assertEquals("Complete",view(owner).progress)
        assertEquals("All Rewards Claimed",view(owner).status)
        assertFalse(view(owner).canClaim)
    }

    @Test fun duplicateSpaceCallbacksGrantOnlyOneStage()=runBlocking {
        val owner=ProductivityRewards(); charge(owner,"task")
        val first=NourishmentController(owner); val second=NourishmentController(owner)
        val id=view(owner).claimStageId!!
        val results=awaitAll(async(Dispatchers.Default) {first.claim(id)},async(Dispatchers.Default) {second.claim(id)})
        assertEquals(1,results.count {it is PlantRewardClaimResult.Granted})
        assertEquals(1,results.count {it==PlantRewardClaimResult.AlreadyClaimed})
        assertEquals("0/2",view(owner).progress)
    }

    @Test fun restoredOwnerSuppliesProgressWithoutAnyUiCounter()=runBlocking {
        val file=File(dir.root,"progression.bin")
        var owner=ProductivityRewards(repository=FileProgressionRepository(file))
        charge(owner,"task"); NourishmentController(owner).claim(view(owner).claimStageId!!)
        charge(owner,"second"); owner=ProductivityRewards(repository=FileProgressionRepository(file))
        assertEquals("1/2",view(owner).progress)
        assertFalse(charge(owner,"second"))
        assertFalse(view(owner).canClaim)
    }

    @Test fun busySuppressedControlsAndUnavailableStorageNeverEnableClaim() {
        val owner=ProductivityRewards(); charge(owner,"task")
        assertTrue(view(owner).canClaim)
        assertFalse(NourishmentUiState.from(owner.state.value,null,busy=true).canClaim)
        assertFalse(NourishmentUiState.from(owner.state.value,null,claimsEnabled=false).canClaim)
        assertFalse(NourishmentUiState.from(owner.state.value,null,interactive=false).canClaim)
        val error=NourishmentUiState.from(owner.state.value,"damaged")
        assertEquals("Progress unavailable",error.status)
        assertFalse(error.canClaim); assertNull(error.claimStageId)
    }

    @Test fun failedClaimRemainsReadyAndCanRetryWithoutDoubleUnlock()=runBlocking {
        var failure=false
        val owner=ProductivityRewards(repository=object:ProgressionRepository {
            override fun load():ProgressionCheckpoint?=null
            override fun save(checkpoint:ProgressionCheckpoint) {if(failure) throw java.io.IOException("full")}
        })
        charge(owner,"task"); val controller=NourishmentController(owner)
        val stage=view(owner).claimStageId!!
        failure=true
        assertEquals(PlantRewardClaimResult.StorageUnavailable,controller.claim(stage))
        assertTrue(owner.state.value.bottle!!.awaitingRewardClaim)
        assertFalse(controller.busy.value)
        assertFalse(PlantTypes.PomodoroPlant in owner.state.value.unlockedPlants)
        failure=false
        assertTrue(controller.claim(stage) is PlantRewardClaimResult.Granted)
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,controller.claim(stage))
    }
}
