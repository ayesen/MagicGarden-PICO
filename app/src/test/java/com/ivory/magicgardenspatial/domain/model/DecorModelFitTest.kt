package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecorModelFitTest {
    @Test fun theMushroomModelKeepsThePlaceholdersFootprintAndBase() {
        val fit = DecorModelFit.Mushroom
        // 0.24 m wide like the placeholder's box, centred, its base 0.10 m below the root.
        assertEquals(0.24f, fit.size.x, 1e-5f); assertTrue(fit.size.z <= 0.24f)
        assertEquals(-0.10f, fit.min.y, 1e-6f); assertEquals(0f, fit.min.x + fit.max.x, 1e-6f); assertEquals(0f, fit.min.z + fit.max.z, 1e-6f)
        // The supplied file is 1 unit tall: the fitted height is the scale.
        assertEquals(fit.scale, fit.size.y, 1e-6f); assertEquals(0.3155f, fit.scale, 2e-4f)
        assertEquals(fit.size.y, SpatialAssetCatalog.MushroomClusterModel!!.displayHeightMeters, 1e-6f)
    }

    @Test fun theLanternHangsByItsBackCentreAndIsThirtyCentimetresTall() {
        val fit = DecorModelFit.Lantern
        assertEquals(0.30f, fit.size.y, 1e-6f); assertEquals(0.30f, fit.scale, 1e-6f)
        // Back-centre on the root: the flat back on the wall plane, centred in width and height, all of it in front.
        assertEquals(0f, fit.min.z, 1e-6f); assertEquals(0f, fit.min.y + fit.max.y, 1e-6f); assertEquals(0f, fit.min.x + fit.max.x, 1e-6f)
        assertEquals(0.2543f, fit.size.x, 2e-4f); assertEquals(0.1904f, fit.size.z, 2e-4f)
        // The light bud is inside the fitted model, in front of the wall and below the middle.
        val bud = DecorModelFit.LanternBud
        assertTrue(bud.z > 0.08f && bud.z < fit.max.z); assertTrue(bud.y < 0f && bud.y > fit.min.y); assertTrue(kotlin.math.abs(bud.x) < 0.02f)
        assertNotNull(SpatialAssetCatalog.MoonbellLanternModel)
    }

    @Test fun measuredBoundsMustAgreeWithTheFit() {
        val fit = DecorModelFit.Lantern
        assertTrue(DecorModelFit.matches(fit, fit.min, fit.max))
        assertTrue(DecorModelFit.matches(fit, PotVector(fit.min.x + 0.003f, fit.min.y, fit.min.z), fit.max))
        assertFalse(DecorModelFit.matches(fit, fit.min, PotVector(fit.max.x, fit.max.y + 0.02f, fit.max.z)))
        assertFalse(DecorModelFit.matches(fit, PotVector(Float.NaN, fit.min.y, fit.min.z), fit.max))
        // Another model (the grass tufts) is not mistaken for it.
        assertFalse(DecorModelFit.matches(fit, PotVector(-0.1f, 0f, -0.1f), PotVector(0.1f, 0.142f, 0.1f)))
    }
}
