package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.ivory.magicgardenspatial.domain.surface.FullPlantPlacement
import com.ivory.magicgardenspatial.domain.surface.SurfaceGeometry
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * v1.1 Magic Meadow: a grass patch on the detected floor around the Full Space Magic Tree. It is one step
 * larger for every claim at the Magic Tree: the first gift (the To-Do Tree) and each claimed reward stage.
 * Every size, time and limit is here.
 *
 * Presentation only. The meadow reads the gift receipt and the claimed-stage count and writes nothing: no reward, no save, no pose.
 */
object MagicMeadowTuning {
    /** Meadow radius before the first claim, in metres (the painted edge, where the grass has half faded). */
    const val RADIUS_MIN_M = 0.35f
    /** Largest radius, in metres. Every size is 70 % of the first build's 0.50-1.15 m (2026-12-05: the largest covered too much). */
    const val RADIUS_MAX_M = 0.805f
    /** Growth steps (see [MagicMeadowPlan.steps]) at which the meadow has its largest radius. More do not make it larger. */
    const val FULL_AT_STEPS = 5

    /** The painted edge sits at this fraction of the ground texture's half-size (see Meadow/build_meadow.py). */
    const val TEXTURE_EDGE_FRACTION = 0.80f
    /** The tufts model was made for this largest radius; it is scaled with [RADIUS_MAX_M]. */
    const val TUFTS_DESIGN_RADIUS_M = 1.15f
    /** Outer radius of each tuft ring in the model, in metres (see Meadow/palette.json). */
    val RING_OUTER_M = floatArrayOf(0.43f, 0.57f, 0.709f, 0.849f, 0.989f)
    /** A tuft ring is shown when it ends inside this fraction of the meadow radius. */
    const val RING_INSIDE_FRACTION = 0.91f

    /** The ground lies this far above the detected floor, in metres. */
    const val LIFT_M = 0.004f
    /** Brightness of the painted ground (1 = as painted). */
    const val GROUND_BRIGHTNESS = 1.0f
    const val GROUND_OPACITY = 1.0f

    /** Time of one growth step, in milliseconds. */
    const val GROW_MS = 1400L
    /** A new tuft ring starts this long after the ground starts to spread, and rises for [RING_MS]. */
    const val RING_DELAY_MS = 350L
    const val RING_MS = 900L

    /** The tree counts as standing on the floor when its base is within this distance of it, in metres. */
    const val TREE_ON_FLOOR_M = 0.15f
    /** A plane counts as floor when it is within this distance of the lowest floor level, in metres. */
    const val FLOOR_BAND_M = 0.12f
    /**
     * With a known eye height, a plane that is not labelled FLOOR counts as floor only this far below the eyes,
     * in metres. A plane the system labels FLOOR is trusted at any eye height (a seated player, a low camera).
     */
    const val FLOOR_BELOW_EYE_M = 0.50f
    /** The meadow is placed again when the tree's base has moved more than this, in metres. */
    const val MOVE_EPSILON_M = 0.01f
    /** How often the owner compares the tree and the floor with what is shown, in milliseconds. Not per frame. */
    const val SYNC_MS = 250L
}

/** Pure size and floor rules of the meadow. */
object MagicMeadowPlan {
    /** [centre] is the point on the floor under the tree's base, in the garden scene's metres. */
    data class Target(val centre: SurfacePoint, val radius: Float)

    /**
     * Growth steps of a profile: one for the delivered first gift (the To-Do Tree, which is not a ledger stage)
     * and one per claimed reward stage. A profile that never had a gift to claim (it started with the To-Do
     * Tree) has it delivered, so it counts.
     */
    fun steps(giftDelivered: Boolean, claimedStages: Int): Int = (if (giftDelivered) 1 else 0) + claimedStages.coerceAtLeast(0)

    fun radius(steps: Int): Float {
        val t = MagicMeadowTuning
        val f = steps.coerceIn(0, t.FULL_AT_STEPS).toFloat() / t.FULL_AT_STEPS.coerceAtLeast(1)
        return t.RADIUS_MIN_M + (t.RADIUS_MAX_M - t.RADIUS_MIN_M) * f
    }

    /** Uniform scale of the tufts model for the tuned largest radius. */
    val tuftsScale: Float get() = MagicMeadowTuning.RADIUS_MAX_M / MagicMeadowTuning.TUFTS_DESIGN_RADIUS_M

    /** How many tuft rings, from the centre, lie inside a meadow of [radius]. */
    fun rings(radius: Float): Int =
        MagicMeadowTuning.RING_OUTER_M.count { it * tuftsScale <= radius * MagicMeadowTuning.RING_INSIDE_FRACTION + 1e-4f }

    /** Edge length of the square ground quad for a meadow of [radius]. */
    fun groundSize(radius: Float): Float = 2f * radius / MagicMeadowTuning.TEXTURE_EDGE_FRACTION

    private fun height(surface: DetectedSurface) = surface.vertices.sumOf { it.y.toDouble() }.toFloat() / surface.vertices.size

    /**
     * The detected floor directly under [base], or null. A floor is a plant-support plane at the lowest floor
     * level (planes labelled FLOOR when there are any), never a plane labelled TABLE, and well below [eyeY]
     * when that is known. Null also when the tree does not stand on it (on a table, or held in the air).
     */
    fun floorUnder(base: SurfacePoint, supports: Collection<DetectedSurface>, eyeY: Float?): SurfacePoint? {
        val t = MagicMeadowTuning
        if (!base.finite()) return null
        val rests = supports.filter { it.vertices.isNotEmpty() && FullPlantPlacement.rests(it) && it.label.uppercase() != "TABLE" }
        if (rests.isEmpty()) return null
        val labelled = rests.filter { it.label.uppercase() == "FLOOR" }.minOfOrNull(::height)
        val level = labelled ?: rests.minOf(::height)
        if (labelled == null && eyeY != null && eyeY.isFinite() && level > eyeY - t.FLOOR_BELOW_EYE_M) return null
        val down = SurfaceRay(SurfacePoint(base.x, base.y + 0.5f, base.z), SurfacePoint(0f, -1f, 0f))
        val hit = rests.filter { abs(height(it) - level) <= t.FLOOR_BAND_M }
            .mapNotNull { SurfaceGeometry.intersect(down, it, 0.5f + t.TREE_ON_FLOOR_M + 0.05f) }
            .minByOrNull { abs(it.point.y - base.y) } ?: return null
        return hit.point.takeIf { abs(it.y - base.y) <= t.TREE_ON_FLOOR_M }
    }

    /**
     * What the meadow should show now; null hides it. [base] is the bottom centre of the tree's trunk.
     * No floor, no meadow: grass is never shown floating or at an assumed height.
     */
    fun target(shown: Boolean, treeReady: Boolean, dragging: Boolean, base: SurfacePoint?,
        supports: Collection<DetectedSurface>, eyeY: Float?, steps: Int): Target? {
        if (!shown || !treeReady || dragging || base == null) return null
        val floor = floorUnder(base, supports, eyeY) ?: return null
        return Target(SurfacePoint(base.x, floor.y, base.z), radius(steps))
    }

    /** Why there is no meadow now, for the log only (the first reason that applies). */
    fun reason(shown: Boolean, access: Boolean, treeReady: Boolean, dragging: Boolean, base: SurfacePoint?,
        supports: Collection<DetectedSurface>, eyeY: Float?): String = when {
        !access -> "no_spatial_access"
        !shown -> "garden_hidden"
        !treeReady || base == null -> "tree_not_resting"
        dragging -> "tree_held"
        supports.none { it.vertices.isNotEmpty() && FullPlantPlacement.rests(it) && it.label.uppercase() != "TABLE" } -> "no_floor_plane"
        floorUnder(base, supports, null) == null -> "tree_not_on_floor"
        floorUnder(base, supports, eyeY) == null -> "floor_too_close_to_eyes"
        else -> "shown"
    }

    fun moved(a: SurfacePoint, b: SurfacePoint): Boolean =
        abs(a.x - b.x) + abs(a.y - b.y) + abs(a.z - b.z) > MagicMeadowTuning.MOVE_EPSILON_M
}

/**
 * DEV only (debug builds): a step count shown in place of the claimed-stage count, to judge each size. In
 * memory, never saved, and it changes nothing but the meadow's size.
 */
object MagicMeadowPreview {
    val steps = MutableStateFlow<Int?>(null)
    fun step(by: Int, actual: Int) { steps.value = ((steps.value ?: actual) + by).coerceIn(0, MagicMeadowTuning.FULL_AT_STEPS) }
    fun clear() { steps.value = null }
    fun label(actual: Int): String = steps.value?.let { "Meadow preview: step $it (r=${"%.2f".format(MagicMeadowPlan.radius(it))} m)" }
        ?: "Meadow: step ${actual.coerceIn(0, MagicMeadowTuning.FULL_AT_STEPS)} from $actual claims, gift included (r=${"%.2f".format(MagicMeadowPlan.radius(actual))} m)"
}

/**
 * v1.1 final (2026-12-06): what makes the Magic Meadow look unlike the lawn and the Flower Patches. Its own
 * ground picture (`Tools/Assets/make_magic_meadow_ground.py`), grass that is tall near the tree and short at the
 * edge, and flowers that stand closer together near the tree. Pure; display only. Sizes, stages and the grow
 * animation are unchanged: every flower belongs to one tuft ring and appears with it.
 */
object MagicMeadowLook {
    /** Height of each tuft ring (1 = as modelled), from the tree outward. The width is unchanged. */
    val RING_HEIGHT = floatArrayOf(1.7f, 1.4f, 1.15f, 0.95f, 0.75f)
    /** Flower models and small built flowers per ring, from the tree outward. */
    val KIT_PER_RING = intArrayOf(5, 4, 3, 2, 1)
    val BUILT_PER_RING = intArrayOf(7, 6, 5, 4, 3)
    /** The flowers of the first ring stand in this outer part of it (the tree's roots are inside). */
    const val FIRST_RING_FROM = 0.75f
    /** Petal colours of the built flowers: cream, pink, violet, sky blue, gold, coral. */
    val COLOURS = listOf(
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(1.00f, 0.97f, 0.86f),
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(1.00f, 0.62f, 0.78f),
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(0.74f, 0.58f, 1.00f),
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(0.55f, 0.82f, 1.00f),
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(1.00f, 0.84f, 0.30f),
        com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(1.00f, 0.55f, 0.40f))
    /** The two petal colours of each ring (indices into [COLOURS]). */
    val RING_COLOURS = listOf(0 to 2, 1 to 4, 3 to 5, 2 to 0, 4 to 1)
    val HEART = com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint(1.00f, 0.80f, 0.25f)

    /** One flower model: its foot at ([x], [z]) metres from the tree, scaled to [height]. */
    data class Kit(val ring: Int, val file: String, val x: Float, val z: Float, val height: Float, val yaw: Float)
    /** One small built flower; [second] picks the ring's second colour. */
    data class Built(val ring: Int, val x: Float, val z: Float, val height: Float, val head: Float, val turn: Float, val petals: Int, val second: Boolean)

    /** The band of ring [i], in metres from the tree. */
    fun band(i: Int): Pair<Float, Float> {
        val outer = MagicMeadowTuning.RING_OUTER_M[i] * MagicMeadowPlan.tuftsScale
        val inner = if (i == 0) outer * FIRST_RING_FROM else MagicMeadowTuning.RING_OUTER_M[i - 1] * MagicMeadowPlan.tuftsScale
        return inner to outer
    }
    private fun spots(r: java.util.Random, ring: Int, n: Int, phase: Float): List<Triple<Float, Float, Float>> {
        val (inner, outer) = band(ring)
        val start = r.nextFloat() * 2 * Math.PI.toFloat() + phase
        return List(n) { k ->
            val a = start + 2 * Math.PI.toFloat() * (k + (r.nextFloat() - 0.5f) * 0.5f) / n
            val d = inner + (outer - inner) * (0.15f + 0.7f * r.nextFloat())
            Triple(d * kotlin.math.cos(a), d * kotlin.math.sin(a), r.nextFloat() * 2 * Math.PI.toFloat())
        }
    }
    /** The same for every meadow: the two flower kinds mixed, tallest near the tree. */
    val kit: List<Kit> by lazy {
        val r = java.util.Random(20261206L); val k = com.ivory.magicgardenspatial.domain.decor.KitFlowers
        val files = listOf(k.SINGLE_4, k.SINGLE_3, k.GROUP_3)
        KIT_PER_RING.indices.flatMap { ring -> spots(r, ring, KIT_PER_RING[ring], 0f).mapIndexed { n, (x, z, yaw) ->
            Kit(ring, files[(n + ring) % files.size], x, z, 0.21f - 0.025f * ring + (r.nextFloat() - 0.5f) * 0.03f, yaw) } }
    }
    val built: List<Built> by lazy {
        val r = java.util.Random(6122026L)
        BUILT_PER_RING.indices.flatMap { ring -> spots(r, ring, BUILT_PER_RING[ring], 0.4f).mapIndexed { n, (x, z, turn) ->
            Built(ring, x, z, 0.10f - 0.012f * ring + (r.nextFloat() - 0.5f) * 0.02f, 0.016f + 0.006f * r.nextFloat(), turn, 5 + r.nextInt(2), n % 2 == 1) } }
    }
}
