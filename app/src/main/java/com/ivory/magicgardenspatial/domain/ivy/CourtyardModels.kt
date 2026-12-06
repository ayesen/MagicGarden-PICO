package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotVector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v1.1 Immersive Garden: where each supplied Courtyard model goes and how it is fitted. Pure data and arithmetic.
 *
 * Drop-in: `python Tools/Immersive/sync_courtyard.py` copies the files that exist in the asset repository's
 * `Courtyard/` folder into the app assets and lists them in [MANIFEST]. A listed file replaces its placeholder;
 * a file that is not listed, does not load or cannot be fitted leaves the placeholder. No code names a file's
 * hash or size, so adding a file later needs no code change.
 *
 * Model convention: +y up, front +z, any size, any pivot. The fit is made from the model's measured bounds:
 * its bottom-centre goes to the place's point on the ground and its front is turned to the place's [Place.yaw]
 * (0 = facing +z; the player stands at the origin and looks along -z).
 */
object CourtyardModels {
    const val FOLDER = "models/courtyard"
    const val MANIFEST = "$FOLDER/manifest.properties"
    const val STONE_PATCH_TEXTURE = "textures/immersive/stone_patch.png"

    const val SOFA = "sofa.glb"
    const val COFFEE_TABLE = "coffee_table.glb"
    const val TABLE = "table.glb"
    const val CHAIR = "chair.glb"
    const val SIDE_WALL = "side_wall.glb"
    const val FENCE = "fence.glb"
    const val HOUSE_WALL = "house_wall.glb"
    /** v1.1 Magic Door (the room garden's item): packaged in the same folder and listed in the same manifest. */
    const val MAGIC_DOOR = "magic_door.glb"
    /** Decorative pots: every listed file named `pot_<anything>.glb`, in name order. */
    fun isPot(file: String) = Regex("pot_[a-z0-9_]+\\.glb").matches(file)
    /** Mossy rocks: every listed file named `rock_<anything>.glb`, in name order. */
    fun isRock(file: String) = Regex("rock_[a-z0-9_]+\\.glb").matches(file)

    /** Round 8 bushes: every listed file named `bush_<anything>.glb`, in name order. */
    fun isBush(file: String) = Regex("bush_[a-z0-9_]+\\.glb").matches(file)

    enum class Fit {
        /** Each axis is scaled on its own to the place's width, height and depth: the model fills the layout box. */
        Exact,
        /** One scale for all axes, the largest that keeps the model inside the place's box. */
        Inside,
        /**
         * Width and height exactly; the depth keeps the height's scale. The model's **main front face** is on the
         * place's line: [Place.faceInset] of the model's depth behind its front-most point (a roof edge, a doorstep,
         * pillars), which therefore stands out in front of the line.
         */
        Face,
    }

    /**
     * One use of a model. ([x], [z]) on the ground; [width] along the model's x, [height], [depth] along its z.
     * [mirror] flips the model left to right (the second side wall).
     */
    data class Place(val piece: String, val file: String, val x: Float, val z: Float, val yaw: Float,
                     val width: Float, val height: Float, val depth: Float, val fit: Fit, val mirror: Boolean = false,
                     /** [Fit.Face] only: how far the main face lies behind the model's front-most point, as a fraction of its depth. */
                     val faceInset: Float = 0f)

    /**
     * [Fit.Face]: how far the main face lies behind the model's front-most point, as a fraction of its depth
     * (measured on the supplied models, see [ImmersiveGardenLayout.Native]). A model without such parts needs 0.
     */
    const val HOUSE_FACE_INSET = ImmersiveGardenLayout.Native.HOUSE_FACE_TO_FRONT / ImmersiveGardenLayout.Native.HOUSE_D
    const val SIDE_FACE_INSET = ImmersiveGardenLayout.Native.SIDE_FACE_TO_FRONT / ImmersiveGardenLayout.Native.SIDE_D

    /** Scale and position of the entity that holds the model, under an entity at the place's point and yaw. */
    data class Holder(val scale: PotVector, val offset: PotVector)

    /** Null when the bounds are not usable (empty, flat or not finite). */
    fun holder(min: PotVector, max: PotVector, place: Place): Holder? {
        val w = max.x - min.x; val h = max.y - min.y; val d = max.z - min.z
        if (!listOf(min.x, min.y, min.z, max.x, max.y, max.z).all { it.isFinite() } || w < 1e-4f || h < 1e-4f || d < 1e-4f) return null
        val (sx, sy, sz) = when (place.fit) {
            Fit.Exact -> Triple(place.width / w, place.height / h, place.depth / d)
            Fit.Inside -> min(place.width / w, min(place.height / h, place.depth / d)).let { Triple(it, it, it) }
            Fit.Face -> Triple(place.width / w, place.height / h, place.height / h)
        }
        if (!listOf(sx, sy, sz).all { it.isFinite() && it > 0f }) return null
        val x = if (place.mirror) -sx else sx
        val front = if (place.fit == Fit.Face) max.z - place.faceInset.coerceIn(0f, 1f) * d else (min.z + max.z) / 2
        return Holder(PotVector(x, sy, sz), PotVector(-(min.x + max.x) / 2 * x, -min.y * sy, -front * sz))
    }

    private const val QUARTER = (PI / 2).toFloat()
    private val L = ImmersiveGardenLayout

    /** The pieces a placeholder exists for, and the file that replaces each. */
    val pieceFiles: Map<String, String> = linkedMapOf(
        "side_wall_left" to SIDE_WALL, "side_wall_right" to SIDE_WALL, "side_wall_left_back" to SIDE_WALL, "side_wall_right_back" to SIDE_WALL, "house_wall" to HOUSE_WALL, "fence" to FENCE,
        "sofa" to SOFA, "coffee_table" to COFFEE_TABLE, "table" to TABLE, "chair_front" to CHAIR, "chair_back" to CHAIR)

    /**
     * The fixed places (everything but the fence and the pots). Every place's box has the model's native
     * proportions ([ImmersiveGardenLayout.Native]), so each model is scaled by one factor on all axes.
     */
    val places: List<Place> = run {
        val sideZ = L.sideSegmentZ(0); val backZ = L.sideSegmentZ(1)
        listOf(
            // The walls: the flat face exactly on the wall line, 1 cm behind the Ivy plane.
            Place("side_wall_left", SIDE_WALL, -L.SIDE_FACE_X, sideZ, QUARTER, L.SIDE_LENGTH, L.SIDE_HEIGHT, 0f, Fit.Face, faceInset = SIDE_FACE_INSET),
            Place("side_wall_right", SIDE_WALL, L.SIDE_FACE_X, sideZ, -QUARTER, L.SIDE_LENGTH, L.SIDE_HEIGHT, 0f, Fit.Face, mirror = true, faceInset = SIDE_FACE_INSET),
            // The second segment of each side wall: whole, its far part behind the house wall's face.
            Place("side_wall_left_back", SIDE_WALL, -L.SIDE_FACE_X, backZ, QUARTER, L.SIDE_LENGTH, L.SIDE_HEIGHT, 0f, Fit.Face, faceInset = SIDE_FACE_INSET),
            Place("side_wall_right_back", SIDE_WALL, L.SIDE_FACE_X, backZ, -QUARTER, L.SIDE_LENGTH, L.SIDE_HEIGHT, 0f, Fit.Face, mirror = true, faceInset = SIDE_FACE_INSET),
            Place("house_wall", HOUSE_WALL, 0f, L.HOUSE_Z, 2 * QUARTER, L.HOUSE_WIDTH, L.HOUSE_HEIGHT, 0f, Fit.Face, faceInset = HOUSE_FACE_INSET),
            // The sofa's back is to the left fence; the two round tables' tops are the surfaces plants stand on.
            Place("sofa", SOFA, L.sofa.x, L.sofa.z, QUARTER, L.sofa.sizeZ, L.sofa.height, L.sofa.sizeX, Fit.Inside),
            Place("coffee_table", COFFEE_TABLE, L.coffeeTable.x, L.coffeeTable.z, QUARTER, L.coffeeTable.sizeZ, L.coffeeTable.height, L.coffeeTable.sizeX, Fit.Inside),
            Place("table", TABLE, L.TABLE_X, L.TABLE_Z, 0f, L.TABLE_SIZE, L.TABLE_FULL_HEIGHT, L.TABLE_SIZE, Fit.Inside),
        ) + L.chairs.map {
            // Each chair faces the table.
            Place(it.name, CHAIR, it.x, it.z, if (it.z < L.TABLE_Z) 0f else 2 * QUARTER, it.sizeX, it.height, it.sizeZ, Fit.Inside)
        }
    }

    /** A straight fence run on the ground from ([x0], [z0]) to ([x1], [z1]); its front is turned to [yaw]. */
    data class Run(val x0: Float, val z0: Float, val x1: Float, val z1: Float, val yaw: Float)
    /** The front run, facing the player, and the two side runs of the front half, back to the side walls. */
    val fenceRuns: List<Run> = listOf(
        Run(-L.HALF_WIDTH, L.FENCE_Z, L.HALF_WIDTH, L.FENCE_Z, 0f),
        Run(-L.SIDE_X, L.SIDE_FENCE_MIN_Z, -L.SIDE_X, L.SIDE_MIN_Z, QUARTER),
        Run(L.SIDE_X, L.SIDE_FENCE_MIN_Z, L.SIDE_X, L.SIDE_MIN_Z, -QUARTER))
    const val MAX_FENCE_SEGMENTS = 60

    /**
     * fence.glb is one segment. It is scaled to the fence height and repeated along each run. The layout's runs
     * are whole numbers of segments of the supplied model, so a segment is not stretched; another model's segment
     * is stretched along the run by the little that makes a whole number fit.
     */
    fun fence(min: PotVector, max: PotVector): List<Place> {
        val w = max.x - min.x; val h = max.y - min.y; val d = max.z - min.z
        if (!(w > 1e-4f && h > 1e-4f && d > 1e-4f)) return emptyList()
        val k = L.FENCE_HEIGHT / h
        val all = fenceRuns.flatMap { r ->
            val length = max(abs(r.x1 - r.x0), abs(r.z1 - r.z0))
            val n = max(1, (length / (w * k)).roundToInt())
            List(n) { i ->
                val t = (i + 0.5f) / n
                Place("fence", FENCE, r.x0 + (r.x1 - r.x0) * t, r.z0 + (r.z1 - r.z0) * t, r.yaw, length / n, L.FENCE_HEIGHT, d * k, Fit.Exact)
            }
        }
        return if (all.size > MAX_FENCE_SEGMENTS) emptyList() else all
    }

    /** Where decorative pots stand: along the wall bases, clear of the furniture and of the door. */
    private val potSlots: List<Triple<Float, Float, Float>> = listOf(
        Triple(-L.SIDE_FACE_X + 0.50f, L.SIDE_MIN_Z + 1.5f, QUARTER), Triple(L.SIDE_FACE_X - 0.50f, L.SIDE_MIN_Z + 1.5f, -QUARTER),
        Triple(-L.SIDE_FACE_X + 0.50f, L.SIDE_MAX_Z - 0.75f, QUARTER), Triple(L.SIDE_FACE_X - 0.50f, L.SIDE_MAX_Z - 0.75f, -QUARTER),
        Triple(-1.55f, L.HOUSE_Z - 0.28f, 2 * QUARTER), Triple(1.55f, L.HOUSE_Z - 0.28f, 2 * QUARTER),
        Triple(-0.6f, L.FENCE_Z + 0.40f, 0f), Triple(2.3f, L.FENCE_Z + 0.40f, 0f))
    const val POT_WIDTH = 0.32f
    const val POT_HEIGHT = 0.45f

    /** One pot per slot; the files are used in name order and repeat when there are fewer files than slots. */
    fun pots(files: Collection<String>): List<Place> {
        val pots = files.filter(::isPot).sorted()
        if (pots.isEmpty()) return emptyList()
        return potSlots.mapIndexed { i, (x, z, yaw) -> Place("pot_$i", pots[i % pots.size], x, z, yaw, POT_WIDTH, POT_HEIGHT, POT_WIDTH, Fit.Inside) }
    }

    /** Where mossy rocks lie: by the fence corners and beside the seats, clear of everything else. */
    private val rockSlots: List<Triple<Float, Float, Float>> = listOf(
        Triple(-0.05f, L.FENCE_Z + 0.42f, 0.6f), Triple(0.65f, L.FENCE_Z + 0.42f, -0.4f), Triple(2.1f, 0.9f, 1.9f), Triple(-2.1f, 0.9f, -1.2f))
    const val ROCK_WIDTH = 0.36f
    const val ROCK_HEIGHT = 0.24f
    fun rocks(files: Collection<String>): List<Place> {
        val rocks = files.filter(::isRock).sorted()
        if (rocks.isEmpty()) return emptyList()
        return rockSlots.mapIndexed { i, (x, z, yaw) -> Place("rock_$i", rocks[i % rocks.size], x, z, yaw, ROCK_WIDTH, ROCK_HEIGHT, ROCK_WIDTH, Fit.Inside) }
    }

    /**
     * Round 8 (2026-12-05): where bushes stand: one at each side wall's base, two at the house wall's base well
     * clear of the door, two inside the fence. Not where a pot would stand: with pots supplied there are no bushes.
     */
    private val bushSlots: List<Triple<Float, Float, Float>> = listOf(
        Triple(-L.SIDE_FACE_X + 0.34f, L.SIDE_MIN_Z + 1.5f, QUARTER), Triple(L.SIDE_FACE_X - 0.34f, L.SIDE_MAX_Z - 0.75f, -QUARTER),
        Triple(-1.55f, L.HOUSE_Z - 0.34f, 2 * QUARTER), Triple(1.55f, L.HOUSE_Z - 0.34f, 2 * QUARTER),
        Triple(-0.6f, L.FENCE_Z + 0.40f, 0f), Triple(2.3f, L.FENCE_Z + 0.40f, 0f))
    const val BUSH_WIDTH = 0.55f
    const val BUSH_HEIGHT = 0.42f
    fun bushes(files: Collection<String>): List<Place> {
        val bushes = files.filter(::isBush).sorted()
        if (bushes.isEmpty() || files.any(::isPot)) return emptyList()
        return bushSlots.mapIndexed { i, (x, z, yaw) -> Place("bush_$i", bushes[i % bushes.size], x, z, yaw, BUSH_WIDTH, BUSH_HEIGHT, BUSH_WIDTH, Fit.Inside) }
    }

    /**
     * Where grass tufts grow against things, so nothing meets the lawn in a hard line: round every fence post, along
     * the wall bases and at the furniture's feet. (x, z) each.
     */
    val tuftSpots: List<Pair<Float, Float>> = buildList {
        val posts = LinkedHashSet<Pair<Int, Int>>()
        for (r in fenceRuns) {
            val n = Math.round(maxOf(kotlin.math.abs(r.x1 - r.x0), kotlin.math.abs(r.z1 - r.z0)) / L.FENCE_UNIT).coerceAtLeast(1)
            for (i in 0..n) posts.add(Math.round((r.x0 + (r.x1 - r.x0) * i / n) * 20) to Math.round((r.z0 + (r.z1 - r.z0) * i / n) * 20))
        }
        for ((x, z) in posts) add(x / 20f to z / 20f)
        for (side in listOf(-1f, 1f)) {
            for (k in listOf(0.12f, 0.5f, 0.88f)) add(side * L.SIDE_FACE_X to L.SIDE_MIN_Z + k * (L.SIDE_MAX_Z - L.SIDE_MIN_Z))
            for (k in listOf(0.3f, 0.75f)) add(side * (L.HOUSE_STEP_HALF + k * (L.SIDE_FACE_X - L.HOUSE_STEP_HALF)) to L.HOUSE_Z)
        }
        add(L.sofa.minX + 0.05f to L.sofa.minZ + 0.1f); add(L.sofa.minX + 0.05f to L.sofa.maxZ - 0.1f)
        add(L.TABLE_X to L.TABLE_Z)
        // 2026-12-05: grass over the stone patch's rim.
        addAll(L.patchRimTufts)
    }

    /** One packaged file: its SHA-256 and size, as written by the sync script. */
    data class Packaged(val file: String, val sha256: String, val bytes: Long) {
        /** The asset-cache identity: `courtyard_<name>`. */
        val id: String get() = "courtyard_" + file.substringBeforeLast('.')
    }

    /**
     * The manifest: `version=1` and one `name=sha256,bytes` line per file. Anything else on a line makes that
     * line unusable (its placeholder stays); an unknown version makes the whole manifest unusable.
     */
    fun manifest(text: String): Map<String, Packaged> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.none { it == "version=1" }) return emptyMap()
        val name = Regex("([a-z0-9_]+\\.(?:glb|png))=([a-f0-9]{64}),([1-9][0-9]{0,11})")
        return lines.mapNotNull { name.matchEntire(it) }.associate { it.groupValues[1] to Packaged(it.groupValues[1], it.groupValues[2], it.groupValues[3].toLong()) }
    }
}
