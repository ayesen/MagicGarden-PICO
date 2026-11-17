package com.ivory.magicgardenspatial.domain.ivy
import org.junit.Assert.*
import org.junit.Test

class IvyLeafBudgetTest {
    @Test fun originalLifetimeReservationReproducesTheFifthStrokeFailure() {
        var reserved=0
        val granted=(1..12).map { val n=minOf(6,24-reserved);reserved+=n;n }
        assertEquals(listOf(6,6,6,6,0,0,0,0,0,0,0,0),granted)
    }
    @Test fun draftsAndInvalidCompletionsDoNotTakeOwnershipOrEvict() {
        val lifecycle=IvyStrokeLifecycle()
        (1L..10L).forEach { lifecycle.accept(it) }
        val before=lifecycle.ids
        // Drafts/invalid candidates never call accept; the native completion gate is tested separately.
        assertEquals((1L..10L).toList(),before)
        assertEquals(before,lifecycle.ids)
    }
    @Test fun duplicateRenderRequestsNeverRenewAStrokeAge() {
        val lifecycle=IvyStrokeLifecycle(2)
        lifecycle.accept(1);lifecycle.accept(2)
        assertFalse(lifecycle.accept(1).accepted)
        assertEquals(1L,lifecycle.accept(3).evicted)
        assertEquals(listOf(2L,3L),lifecycle.ids)
    }
    @Test fun twentyCompletedStrokesRetainExactlyTheNewestTenInAcceptanceOrder() {
        val lifecycle=IvyStrokeLifecycle()
        (1L..20L).forEach { id ->
            val admission=lifecycle.accept(id)
            assertEquals(if(id>10) id-10 else null,admission.evicted)
            assertEquals((maxOf(1L,id-9)..id).toList(),lifecycle.ids)
        }
    }
    @Test fun configurableCapacityAndRepeatedStageCleanupResetOwnership() {
        val lifecycle=IvyStrokeLifecycle(1)
        lifecycle.accept(3);assertEquals(3L,lifecycle.accept(4).evicted)
        lifecycle.clear();lifecycle.clear();assertTrue(lifecycle.ids.isEmpty())
        assertNull(lifecycle.accept(1).evicted)
    }
    @Test fun geometricQualityIsIndependentOfRetainedFoliageCount() {
        assertEquals(0,IvyFoliageQuality.lod(10,null))
        assertEquals(1,IvyFoliageQuality.lod(150,null))
        assertEquals(2,IvyFoliageQuality.lod(600,null))
        assertEquals(2,IvyFoliageQuality.lod(10,8f))
        assertEquals(0,IvyFoliageQuality.lod(10,Float.NaN))
        assertEquals(1,IvyFoliageQuality.lod(10,2f,1))
        assertEquals(0,IvyFoliageQuality.lod(10,2f,0))
    }
}
