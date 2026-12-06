package com.ivory.magicgardenspatial.domain.model

import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.ui.inventory.DecorSelect
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.InventoryPresentation
import kotlin.math.PI
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.1 edit interaction: the tap-or-drag rule, turning in 10 degree steps and the edit mode rules. */
class EditInteractionTest {
    // ---- tap or drag

    @Test fun aShortStillPressIsATap() {
        val p = PressIntent()
        p.begin(1_000)
        assertFalse(p.travel(0.002f, 0.001f, 0f, 1_050))
        assertFalse(p.dragging)
        assertTrue(p.end(1_120))
        assertFalse(p.active)
    }

    @Test fun travelBeyondOneCentimetreIsADragAndNeverATap() {
        val p = PressIntent()
        p.begin(0)
        assertFalse(p.travel(0.006f, 0f, 0f, 20))
        assertTrue("The report that crosses 1 cm starts the drag", p.travel(0.006f, 0f, 0f, 40))
        assertTrue(p.dragging)
        // Coming back to the start does not turn it into a tap again.
        assertTrue(p.travel(-0.012f, 0f, 0f, 60))
        assertFalse(p.end(80))
    }

    @Test fun travelIsMeasuredFromThePressPointNotAsPathLength() {
        val p = PressIntent()
        p.begin(0)
        // Jitter of 4 mm back and forth: far more than 1 cm of path, never 1 cm away.
        repeat(10) { assertFalse(p.travel(if (it % 2 == 0) 0.004f else -0.004f, 0f, 0f, 10L + it)) }
        assertTrue(p.end(100))
    }

    @Test fun aLongHoldIsADragOnTheNextReportAndNotATapOnRelease() {
        val p = PressIntent()
        p.begin(0)
        assertFalse(p.travel(0f, 0f, 0f, 250))
        assertTrue(p.travel(0.0001f, 0f, 0f, 251))
        val held = PressIntent()
        held.begin(0)
        assertFalse("Held longer than a tap without any report: neither tap nor drag", held.end(400))
    }

    @Test fun reportsOutsideAPressAndBrokenValuesAreIgnored() {
        val p = PressIntent()
        assertFalse(p.travel(1f, 0f, 0f, 0)); assertFalse(p.end(0))
        p.begin(0)
        assertFalse(p.travel(Float.NaN, 0f, 0f, 10)); assertFalse(p.travel(Float.POSITIVE_INFINITY, 0f, 0f, 20))
        assertTrue(p.end(30))
        p.begin(100); p.travel(0.5f, 0f, 0f, 110); p.cancel()
        assertFalse(p.active); assertFalse(p.dragging); assertFalse(p.end(120))
    }

    @Test fun thresholdsAreOneCentimetreAndAQuarterSecond() {
        assertEquals(0.01f, PressIntent.DISTANCE_M, 0f); assertEquals(250L, PressIntent.HOLD_MS)
    }

    // ---- turning

    private fun degrees(q: PotRotation) = Math.toDegrees(PlantYaw.yaw(q).toDouble())
    private fun norm(q: PotRotation) = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w

    @Test fun oneStepIsTenDegreesAboutTheVerticalAxis() {
        val q = PlantYaw.turned(PotRotation(), 1)
        assertEquals(10.0, degrees(q), 1e-3)
        assertEquals(0f, q.x, 1e-6f); assertEquals(0f, q.z, 1e-6f)
        assertEquals(-30.0, degrees(PlantYaw.turned(PotRotation(), -3)), 1e-3)
        assertEquals(PlantYaw.STEP_DEG, 10)
    }

    @Test fun zeroStepsKeepsTheSavedRotationExactly() {
        val saved = PotRotation(0.1f, 0.2f, 0.3f, 0.9273618f)
        assertTrue(PlantYaw.turned(saved, 0) === saved)
    }

    @Test fun thirtySixStepsComeBackToTheStartAndStayAUnitRotation() {
        var q = PotRotation()
        repeat(36) { q = PlantYaw.turned(q, 1); assertEquals(1f, norm(q), 1e-4f) }
        // q and -q are the same rotation.
        assertEquals(1f, abs(q.w), 1e-3f); assertEquals(0f, q.y, 1e-3f)
        LayoutValidation.validate(listOf(FlowerpotData("00000000-0000-4000-8000-000000000001", PotTransform(rotation = PlantYaw.turned(PotRotation(), 17)))))
    }

    @Test fun stepsFromTheSameBaseDoNotAccumulateError() {
        val base = PlantYaw.turned(PotRotation(), 2)
        assertEquals(70.0, degrees(PlantYaw.turned(base, 5)), 1e-3)
        assertEquals(20.0, degrees(PlantYaw.turned(base, 0)), 1e-3)
    }

    @Test fun anUnturnedObjectNeedsNoCounterRotation() {
        // A save from before the rotate bar has the identity rotation: panels are placed exactly as before.
        assertEquals(PotRotation(0f, 0f, 0f, 1f), PlantYaw.counter(PotRotation()))
        val v = PotVector(0.1f, 0.2f, 0.3f)
        assertEquals(v, PlantYaw.rotate(PlantYaw.counter(PotRotation()), v))
    }

    @Test fun theCounterRotationUndoesTheTurnSoAPanelKeepsItsDirection() {
        for (steps in listOf(1, 9, 18, -7, 35)) {
            val turned = PlantYaw.turned(PotRotation(), steps)
            val offset = PotVector(0.05f, 0.3f, 0.12f)
            // The panel offset in the plant's own axes, then carried by the plant's turn: back to the garden's axes.
            val back = PlantYaw.rotate(turned, PlantYaw.rotate(PlantYaw.counter(turned), offset))
            assertEquals(offset.x, back.x, 1e-5f); assertEquals(offset.y, back.y, 1e-5f); assertEquals(offset.z, back.z, 1e-5f)
        }
    }

    @Test fun aQuarterTurnMovesTheFrontToTheSide() {
        val quarter = PlantYaw.about((PI / 2).toFloat())
        val v = PlantYaw.rotate(quarter, PotVector(0f, 0f, 1f))
        assertEquals(1f, v.x, 1e-5f); assertEquals(0f, v.y, 1e-5f); assertEquals(0f, v.z, 1e-5f)
    }

    @Test fun theHandleGivesOneStepPerNotchFollowsTheHandAndIsLimited() {
        assertEquals(0, PlantYaw.handleSteps(0.005f, 0.012f))
        assertEquals(1, PlantYaw.handleSteps(0.007f, 0.012f))
        assertEquals(3, PlantYaw.handleSteps(0.036f, 0.012f))
        assertEquals(-2, PlantYaw.handleSteps(-0.024f, 0.012f))
        assertEquals(PlantYaw.MAX_HANDLE_STEPS, PlantYaw.handleSteps(5f, 0.012f))
        assertEquals(-PlantYaw.MAX_HANDLE_STEPS, PlantYaw.handleSteps(-5f, 0.012f))
        assertEquals(0, PlantYaw.handleSteps(Float.NaN, 0.012f)); assertEquals(0, PlantYaw.handleSteps(0.05f, 0f))
    }

    // ---- item controls (headset round 2026-12-03: no edit mode)

    private fun selected(id: String = "a", busy: Boolean = false) = DecorMode.Selected(DecorType.MushroomCluster, id, busy = busy)

    @Test fun aTapShowsOneItemsControlsAndATapAgainHidesThem() {
        assertTrue(DecorSelect.selects(DecorMode.Idle, "a"))
        assertFalse(DecorSelect.selects(selected("a"), "a"))
        assertTrue("A tap on the selected item hides its controls", DecorSelect.hides(selected("a"), "a"))
        assertFalse(DecorSelect.hides(selected("a"), "b")); assertFalse(DecorSelect.hides(DecorMode.Idle, "a"))
        assertTrue("A tap on another item moves the controls to it", DecorSelect.selects(selected("a"), "b"))
        assertFalse("Not while Take back is being saved", DecorSelect.selects(selected("a", busy = true), "b"))
        assertFalse(DecorSelect.hides(selected("a", busy = true), "a"))
        assertFalse(DecorSelect.selects(DecorMode.Spawning(DecorType.MushroomCluster, "n"), "a"))
    }

    @Test fun anItemIsMovedDirectlyWhetherSelectedOrNot() {
        assertTrue(DecorSelect.movable(DecorMode.Idle))
        assertTrue(DecorSelect.movable(selected()))
        assertFalse(DecorSelect.movable(selected(busy = true)))
        assertFalse(DecorSelect.movable(DecorMode.Spawning(DecorType.MushroomCluster, "n")))
    }

    @Test fun theToolsCanvasIsShownOnlyInsideAnIvyModeOrForASelectedItem() {
        assertFalse(InventoryPresentation.toolsShown(false, DecorMode.Idle))
        assertFalse(InventoryPresentation.toolsShown(false, DecorMode.Spawning(DecorType.MushroomCluster, "n")))
        assertTrue(InventoryPresentation.toolsShown(false, selected()))
        assertTrue(InventoryPresentation.toolsShown(true, DecorMode.Idle))
    }

    @Test fun theTakeBackButtonIsSmallAndFloatsJustAboveTheItem() {
        assertTrue(DecorSelect.BUTTON_LIFT_M in 0.06f..0.10f)
        assertTrue(DecorSelect.BUTTON_WIDTH_M in 0.15f..0.25f)
    }
}
