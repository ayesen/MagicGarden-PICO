package com.ivory.magicgardenspatial.domain.ivy
import org.junit.Assert.*
import org.junit.Test

class IvyLeafBudgetTest {
    @Test fun originalLifetimeReservationReproducesTheFifthStrokeFailure() {
        var reserved=0
        val granted=(1..12).map { val n=minOf(6,24-reserved);reserved+=n;n }
        assertEquals(listOf(6,6,6,6,0,0,0,0,0,0,0,0),granted)
    }
    @Test fun plannedButUnrevealedStrokesConsumeNoBudget() {
        val budget=IvyLeafBudget()
        assertEquals(0,budget.reserved)
        assertEquals(6,budget.admit(64,6).count);assertEquals(6,budget.reserved)
    }
    @Test fun repeatedRequestsDoNotRenewAgeOrDuplicateSlots() {
        val budget=IvyLeafBudget(12,6)
        budget.admit(1,6);budget.admit(2,6)
        assertEquals(6,budget.admit(1,6).count)
        assertEquals(listOf(1L),budget.admit(3,6).retired)
        assertEquals(0,budget.admit(1,6).count)
    }
    @Test fun failedAllocationReleasesItsSlotForLaterStrokes() {
        val budget=IvyLeafBudget(12,6)
        budget.admit(1,6);budget.admit(2,6);budget.releaseFailed(1)
        assertEquals(11,budget.reserved)
        assertTrue(budget.admit(3,1).retired.isEmpty());assertEquals(12,budget.reserved)
    }
    @Test fun configurationAndVariableStrokeSizesStayBounded() {
        val budget=IvyLeafBudget(5,6)
        assertEquals(5,budget.admit(1,999).count)
        assertEquals(listOf(1L),budget.admit(2,3).retired)
        assertEquals(2,budget.admit(3,2).count)
        assertEquals(0,budget.admit(4,-1).count)
        assertEquals(5,budget.reserved)
        budget.clear();budget.clear();assertEquals(0,budget.reserved)
    }
    @Test fun heavySequentialTrafficNeverStarvesNewEligibleStrokes() {
        val budget=IvyLeafBudget(24,6)
        repeat(1000) { i -> val requested=i%6+1;assertEquals(requested,budget.admit(i.toLong(),requested).count);assertTrue(budget.reserved<=24) }
    }
}
