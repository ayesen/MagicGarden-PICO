package com.ivory.magicgardenspatial.domain.bottle

import org.junit.Assert.*
import org.junit.Test

class MagicBottleTest {
    @Test fun initialState() {
        val bottle = MagicBottleState()
        assertEquals(1, bottle.rewardStage)
        assertEquals(0, bottle.energy)
        assertEquals(1, bottle.requiredEnergy)
        assertFalse(bottle.awaitingRewardClaim)
        assertSame(bottle, bottle.claimReward())
    }

    @Test fun firstChargeFillsWithoutMutatingOriginal() {
        val original = MagicBottleState()
        val full = original.addEnergy()
        assertEquals(0, original.energy)
        assertEquals(1, full.energy)
        assertTrue(full.awaitingRewardClaim)
        repeat(100) { assertSame(full, full.addEnergy()) }
    }

    @Test fun firstClaimAdvancesAndResets() {
        val next = MagicBottleState().addEnergy().claimReward()
        assertEquals(2, next.rewardStage)
        assertEquals(0, next.energy)
        assertEquals(2, next.requiredEnergy)
        assertFalse(next.awaitingRewardClaim)
        assertSame(next, next.claimReward())
    }

    @Test fun stageTwoRequiresTwoCharges() {
        val partial = MagicBottleState().addEnergy().claimReward().addEnergy()
        assertFalse(partial.awaitingRewardClaim)
        assertSame(partial, partial.claimReward())
        val full = partial.addEnergy()
        assertTrue(full.awaitingRewardClaim)
        assertSame(full, full.addEnergy())
        assertEquals(3, full.claimReward().rewardStage)
    }

    @Test fun customRequirementsRepeatLastAndDefensivelyCopy() {
        val values = mutableListOf(5, 1, 4)
        val config = MagicBottleConfig(values)
        values[0] = 0
        assertEquals(1, config.requiredEnergy(1))
        assertEquals(2, config.requiredEnergy(2))
        assertEquals(5, config.requiredEnergy(3))
        assertEquals(1, config.requiredEnergy(4))
        assertEquals(4, config.requiredEnergy(Int.MAX_VALUE))
        var bottle = MagicBottleState(rewardStage = 3, config = config)
        repeat(5) { bottle = bottle.addEnergy() }
        assertTrue(bottle.awaitingRewardClaim)
        assertEquals(1, bottle.claimReward().requiredEnergy)
    }

    @Test fun defaultLaterStagesAndMaximumStageAreSafe() {
        val config = MagicBottleConfig()
        assertEquals(listOf(3, 4, 5, 5), (3..6).map(config::requiredEnergy))
        val last = MagicBottleState(Int.MAX_VALUE, 5, config)
        assertSame(last, last.claimReward())
        assertSame(last, last.addEnergy())
    }

    @Test fun invalidConfigurationsAndStatesFailBeforeUse() {
        listOf(emptyList(), listOf(0), listOf(-1), listOf(6), listOf(1, 6)).forEach {
            assertThrows(IllegalArgumentException::class.java) { MagicBottleConfig(it) }
        }
        listOf(0, -1, Int.MIN_VALUE).forEach {
            assertThrows(IllegalArgumentException::class.java) { MagicBottleState(rewardStage = it) }
            assertThrows(IllegalArgumentException::class.java) { MagicBottleConfig().requiredEnergy(it) }
        }
        listOf(-1, 2, Int.MAX_VALUE).forEach {
            assertThrows(IllegalArgumentException::class.java) { MagicBottleState(energy = it) }
        }
        assertThrows(IllegalArgumentException::class.java) { MagicBottleState().copy(energy = 2) }
    }
}
