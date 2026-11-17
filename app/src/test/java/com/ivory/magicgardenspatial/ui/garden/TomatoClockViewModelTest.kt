package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.usecase.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TomatoClockViewModelTest {
    private class Pots : LayoutRepository {
        var value=listOf(FlowerpotData(UUID.randomUUID().toString()))
        override fun load()=value
        override fun save(pots: List<FlowerpotData>) { value=pots }
    }
    private class Clock : TomatoClockRepository {
        var value: TomatoClockData?=null
        var failLoad=false
        override fun load(): TomatoClockData? { if(failLoad) error("bad clock file"); return value }
        override fun save(clock: TomatoClockData) { value=clock }
    }
    private fun vm(pots: Pots,clock: Clock)=GardenViewModel(GardenLayoutUseCase(pots),io=Dispatchers.Unconfined,
        main=Dispatchers.Unconfined,testScope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined),clocks=TomatoClockLayoutUseCase(clock))
    @Test fun firstClockIdentityIsDurableBeforePlacement() {
        val pots=Pots(); val original=pots.value; val clock=Clock(); val vm=vm(pots,clock)
        try {
            val created=vm.state.value.tomatoClock!!
            assertNotEquals(original.single().id,created.id); assertFalse(vm.state.value.clockNeedsPlacement); assertEquals(created,clock.value)
            assertEquals(CorePlantArrangement.pose(SpatialObjectType.TOMATO_CLOCK,false),created.transform)
            val transform=PotTransform(position=PotVector(0f,0f,0.25f))
            vm.onEvent(GardenEvent.MoveTomatoClock(created.id,transform))
            assertEquals(transform,clock.value!!.transform); assertEquals(original,pots.value)
        } finally { vm.onCleared() }
    }
    @Test fun selectedClockCannotBeRemovedByPotRemovalAction() {
        val pots=Pots(); val original=pots.value; val clock=Clock().apply { value=TomatoClockData(UUID.randomUUID().toString()) }
        val vm=vm(pots,clock)
        try {
            vm.onEvent(GardenEvent.Select(clock.value!!.id)); vm.onEvent(GardenEvent.RemoveSelected)
            assertEquals(original,vm.state.value.pots); assertNotNull(vm.state.value.tomatoClock)
            vm.onEvent(GardenEvent.Select(original.single().id)); vm.onEvent(GardenEvent.RemoveSelected)
            assertTrue(pots.value.isEmpty()); assertNotNull(clock.value)
        } finally { vm.onCleared() }
    }
    @Test fun savedClockRestoresWithoutReseedingOrMovingPots() {
        val pots=Pots(); val clock=Clock().apply { value=TomatoClockData(UUID.randomUUID().toString(),PotTransform(position=PotVector(-0.1f,0.1f,0.2f))) }
        val vm=vm(pots,clock)
        try { assertEquals(clock.value,vm.state.value.tomatoClock); assertFalse(vm.state.value.clockNeedsPlacement) }
        finally { vm.onCleared() }
    }
    @Test fun repeatedLaunchAndAddPotNeverDuplicateClock() {
        val pots=Pots(); val clock=Clock(); val first=vm(pots,clock)
        val id=first.state.value.tomatoClock!!.id
        first.onCleared() // Simulate process ending before model placement.
        val second=vm(pots,clock)
        try {
            assertEquals(id,second.state.value.tomatoClock!!.id)
            second.onEvent(GardenEvent.Add(PotTransform(position=PotVector(0.25f,0f,0f))))
            assertEquals(2,pots.value.size)
            assertEquals(id,clock.value!!.id)
            assertTrue(pots.value.none { it.id == id })
        } finally { second.onCleared() }
    }
    @Test fun damagedClockFileDoesNotDisableFlowerpotWorkflow() {
        val pots=Pots(); val clock=Clock().apply { failLoad=true }; val vm=vm(pots,clock)
        try {
            assertFalse(vm.state.value.loadFailed); assertNotNull(vm.state.value.assetError)
            vm.onEvent(GardenEvent.Add(PotTransform(position=PotVector(0.25f,0f,0f))))
            assertEquals(2,pots.value.size); assertNull(clock.value)
        } finally { vm.onCleared() }
    }
}
