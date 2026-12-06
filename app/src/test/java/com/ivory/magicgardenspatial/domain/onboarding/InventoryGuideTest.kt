package com.ivory.magicgardenspatial.domain.onboarding

import com.ivory.magicgardenspatial.ui.onboarding.GuideAction
import com.ivory.magicgardenspatial.ui.onboarding.GuideAttention
import com.ivory.magicgardenspatial.ui.onboarding.GuideCopy
import com.ivory.magicgardenspatial.ui.onboarding.GuideSpace
import com.ivory.magicgardenspatial.ui.onboarding.GuideTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class InventoryGuideTest {
    @get:Rule val folder = TemporaryFolder()
    private fun file() = File(folder.root, InventoryGuideStore.NAME)
    private val none = InventoryGuideFlags()

    @Test fun theCardIsForNewAndExistingPlayersOnceAndNotAfterASkip() {
        val fresh = OnboardingFlags.Fresh
        assertFalse("a new player sees the welcome first", InventoryGuide.cardDue(fresh, none))
        assertTrue(InventoryGuide.cardDue(fresh.copy(welcomeSeen = true), none))
        assertTrue("an existing player sees it once too", InventoryGuide.cardDue(OnboardingFlags.Legacy, none))
        assertTrue(InventoryGuide.cardDue(fresh.copy(welcomeSeen = true, finished = OnboardingFinish.Completed), none))
        val skipped = fresh.copy(welcomeSeen = true, finished = OnboardingFinish.Skipped)
        assertFalse(InventoryGuide.cardDue(skipped, none)); assertFalse(InventoryGuide.starCue(skipped, none))
        // Unreadable guide files: no card, no cue.
        assertFalse(InventoryGuide.cardDue(null, none)); assertFalse(InventoryGuide.cardDue(OnboardingFlags.Legacy, null))
        // Got it ends the card; the star stays highlighted until the Inventory is opened once.
        val seen = none.copy(cardSeen = true)
        assertFalse(InventoryGuide.cardDue(OnboardingFlags.Legacy, seen)); assertTrue(InventoryGuide.starCue(OnboardingFlags.Legacy, seen))
        assertFalse(InventoryGuide.starCue(OnboardingFlags.Legacy, seen.copy(inventoryOpened = true)))
        // An Inventory opened before Got it ends the cue, not the card.
        assertTrue(InventoryGuide.cardDue(OnboardingFlags.Legacy, none.copy(inventoryOpened = true)))
        // It is not a step of the tour's own projection: an existing player's finished steps are not repeated.
        val facts = OnboardingFacts(true, false, 3, 1, false)
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(OnboardingFlags.Legacy, facts))
        assertTrue(OnboardingStep.entries.none { step -> OnboardingStep.MeetInventory == OnboardingProjection.step(OnboardingFlags.Fresh.copy(welcomeSeen = true), facts) && step == OnboardingStep.MeetInventory })
    }

    @Test fun theFlagsAreSavedInTheirOwnFileAndABadFileIsKept() {
        val store = InventoryGuideStore(file())
        assertEquals(none, store.state.value); assertFalse("nothing is written until a flag changes", file().exists())
        store.update { it.copy(cardSeen = true) }
        assertEquals("version=1\ncardSeen=true\ninventoryOpened=false\n", file().readText())
        store.update { it.copy(inventoryOpened = true) }
        assertEquals(InventoryGuideFlags(true, true), InventoryGuideStore(file()).state.value)
        assertFalse(File(folder.root, InventoryGuideStore.NAME + ".tmp").exists())
        for (text in listOf("version=2\ncardSeen=true\ninventoryOpened=false\n", "cardSeen=true\n", "version=1\ncardSeen=yes\ninventoryOpened=false\n", "garbage")) {
            file().writeText(text)
            val bad = InventoryGuideStore(file())
            assertNull(text, bad.state.value); assertTrue(bad.error != null)
            bad.update { it.copy(cardSeen = true) }
            assertEquals("kept as it is", text, file().readText())
        }
        // A read-only profile: the card can be answered for this run, nothing is written.
        val other = File(folder.newFolder(), InventoryGuideStore.NAME)
        val readOnly = InventoryGuideStore(other, readOnly = true)
        readOnly.update { it.copy(cardSeen = true) }
        assertEquals(true, readOnly.state.value?.cardSeen); assertFalse(other.exists())
    }

    @Test fun theCardHasTwoShortPagesAndPointsAtTheStarButton() {
        val first = GuideCopy.card(OnboardingStep.MeetInventory, GuideSpace.Full, 0)!!
        val second = GuideCopy.card(OnboardingStep.MeetInventory, GuideSpace.Full, 1)!!
        assertEquals("Open the Inventory from the star button to arrange your plants.", first.body)
        assertEquals("There's a Magic Door too \u2014 place it and step into your Immersive Garden.", second.body)
        assertEquals(GuideAction.NextPage, first.action); assertEquals(GuideAction.GotIt, second.action); assertEquals("Got it", second.actionLabel)
        assertEquals(2, first.pages); assertEquals(1, second.page)
        for (card in listOf(first, second)) assertTrue(card.title.length <= GuideCopy.MAX_TITLE && card.body.length <= GuideCopy.MAX_BODY)
        for (open in listOf(true, false)) assertEquals(GuideTarget.InventoryButton, GuideAttention.target(OnboardingStep.MeetInventory, open, false, false, false))
    }
}
