package com.ivory.magicgardenspatial.domain.decor

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * v1.1 Flower Patch (2026-12-04 evening): the look of the placeable grass item, so that it is clearly not a piece
 * of the Immersive Garden's lawn: a small irregular grass base (unchanged), a cluster of stylized flowers and a few
 * slow golden fireflies. Same item, same counts, same saves: only what a patch looks like.
 *
 * Everything here follows from the patch's ID alone, so a placed patch looks the same every time it is shown:
 * one of [VARIANTS] colour sets, where each flower stands, how tall it is and where the fireflies drift.
 * Pure data; metres; the patch's centre on the surface is the origin, +y up.
 *
 * (Round 8, 2026-12-05: the flowers shown are the kit models of [KitFlowers]; the flowers planned here from simple
 * shapes are the fallback when a model cannot be loaded. Variant, colours for the fallback and fireflies stay here.)
 */
object FlowerPatchPlan {
    const val VARIANTS = 3
    /** Flowers stand within this distance of the centre (the visible grass is 0.18 m in radius). */
    const val CLUSTER_RADIUS_M = 0.125f
    const val MIN_SPACING_M = 0.042f
    const val MIN_HEIGHT_M = 0.085f
    const val MAX_HEIGHT_M = 0.175f
    const val MIN_HEAD_M = 0.022f
    const val MAX_HEAD_M = 0.034f
    const val MIN_FLOWERS = 6
    const val MAX_FLOWERS = 8
    const val FIREFLIES = 3
    /** A firefly goes from one end of its path to the other in this many seconds (slow), and back. */
    const val MIN_DRIFT_S = 4.5f
    const val MAX_DRIFT_S = 7.5f

    /** Red, green, blue (0..1). */
    data class Tint(val r: Float, val g: Float, val b: Float)
    /** Two petal colours and the colour of the flower's middle. */
    data class Palette(val name: String, val petal: Tint, val second: Tint, val heart: Tint)
    val palettes = listOf(
        Palette("blossom", Tint(1.00f, 0.62f, 0.74f), Tint(1.00f, 0.95f, 0.92f), Tint(1.00f, 0.80f, 0.25f)),
        Palette("sunny", Tint(1.00f, 0.83f, 0.22f), Tint(1.00f, 0.60f, 0.24f), Tint(0.72f, 0.40f, 0.12f)),
        Palette("dusk", Tint(0.72f, 0.60f, 1.00f), Tint(0.55f, 0.82f, 1.00f), Tint(1.00f, 0.90f, 0.45f)))
    val stem = Tint(0.36f, 0.62f, 0.25f)
    val glow = Tint(1.00f, 0.86f, 0.42f)

    /** One flower: where its stem leaves the ground, where its head is (the stem leans a little), its head's radius, how many petals, which petal colour, and the turn of its head. */
    data class Flower(val x: Float, val z: Float, val headX: Float, val headZ: Float, val height: Float, val head: Float, val petals: Int, val second: Boolean, val turn: Float)
    /** One firefly: the two ends of its path, the seconds one way, and how long it waits before it first moves. */
    data class Firefly(val fromX: Float, val fromY: Float, val fromZ: Float, val toX: Float, val toY: Float, val toZ: Float, val seconds: Float, val delay: Float)

    fun variant(id: String): Int = Math.floorMod(id.hashCode(), VARIANTS)
    fun palette(id: String): Palette = palettes[variant(id)]

    private fun random(id: String, salt: Int) = java.util.Random(id.hashCode().toLong() * 31L + salt)

    fun flowers(id: String): List<Flower> {
        val r = random(id, 7)
        val count = MIN_FLOWERS + r.nextInt(MAX_FLOWERS - MIN_FLOWERS + 1)
        val made = ArrayList<Flower>()
        var tries = 0
        while (made.size < count && tries++ < 400) {
            val a = r.nextFloat() * 2 * PI.toFloat(); val d = CLUSTER_RADIUS_M * kotlin.math.sqrt(r.nextFloat())
            val x = d * cos(a); val z = d * sin(a)
            if (made.any { hypot(it.x - x, it.z - z) < MIN_SPACING_M }) continue
            val height = MIN_HEIGHT_M + r.nextFloat() * (MAX_HEIGHT_M - MIN_HEIGHT_M)
            // The head leans outward a little, never beyond the cluster.
            val lean = 0.012f + 0.018f * r.nextFloat(); val out = if (d > 1e-4f) (d + lean).coerceAtMost(CLUSTER_RADIUS_M) / d else 1f
            made.add(Flower(x, z, x * out, z * out, height, MIN_HEAD_M + r.nextFloat() * (MAX_HEAD_M - MIN_HEAD_M), 5 + r.nextInt(2), r.nextInt(3) == 0, r.nextFloat() * 2 * PI.toFloat()))
        }
        return made
    }

    fun fireflies(id: String): List<Firefly> {
        val r = random(id, 19)
        return List(FIREFLIES) { i ->
            fun point(): Triple<Float, Float, Float> {
                val a = r.nextFloat() * 2 * PI.toFloat(); val d = 0.04f + 0.11f * r.nextFloat()
                return Triple(d * cos(a), 0.12f + 0.14f * r.nextFloat(), d * sin(a))
            }
            val p = point(); val q = point()
            Firefly(p.first, p.second, p.third, q.first, q.second, q.third, MIN_DRIFT_S + r.nextFloat() * (MAX_DRIFT_S - MIN_DRIFT_S), 0.4f * i + 0.6f * r.nextFloat())
        }
    }
}

/**
 * Round 8 (2026-12-05): the Flower Patch's flowers are models of the Quaternius Stylized Nature MegaKit (CC0),
 * packed by Tools/Immersive/pack_naturekit.py: Flower_3 (a group and a single stem) and Flower_4 (a single stem).
 * The three variants of [FlowerPatchPlan] are three plantings; each stand's height and turn follow from the
 * patch's ID, so a placed patch looks the same every time. The grass base and the fireflies are unchanged.
 * When a model cannot be loaded the patch shows the flowers built from simple shapes, as before.
 * Pure data; metres; the patch's centre on the surface is the origin.
 */
object KitFlowers {
    const val FOLDER = "models/naturekit"
    const val MANIFEST = "$FOLDER/manifest.properties"
    const val GROUP_3 = "flower_3_group.glb"
    const val SINGLE_3 = "flower_3_single.glb"
    const val SINGLE_4 = "flower_4_single.glb"
    val files = listOf(GROUP_3, SINGLE_3, SINGLE_4)
    /** Triangles of one copy of each model (printed by the packing tool). */
    val triangles = mapOf(GROUP_3 to 755, SINGLE_3 to 285, SINGLE_4 to 642)
    /** Width / height of each model as supplied: a stand's reach on the ground is [Stand.height] times half of this. */
    val slender = mapOf(GROUP_3 to 1.59f / 2.05f, SINGLE_3 to 0.91f / 2.07f, SINGLE_4 to 1.07f / 2.42f)

    /** One model standing in the patch: its foot at ([x], [z]), scaled to [height], turned by [yaw] about the vertical. */
    data class Stand(val file: String, val x: Float, val z: Float, val height: Float, val yaw: Float)

    fun stands(id: String): List<Stand> {
        val r = java.util.Random(id.hashCode().toLong() * 31L + 43)
        fun turn() = r.nextFloat() * 2 * PI.toFloat()
        fun tall(lo: Float, hi: Float) = lo + r.nextFloat() * (hi - lo)
        /** [n] feet on a small ring round the centre, evenly spread from a random start. */
        fun ring(n: Int, d: Float): List<Pair<Float, Float>> { val a0 = turn(); return List(n) { i -> val a = a0 + 2 * PI.toFloat() * i / n; d * cos(a) to d * sin(a) } }
        return when (FlowerPatchPlan.variant(id)) {
            0 -> listOf(Stand(GROUP_3, 0f, 0f, tall(0.150f, 0.180f), turn()))
            1 -> ring(2, 0.045f).map { (x, z) -> Stand(SINGLE_4, x, z, tall(0.130f, 0.180f), turn()) }
            else -> ring(3, 0.055f).mapIndexed { i, (x, z) -> Stand(if (i == 2) SINGLE_4 else SINGLE_3, x, z, if (i == 2) tall(0.150f, 0.180f) else tall(0.110f, 0.150f), turn()) }
        }
    }
    /** Triangles of one patch's flowers. */
    fun triangles(id: String): Int = stands(id).sumOf { triangles.getValue(it.file) }
    /** How far the flowers of [id] reach from the centre (metres). */
    fun reach(id: String): Float = stands(id).maxOf { hypot(it.x, it.z) + it.height * slender.getValue(it.file) / 2 }
}
