package com.ivory.magicgardenspatial.domain.model

import kotlin.math.abs
import kotlin.math.max

/**
 * v1.1: how a supplied decoration model is fitted under its item's root. The packaged files are byte-for-byte
 * copies of the supplied models (1 unit tall, pivot at the bottom-centre, +y up, front +z); the scale and the
 * pivot are applied here, on a holder entity, never in the file. The item's root, pose rules and saves are the
 * same as with the placeholder.
 */
object DecorModelFit {
    /**
     * @param scale uniform scale of the holder; [offset] the holder's position under the root;
     * [min], [max] the fitted model's bounds in the root's axes (metres).
     */
    data class Fit(val scale: Float, val offset: PotVector, val min: PotVector, val max: PotVector) {
        val size: PotVector get() = PotVector(max.x - min.x, max.y - min.y, max.z - min.z)
        /** A point given in the model's own units, in the root's axes. */
        fun point(source: PotVector) = PotVector(offset.x + source.x * scale, offset.y + source.y * scale, offset.z + source.z * scale)
    }

    private fun fit(sourceMin: PotVector, sourceMax: PotVector, scale: Float, offset: PotVector) = Fit(scale, offset,
        PotVector(offset.x + sourceMin.x * scale, offset.y + sourceMin.y * scale, offset.z + sourceMin.z * scale),
        PotVector(offset.x + sourceMax.x * scale, offset.y + sourceMax.y * scale, offset.z + sourceMax.z * scale))

    /** Floor item: the wider side of the footprint becomes [width]; the bottom-centre is [bottom] below the root. */
    fun floor(sourceMin: PotVector, sourceMax: PotVector, width: Float, bottom: Float): Fit {
        val scale = width / max(sourceMax.x - sourceMin.x, sourceMax.z - sourceMin.z)
        return fit(sourceMin, sourceMax, scale, PotVector(-(sourceMin.x + sourceMax.x) / 2 * scale, bottom - sourceMin.y * scale, -(sourceMin.z + sourceMax.z) / 2 * scale))
    }

    /** Wall item: [height] tall; its flat back (-z) is on the root's plane and the root is the back-centre; +z leaves the wall. */
    fun wall(sourceMin: PotVector, sourceMax: PotVector, height: Float): Fit {
        val scale = height / (sourceMax.y - sourceMin.y)
        return fit(sourceMin, sourceMax, scale, PotVector(-(sourceMin.x + sourceMax.x) / 2 * scale, -(sourceMin.y + sourceMax.y) / 2 * scale, -sourceMin.z * scale))
    }

    /** True when measured bounds (root axes) agree with [fit] within [tolerance] metres on every side. */
    fun matches(fit: Fit, min: PotVector, max: PotVector, tolerance: Float = 0.004f): Boolean =
        listOf(min.x - fit.min.x, min.y - fit.min.y, min.z - fit.min.z, max.x - fit.max.x, max.y - fit.max.y, max.z - fit.max.z)
            .all { it.isFinite() && abs(it) <= tolerance }

    // Bounds read from the supplied files (POSITION accessor min / max).
    private val mushroomMin = PotVector(-0.38031265f, 0f, -0.36614558f); private val mushroomMax = PotVector(0.38031265f, 1f, 0.36614558f)
    private val lanternMin = PotVector(-0.4237909f, 0f, -0.3172936f); private val lanternMax = PotVector(0.4237909f, 1f, 0.3172936f)

    /** Placeholder footprint the Mushroom Cluster keeps: 0.24 m wide, its base 0.10 m below the root. */
    const val MUSHROOM_WIDTH = 0.24f
    const val MUSHROOM_BOTTOM = -0.10f
    /** The Moonbell Lantern on the wall. */
    const val LANTERN_HEIGHT = 0.30f

    val Mushroom: Fit = floor(mushroomMin, mushroomMax, MUSHROOM_WIDTH, MUSHROOM_BOTTOM)
    val Lantern: Fit = wall(lanternMin, lanternMax, LANTERN_HEIGHT)

    /**
     * The light bud inside the lantern's bell, in the model's own units: the centre of the yellow sphere under
     * the bell's mouth (found from the vertices whose texture colour is the bud's yellow) and its radius.
     */
    val LanternBudSource = PotVector(0.017f, 0.385f, 0.105f)
    const val LANTERN_BUD_RADIUS_SOURCE = 0.06f
    val LanternBud: PotVector get() = Lantern.point(LanternBudSource)
}
