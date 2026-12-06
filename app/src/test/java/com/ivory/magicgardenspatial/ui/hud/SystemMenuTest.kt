package com.ivory.magicgardenspatial.ui.hud

import com.ivory.magicgardenspatial.data.repository.FileOnboardingRepository
import com.ivory.magicgardenspatial.data.repository.FileTodoTaskRepository
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.model.PanelHover
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.onboarding.OnboardingStore
import com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery
import com.ivory.magicgardenspatial.domain.onboarding.RewardItem
import com.ivory.magicgardenspatial.domain.progression.PlantReward
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.domain.todo.TodoTaskStore
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.InventoryCard
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.ivory.magicgardenspatial.ui.inventory.InventoryPresentation
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

/** v1.1 review round 2: system button and menu, drag-bar hover, Inventory tray rules and the red dots. Pure rules only. */
class SystemMenuTest {
    private val half = PotVector(0.40f, 0.30f, 0.25f)

    @Test fun theButtonStartsWhereTheMenuWasAndStaysInsideTheVolume() {
        val p = SystemButtonSpec.sharedDefault(half)
        assertTrue(p.x > 0 && p.y > 0 && p.z > 0)
        assertEquals(p, SystemButtonSpec.constrainShared(p, half))
        val far = SystemButtonSpec.constrainShared(PotVector(9f, -9f, 9f), half)!!
        val r = SystemButtonSpec.SHARED_M / 2
        assertTrue(far.x + r <= half.x && far.y - r >= -half.y && far.z <= half.z)
        assertNull(SystemButtonSpec.constrainShared(PotVector(Float.NaN, 0f, 0f), half))
        assertNull(SystemButtonSpec.constrainShared(p, PotVector(0.01f, 0.01f, 0.01f)))
        assertNull(SystemButtonSpec.constrainFull(PotVector(0f, Float.POSITIVE_INFINITY, 0f)))
        assertEquals(PotVector(3f, 0.3f, -0.4f), SystemButtonSpec.constrainFull(PotVector(8f, -2f, 5f)))
    }

    @Test fun theMenuNeverCoversItsButtonAndStaysInsideTheWorkspace() {
        val d = SystemButtonSpec.SHARED_M; val w = SystemMenuSpec.SHARED_WIDTH_M; val h = SystemMenuSpec.height(w)
        for (x in listOf(-0.37f, 0f, 0.37f)) for (y in listOf(-0.26f, 0f, 0.26f)) {
            val button = SystemButtonSpec.constrainShared(PotVector(x, y, 0.2f), half)!!
            val c = SystemMenuSpec.centre(button, d, w, half)
            assertTrue("x $button", c.x - w / 2 >= -half.x && c.x + w / 2 <= half.x)
            assertTrue("y $button $c", c.y - h / 2 >= -half.y && c.y + h / 2 <= half.y)
            // Clear of the button: fully above it or fully below it.
            assertTrue("clear $button $c", c.y - h / 2 >= button.y + d / 2 || c.y + h / 2 <= button.y - d / 2)
            assertTrue(c.z <= half.z)
        }
        // In the garden there is no volume: the menu opens above the button.
        val c = SystemMenuSpec.centre(PotVector(0.35f, 1.4f, -1.4f), SystemButtonSpec.FULL_M, SystemMenuSpec.FULL_WIDTH_M, null)
        assertTrue(c.y - SystemMenuSpec.height(SystemMenuSpec.FULL_WIDTH_M) / 2 > 1.4f + SystemButtonSpec.FULL_M / 2)
    }

    @Test fun oneTapTogglesOnceEvenWhenItIsReportedTwice() {
        val t = SystemMenuToggle()
        assertTrue(t.tap(1_000)); assertTrue(t.tap(1_050)) // The face and its native target report the same press.
        assertFalse(t.tap(1_000 + SystemButtonSpec.TAP_DEBOUNCE_MS))
        assertTrue(t.tap(5_000)); t.close(); assertFalse(t.open)
    }

    @Test fun barsStayShownUntilTheDeviceProvesItReportsHover() {
        PanelHover.reset()
        try {
            assertTrue(PanelHover.barShown("Full:Magic", false, 0))
            // A press alone proves nothing (a tap also arrives as a pressed pointer).
            PanelHover.moved("Full:Magic", pressed = true, now = 10)
            assertFalse(PanelHover.proven); assertTrue(PanelHover.barShown("Full:Todo", false, 20))
            PanelHover.moved("Full:Magic", pressed = false, now = 100)
            assertTrue(PanelHover.proven)
            assertTrue(PanelHover.barShown("Full:Magic", false, 150))
            assertFalse(PanelHover.barShown("Full:Todo", false, 150))
            assertTrue(PanelHover.barShown("Full:Todo", held = true, now = 150))
            // The bar lingers so the ray can travel from the panel to it, then goes.
            PanelHover.left("Full:Magic", 200)
            assertTrue(PanelHover.barShown("Full:Magic", false, 200 + PanelHover.LINGER_MS - 1))
            assertFalse(PanelHover.barShown("Full:Magic", false, 200 + PanelHover.LINGER_MS))
            // A missed exit never leaves a bar shown for good.
            PanelHover.moved("Full:Todo", false, 5_000)
            assertFalse(PanelHover.barShown("Full:Todo", false, 5_000 + PanelHover.STALE_MS))
        } finally { PanelHover.reset() }
    }

    @Test fun slotsShowACountBadgeAndTheNewItemIsSelectedFirst() {
        val ivy = InventoryCard.Ivy(1, 2, true, true)
        val item = InventoryCard.Item(DecorType.MushroomCluster, 2, 1, true, true)
        val cards = listOf(ivy, item, InventoryCard.Locked)
        assertEquals("1/2", InventoryCopy.badge(ivy)); assertEquals("1/2", InventoryCopy.badge(item))
        assertEquals("2/2", InventoryCopy.badge(item.copy(placed = 0)))
        assertNull(InventoryCopy.badge(InventoryCard.Locked)); assertNull(InventoryCopy.badge(ivy.copy(capacity = 0)))
        assertEquals("Mushroom Cluster", InventoryCopy.slotName(item)); assertEquals(InventoryCopy.LOCKED_NAME, InventoryCopy.slotName(InventoryCard.Locked))
        assertEquals(0, InventoryPresentation.defaultSelection(cards, emptySet()))
        assertEquals(1, InventoryPresentation.defaultSelection(cards, setOf(RewardItem.MushroomCluster)))
        assertEquals(0, InventoryPresentation.defaultSelection(cards, setOf(RewardItem.MagicIvy, RewardItem.MushroomCluster)))
        assertEquals(0, InventoryPresentation.defaultSelection(emptyList(), setOf(RewardItem.MagicIvy)))
        assertTrue(InventoryPresentation.isNew(item, setOf(RewardItem.MushroomCluster)))
        assertFalse(InventoryPresentation.isNew(InventoryCard.Locked, RewardItem.entries.toSet()))
        // The tool bar exists only inside a mode.
        assertFalse(InventoryPresentation.toolsShown(false, DecorMode.Idle))
        assertTrue(InventoryPresentation.toolsShown(true, DecorMode.Idle)); assertFalse(InventoryPresentation.toolsShown(false, DecorMode.Spawning(com.ivory.magicgardenspatial.domain.decor.DecorType.MushroomCluster, "n")))
    }

    @Test fun redDotsFollowConfirmedInventoryRewardsAndTheInventoryVisits() {
        val root = Files.createTempDirectory("dots").toFile()
        try {
            val rewards = ProductivityRewards()
            val onboarding = OnboardingStore(FileOnboardingRepository(File(root, FileOnboardingRepository.NAME)), io = Dispatchers.Unconfined) { true }
            val tasks = TodoTaskStore(FileTodoTaskRepository(File(root, "todo-tasks-v1.txt")), io = Dispatchers.Unconfined, rewards = rewards)
            val delivery = RewardDelivery(rewards, onboarding, tasks) { 0L }
            fun grant(vararg r: PlantReward): Long {
                delivery.finish(PlantRewardClaimResult.Granted("stage", r.toList()), 0)
                return delivery.state.value.notices.last().id
            }
            // A plant reward is not an Inventory item: no dot.
            delivery.confirm(grant(PlantReward.UnlockPlant(PlantTypes.PomodoroPlant)))
            assertFalse(delivery.state.value.unseen); assertTrue(delivery.state.value.fresh.isEmpty())
            // No dot before Confirm.
            val mushrooms = grant(PlantReward.UnlockPlant(PlantTypes.MushroomCluster), PlantReward.GrantSeeds(PlantTypes.MushroomCluster, 2))
            assertFalse(delivery.state.value.unseen)
            delivery.confirm(mushrooms)
            assertTrue(delivery.state.value.unseen); assertEquals(setOf(RewardItem.MushroomCluster), delivery.state.value.fresh)
            // Opening the Inventory clears the dot on the button; the slot keeps its dot until the Inventory is closed.
            delivery.inventoryOpened()
            assertFalse(delivery.state.value.unseen); assertEquals(setOf(RewardItem.MushroomCluster), delivery.state.value.fresh)
            delivery.inventoryClosed()
            assertTrue(delivery.state.value.fresh.isEmpty())
            delivery.confirm(grant(PlantReward.UnlockPlant(PlantTypes.MagicIvy)))
            assertEquals(setOf(RewardItem.MagicIvy), delivery.state.value.fresh)
            // More Ivy capacity is not a new item.
            delivery.inventoryOpened(); delivery.inventoryClosed()
            delivery.confirm(grant(PlantReward.AddMagicIvyCapacity(1)))
            assertFalse(delivery.state.value.unseen)
        } finally { root.deleteRecursively() }
    }
}
