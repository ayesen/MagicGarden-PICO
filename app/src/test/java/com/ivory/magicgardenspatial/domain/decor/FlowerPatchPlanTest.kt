package com.ivory.magicgardenspatial.domain.decor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class FlowerPatchPlanTest {
    private val ids = List(300) { java.util.UUID(it * 7919L + 13, it * 104729L + 5).toString() }
    private val p = FlowerPatchPlan

    @Test fun aPatchLooksTheSameEveryTimeAndThereAreThreeVariants() {
        for (id in ids) {
            assertEquals(p.variant(id), p.variant(id)); assertEquals(p.flowers(id), p.flowers(id)); assertEquals(p.fireflies(id), p.fireflies(id))
            assertTrue(p.variant(id) in 0 until p.VARIANTS)
        }
        assertEquals(3, p.VARIANTS); assertEquals(3, p.palettes.size); assertEquals(3, p.palettes.map { it.petal }.toSet().size)
        val seen = ids.groupingBy { p.variant(it) }.eachCount()
        assertEquals(setOf(0, 1, 2), seen.keys); assertTrue("each variant is common: $seen", seen.values.all { it > ids.size / 6 })
    }

    @Test fun theFlowersStandOnTheGrassApartFromEachOther() {
        for (id in ids) {
            val f = p.flowers(id)
            assertTrue("count ${f.size}", f.size in p.MIN_FLOWERS..p.MAX_FLOWERS)
            for (a in f) {
                assertTrue(hypot(a.x, a.z) <= p.CLUSTER_RADIUS_M + 1e-5f && hypot(a.headX, a.headZ) <= p.CLUSTER_RADIUS_M + 1e-5f)
                assertTrue(a.height in p.MIN_HEIGHT_M..p.MAX_HEIGHT_M && a.head in p.MIN_HEAD_M..p.MAX_HEAD_M && a.petals in 5..6)
            }
            for (i in f.indices) for (j in 0 until i) assertTrue(hypot(f[i].x - f[j].x, f[i].z - f[j].z) >= p.MIN_SPACING_M)
        }
    }

    @Test fun aFewFirefliesDriftSlowlyAboveThePatch() {
        for (id in ids) {
            val flies = p.fireflies(id)
            assertEquals(p.FIREFLIES, flies.size)
            for (f in flies) {
                assertTrue(f.seconds in p.MIN_DRIFT_S..p.MAX_DRIFT_S && f.delay in 0f..2f)
                for ((x, y, z) in listOf(Triple(f.fromX, f.fromY, f.fromZ), Triple(f.toX, f.toY, f.toZ))) assertTrue(hypot(x, z) <= 0.151f && y in 0.12f..0.26f)
            }
        }
    }
}
