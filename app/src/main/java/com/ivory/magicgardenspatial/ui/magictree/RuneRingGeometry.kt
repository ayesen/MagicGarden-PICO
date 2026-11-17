package com.ivory.magicgardenspatial.ui.magictree

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure rune-ring geometry (Phase C). No SDK types, so it is JVM-testable.
 *
 * Convention (Phase B spike, SDK 6.1.9): ring plane = anchor-local XY, +Z outward, angles in degrees
 * clockwise from +Y (12 o'clock, the sun), x = r·sinθ, y = r·cosθ. `MeshModel` uv0 has a bottom-left
 * origin, so the texture is mapped with u = 0.5 + x/D and v = 0.5 + y/D (image top at +Y).
 */
object RuneRingGeometry {
    /** Texture half-width at runtime (proposal D2 = 0.92 of the measured 0.12771899 m). */
    const val HALF_WIDTH_M = 0.12771899f * 0.92f
    const val DIAMETER_M = 2f * HALF_WIDTH_M
    /** Annulus radii as fractions of [HALF_WIDTH_M]; the artwork band lies inside them. */
    const val INNER_FRACTION = 0.62f
    const val OUTER_FRACTION = 0.995f
    /** Blender clearance result: VFX root sits 2.38 mm in front of the anchor plane. */
    const val STANDOFF_M = 0.00238f
    /** Coplanar layers are separated by 0.3 mm (plus one DrawOrderGroup). */
    const val LAYER_STEP_M = 0.0003f
    /** Angular tessellation; 96 sectors for a full ring. */
    const val SECTOR_DEG = 3.75
    /** Measured sun ornament half-width at 12 o'clock (texture unwrap). */
    const val SUN_HALF_DEG = 8.0
    /** Soft per-vertex alpha ramp at the moving fill front. */
    const val FRONT_RAMP_DEG = 18.0
    /** Ornament pulse window half-width and its soft edges. */
    const val PULSE_HALF_DEG = 9.0
    const val PULSE_EDGE_DEG = 6.0
    /** Edge spark radius (band centre) and quad size. */
    const val SPARK_RADIUS_FRACTION = (INNER_FRACTION + OUTER_FRACTION) / 2f
    const val SPARK_SIZE_M = 0.03f

    /** Interleaved arrays: positions xyz, uvs uv, one alpha per vertex, CCW-agnostic triangles. */
    class Band(val positions: FloatArray, val uvs: FloatArray, val alphas: FloatArray, val indices: IntArray,
        val angles: DoubleArray, val closed: Boolean) {
        val vertexCount get() = alphas.size
        val triangleCount get() = indices.size / 3
        fun position(i: Int) = Triple(positions[3 * i], positions[3 * i + 1], positions[3 * i + 2])
        fun uv(i: Int) = uvs[2 * i] to uvs[2 * i + 1]
    }

    /** Lit range for the sun-first rule; null means nothing lit. Angles may start below 0 (−h). */
    data class LitRange(val startDeg: Double, val endDeg: Double, val closed: Boolean, val rampDeg: Double)

    /**
     * Sun-first sweep. Any progress above zero lights the whole sun ornament ([-h, h]); after that the
     * front follows θ clockwise. The open wedge never passes the sun's left edge (360 − h), and only a
     * full 360° closes the ring. The alpha ramp is applied only beyond the sun.
     */
    fun litRange(sweepDeg: Double, rampDeg: Double = FRONT_RAMP_DEG, sunHalfDeg: Double = SUN_HALF_DEG): LitRange? {
        if (sweepDeg <= EPS) return null
        if (sweepDeg >= 360.0 - EPS) return LitRange(0.0, 360.0, true, 0.0)
        val end = sweepDeg.coerceIn(sunHalfDeg, 360.0 - sunHalfDeg)
        return LitRange(-sunHalfDeg, end, false, (end - sunHalfDeg).coerceIn(0.0, rampDeg))
    }

    fun annulus(): Band = band(0.0, 360.0)

    fun lit(range: LitRange): Band = if (range.closed) annulus() else band(range.startDeg, range.endDeg, range.rampDeg)

    fun pulseWindow(centerDeg: Double): Band =
        band(centerDeg - PULSE_HALF_DEG, centerDeg + PULSE_HALF_DEG, PULSE_EDGE_DEG, PULSE_EDGE_DEG)

    /**
     * Band from [startDeg] to [endDeg] (clockwise). A 360° span closes the ring without a seam vertex.
     * [frontRampDeg] fades alpha to 0 at the end; [backRampDeg] fades it in from the start.
     */
    /**
     * Soft halo annulus (Phase D, glow (c)): radii [HALO_INNER_FRACTION]–[HALO_OUTER_FRACTION] of the half-width,
     * mapped onto the halo texture whose square canvas spans ±[HALO_EXTENT] half-widths (texture manifest).
     */
    fun haloAnnulus(): Band = band(0.0, 360.0, innerFraction = HALO_INNER_FRACTION, outerFraction = HALO_OUTER_FRACTION,
        uvDiameterM = 2f * HALO_EXTENT * HALF_WIDTH_M)

    const val HALO_EXTENT = 1.150391f
    const val HALO_INNER_FRACTION = 0.44f
    const val HALO_OUTER_FRACTION = 1.12f
    val haloBoundsHalfExtent: Triple<Float, Float, Float> = Triple(HALO_OUTER_FRACTION * HALF_WIDTH_M, HALO_OUTER_FRACTION * HALF_WIDTH_M, 0.001f)

    fun band(startDeg: Double, endDeg: Double, frontRampDeg: Double = 0.0, backRampDeg: Double = 0.0,
        innerFraction: Float = INNER_FRACTION, outerFraction: Float = OUTER_FRACTION, uvDiameterM: Float = DIAMETER_M): Band {
        require(endDeg > startDeg) { "Empty band" }
        val span = endDeg - startDeg
        val closed = span >= 360.0 - EPS && frontRampDeg == 0.0 && backRampDeg == 0.0
        val stops = sortedSetOf(startDeg, endDeg)
        var a = startDeg
        while (a < endDeg) { stops += a; a += SECTOR_DEG }
        if (frontRampDeg > 0) stops += endDeg - frontRampDeg
        if (backRampDeg > 0) stops += startDeg + backRampDeg
        val angles = stops.filter { it in startDeg..endDeg }.distinctBy { (it * 1e6).toLong() }
            .let { if (closed) it.dropLast(1) else it }.toDoubleArray()
        val radii = floatArrayOf(innerFraction * HALF_WIDTH_M, outerFraction * HALF_WIDTH_M)
        val n = angles.size
        val pos = FloatArray(n * 2 * 3); val uv = FloatArray(n * 2 * 2); val alpha = FloatArray(n * 2)
        for (k in 0 until n) {
            val th = angles[k] * PI / 180.0
            var f = 1.0
            if (frontRampDeg > 0) f *= smooth((endDeg - angles[k]) / frontRampDeg)
            if (backRampDeg > 0) f *= smooth((angles[k] - startDeg) / backRampDeg)
            for (j in 0..1) {
                val v = 2 * k + j
                val x = (radii[j] * sin(th)).toFloat(); val y = (radii[j] * cos(th)).toFloat()
                pos[3 * v] = x; pos[3 * v + 1] = y; pos[3 * v + 2] = 0f
                uv[2 * v] = 0.5f + x / uvDiameterM; uv[2 * v + 1] = 0.5f + y / uvDiameterM
                alpha[v] = f.toFloat()
            }
        }
        val sectors = if (closed) n else n - 1
        val idx = IntArray(sectors * 6)
        for (k in 0 until sectors) {
            val a0 = 2 * k; val b0 = 2 * ((k + 1) % n)
            idx[6 * k] = a0; idx[6 * k + 1] = b0; idx[6 * k + 2] = b0 + 1
            idx[6 * k + 3] = a0; idx[6 * k + 4] = b0 + 1; idx[6 * k + 5] = a0 + 1
        }
        return Band(pos, uv, alpha, idx, angles, closed)
    }

    /** Spark centre for a front angle, on the band centre line. */
    fun sparkCenter(angleDeg: Double): Pair<Float, Float> {
        val r = SPARK_RADIUS_FRACTION * HALF_WIDTH_M; val th = angleDeg * PI / 180.0
        return (r * sin(th)).toFloat() to (r * cos(th)).toFloat()
    }

    /** Fixed bounds that contain every band, so mutable meshes never need to grow their bounds. */
    val boundsHalfExtent: Triple<Float, Float, Float> = Triple(OUTER_FRACTION * HALF_WIDTH_M, OUTER_FRACTION * HALF_WIDTH_M, 0.001f)

    /** Angular coverage of a band (sum of sector spans), for tests. */
    fun coverageDeg(band: Band): Double {
        if (band.closed) return 360.0
        return band.angles.last() - band.angles.first()
    }

    internal fun smooth(t: Double): Double { val c = t.coerceIn(0.0, 1.0); return c * c * (3 - 2 * c) }
    internal fun approx(a: Double, b: Double, tol: Double = 1e-6) = abs(a - b) <= tol
    private const val EPS = 1e-6
}

/**
 * Procedural seed orb (Phase D placeholder seed): a UV sphere whose vertex brightness falls from the
 * +Z-facing centre to the rim, so the unlit material still reads as a glowing ball. UVs all sample the
 * spark texture's opaque white centre; the material tint provides the colour.
 */
object RuneSeedGeometry {
    class Mesh(val positions: FloatArray, val normals: FloatArray, val brightness: FloatArray, val indices: IntArray) {
        val vertexCount get() = brightness.size
        val triangleCount get() = indices.size / 3
    }

    fun sphere(radius: Float = RuneSeedMotion.CORE_RADIUS_M, rings: Int = 10, segments: Int = 16): Mesh {
        require(rings >= 2 && segments >= 3)
        val n = (rings + 1) * (segments + 1)
        val pos = FloatArray(3 * n); val nor = FloatArray(3 * n); val bright = FloatArray(n)
        var v = 0
        for (i in 0..rings) {
            val phi = PI * i / rings // 0 at +Y pole
            for (j in 0..segments) {
                val th = 2 * PI * j / segments
                val nx = (sin(phi) * sin(th)).toFloat(); val ny = cos(phi).toFloat(); val nz = (sin(phi) * cos(th)).toFloat()
                nor[3 * v] = nx; nor[3 * v + 1] = ny; nor[3 * v + 2] = nz
                pos[3 * v] = radius * nx; pos[3 * v + 1] = radius * ny; pos[3 * v + 2] = radius * nz
                bright[v] = (0.62 + 0.38 * Math.pow(nz.coerceAtLeast(0f).toDouble(), 0.7)).toFloat()
                v++
            }
        }
        val idx = IntArray(rings * segments * 6)
        var k = 0
        for (i in 0 until rings) for (j in 0 until segments) {
            val a = i * (segments + 1) + j; val b = a + segments + 1
            idx[k++] = a; idx[k++] = b; idx[k++] = a + 1
            idx[k++] = a + 1; idx[k++] = b; idx[k++] = b + 1
        }
        return Mesh(pos, nor, bright, idx)
    }
}

/** Deterministic procedural spark texture: white, radially soft, fully transparent border. */
object RuneSparkTexture {
    const val SIZE = 64
    /** ARGB_8888 pixels, row-major from the top. */
    fun pixels(size: Int = SIZE): IntArray {
        val out = IntArray(size * size)
        val c = (size - 1) / 2.0
        for (y in 0 until size) for (x in 0 until size) {
            val d = kotlin.math.sqrt((x - c) * (x - c) + (y - c) * (y - c)) / (c - 1.5)
            val core = (1 - d).coerceIn(0.0, 1.0)
            // Soft halo plus a brighter core; zero alpha outside the inscribed circle.
            val a = (0.55 * core * core + 0.45 * Math.pow(core, 6.0)).coerceIn(0.0, 1.0)
            val alpha = (a * 255 + 0.5).toInt().let { if (it <= 2) 0 else it }
            out[y * size + x] = (alpha shl 24) or 0xFFFFFF
        }
        return out
    }
}
