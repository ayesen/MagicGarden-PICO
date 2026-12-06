package com.ivory.magicgardenspatial.domain.decor

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1 grass: the outline of a Grass Patch or a Meadow is not a circle. Each one gets its own closed, wavy
 * outline, worked out from its ID (so it is the same every time that patch is shown, and nothing is saved):
 * a few broad lobes, and small scallops along the rim that read as tufts.
 *
 * The outline is a list of radius factors around the patch (1 = the nominal radius). The painted ground keeps
 * its soft edge: the ground mesh is stretched so that the picture's own faded edge lies on this outline.
 */
object GrassOutline {
    /** Points around the outline. */
    const val SEGMENTS = 72
    /** The broad lobes move the edge by up to this fraction of the radius, the small tufts by up to this. */
    const val LOBE = 0.20f
    const val TUFT = 0.055f
    /** The outline never comes closer to the centre, or goes further out, than these factors. */
    const val MIN = 0.70f
    const val MAX = 1.30f

    private fun unit(seed: Long, n: Int): Float {
        // SplitMix64: the same numbers on every device.
        var z = seed + (n + 1) * -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return ((z ushr 40).toInt() and 0xFFFFFF) / 16777216f
    }

    /** [SEGMENTS] radius factors, counter-clockwise, for the patch with this [id]. The mean is 1. */
    fun radii(id: String, segments: Int = SEGMENTS, lobe: Float = LOBE, tuft: Float = TUFT, min: Float = MIN, max: Float = MAX): FloatArray {
        val seed = id.fold(1125899906842597L) { h, c -> 31 * h + c.code }
        // Three broad lobes (2 to 4 around the patch) and two bands of small tufts (9 to 14 around it).
        val lobes = List(3) { i -> Triple(2 + i, 0.45f + 0.55f * unit(seed, i), 2 * PI.toFloat() * unit(seed, 10 + i)) }
        val tufts = List(2) { i -> Triple(9 + (unit(seed, 20 + i) * 6).toInt(), 0.5f + 0.5f * unit(seed, 30 + i), 2 * PI.toFloat() * unit(seed, 40 + i)) }
        val lobeSum = lobes.sumOf { it.second.toDouble() }.toFloat(); val tuftSum = tufts.sumOf { it.second.toDouble() }.toFloat()
        val raw = FloatArray(segments) { k ->
            val a = 2 * PI.toFloat() * k / segments
            1f + lobe * lobes.sumOf { (f, w, p) -> (w * sin(f * a + p)).toDouble() }.toFloat() / lobeSum +
                tuft * tufts.sumOf { (f, w, p) -> (w * cos(f * a + p)).toDouble() }.toFloat() / tuftSum
        }
        val mean = raw.average().toFloat()
        return FloatArray(segments) { (raw[it] / mean).coerceIn(min, max) }
    }
}
