package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.ivory.magicgardenspatial.domain.surface.SurfaceOrientation
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1 Immersive Garden: the fixed layout of the open balcony garden, in garden metres (+y up; the player
 * stands at the origin and looks along -z; the system aligns the Stage to the player each time it opens).
 * Pure data, no SDK types. Nothing here is used by the real-room garden.
 *
 * Seen from above: a side wall on the left and on the right, a low picket fence in front with the open sky
 * beyond it, the house wall behind the player with its door in the centre. Sofa and coffee table on the left, round
 * table and two chairs on the right, a round stone patch in front of the player for the Magic Tree.
 */
object ImmersiveGardenLayout {
    const val SURFACE_PREFIX = "immersive:"
    const val SKY_RADIUS = 30f
    /**
     * Where a point of the sky picture is seen from the standing spot, as a unit direction. [u] and [v] are
     * fractions of the picture's width and height from its top-left corner. The middle of the picture is
     * straight ahead (-z), its top row straight up, and going right in the picture is turning right: the
     * picture is seen the same way round as on a screen, never mirrored.
     */
    fun skyDirection(u: Float, v: Float): com.ivory.magicgardenspatial.domain.model.PotVector {
        val turn = (u - 0.5f) * 2 * PI; val up = (0.5f - v) * PI
        return com.ivory.magicgardenspatial.domain.model.PotVector((sin(turn) * cos(up)).toFloat(), sin(up).toFloat(), (-cos(turn) * cos(up)).toFloat())
    }

    /**
     * The sharp horizon band (Tools/Immersive/make_sky_band.py; a test compares these numbers with that file):
     * an upright cylinder inside the sky sphere showing the scenery strip of the panorama seven times smaller and
     * seven times round (far scenery is small): it fills rows [TOP_V] to [BOTTOM_V] of the sphere's height, 6.7
     * degrees with the horizon in it, as two pictures of [HALF_WIDTH_PX] columns: ahead (u 0.25 to 0.75) and behind
     * (u 0.75 to 1.25). Each has [GUTTER_PX] columns more at both ends, so the joins at the sides show no line.
     */
    object SkyBand {
        const val TOP_V = 0.475f
        const val BOTTOM_V = 0.512143f
        const val HALF_WIDTH_PX = 4096
        const val GUTTER_PX = 4
        const val HEIGHT_PX = 152
        /** Its radius: its upper edge (31.5 degrees up) is then 28.1 m away, inside the 30 m sphere. */
        const val RADIUS = 24f
        /** The start of each half, as a fraction of the panorama's width. */
        const val FRONT_U = 0.25f
        const val BACK_U = 0.75f
        /** Where the panorama's column [u] (from the half's start [startU] to half a turn on) is in the half's picture, 0..1. */
        fun pictureU(u: Float, startU: Float): Float { val g = GUTTER_PX / HALF_WIDTH_PX.toFloat(); return g + (u - startU) / 0.5f * (1 - 2 * g) }
        /** Where the panorama's row [v] is in the band picture, 0 at its top row and 1 at its bottom row. */
        fun pictureV(v: Float): Float = (v - TOP_V) / (BOTTOM_V - TOP_V)
        /** A point of the band: the direction of ([u], [v]) carried out to the cylinder. */
        fun point(u: Float, v: Float): com.ivory.magicgardenspatial.domain.model.PotVector {
            val d = skyDirection(u, v); val k = RADIUS / kotlin.math.sqrt(d.x * d.x + d.z * d.z)
            return com.ivory.magicgardenspatial.domain.model.PotVector(d.x * k, d.y * k, d.z * k)
        }
    }

    /**
     * The courtyard (headset round of 2026-12-04: the first one felt cramped). The standing spot is the origin; the
     * player looks along -z. Walls and fence are built from whole segments of the supplied models at their NATIVE
     * proportions, scaled uniformly: every length below is a whole number of such segments, so nothing is
     * stretched. [Native] holds the proportions measured on the supplied models; a JVM test checks the arithmetic.
     */
    object Native {
        /** fence.glb: one segment, width x height x depth. */
        const val FENCE_W = 1f; const val FENCE_H = 0.428f; const val FENCE_D = 0.142f
        /** side_wall.glb: its flat stone face is 0.090 behind the pillar fronts; the pillars are the outer 0.15 at each end. */
        const val SIDE_W = 1f; const val SIDE_H = 0.508f; const val SIDE_D = 0.200f
        const val SIDE_FACE_TO_FRONT = 0.090f; const val SIDE_PILLAR = 0.15f; const val SIDE_FACE_BOTTOM = 0.07f; const val SIDE_FACE_TOP = 0.42f
        /**
         * house_wall.glb: flat face 0.177 behind the front-most point (the doorstep); door, frame and porch within
         * +-0.148 of the centre; the step reaches 0.177 in front of the face, +-0.172 wide, 0.06 high; the eave
         * begins at 0.42 of the height and stands 0.056 out.
         */
        const val HOUSE_W = 1f; const val HOUSE_H = 0.558f; const val HOUSE_D = 0.644f
        const val HOUSE_FACE_TO_FRONT = 0.177f; const val HOUSE_DOOR_HALF = 0.148f; const val HOUSE_STEP_HALF = 0.172f
        const val HOUSE_STEP_HEIGHT = 0.06f; const val HOUSE_EAVE_FROM = 0.42f; const val HOUSE_EAVE_OUT = 0.056f
        const val HOUSE_LEAF_W = 0.18f; const val HOUSE_LEAF_H = 0.37f
        /**
         * Furniture: width x height x depth, and the height of the surface a plant stands on.
         * Final fix 2026-12-06: the two top heights were below the models' real tops, so a Flower Patch's painted
         * ground (4 to 8 mm above the surface) lay inside the table and only its tufts showed. Measured from the
         * packaged files' upward-facing triangles inside the top's radius: the round table's top is flat at 0.798
         * (it was 0.791: 6 mm low as shown); the coffee table's top is uneven, 0.416 to 0.458, and 0.4525 has nine
         * tenths of it at or below the surface (it was 0.445).
         */
        const val SOFA_W = 1f; const val SOFA_H = 0.597f; const val SOFA_D = 0.546f
        const val COFFEE_W = 1f; const val COFFEE_H = 0.461f; const val COFFEE_D = 0.984f; const val COFFEE_TOP = 0.4525f
        const val TABLE_W = 1f; const val TABLE_H = 0.799f; const val TABLE_D = 1f; const val TABLE_TOP = 0.798f
        const val CHAIR_W = 0.52f; const val CHAIR_H = 1f; const val CHAIR_D = 0.596f
    }

    /** The picket fence: 0.8 m tall. One segment is then [FENCE_UNIT] long and [FENCE_DEPTH] deep. */
    const val FENCE_HEIGHT = 0.8f
    const val FENCE_UNIT = FENCE_HEIGHT / Native.FENCE_H * Native.FENCE_W
    const val FENCE_DEPTH = FENCE_HEIGHT / Native.FENCE_H * Native.FENCE_D
    /** The front fence, about 3.5 m ahead: three segments, so the yard is [HALF_WIDTH] to each side (about 2.8 m). */
    const val FENCE_Z = -3.6f
    const val FRONT_SEGMENTS = 3
    const val HALF_WIDTH = FRONT_SEGMENTS * FENCE_UNIT / 2
    /** The centre line of the side fences and of the side walls: flush with the ends of the front fence. */
    const val SIDE_X = HALF_WIDTH - FENCE_DEPTH / 2
    /** The side fences: one segment each, from behind the front fence back to the side walls. */
    const val SIDE_FENCE_SEGMENTS = 1
    const val SIDE_FENCE_MIN_Z = FENCE_Z + FENCE_DEPTH / 2
    /**
     * The side walls (2026-12-04 evening: longer and taller, so Ivy and wall items are seen at about eye height):
     * 1.5 m tall, so one native segment is [SIDE_LENGTH] (2.95 m) long. [SIDE_SEGMENTS] whole segments run back from
     * the end of the side fence. The house wall's face stays about 2.6 m behind the standing spot ([HOUSE_Z]); the
     * walls run on behind that face, inside the house wall's depth, where they cannot be seen from the yard
     * ([SIDE_BACK_Z]). So no segment is stretched or cut, and the wall the player sees is [SIDE_MIN_Z]..[SIDE_MAX_Z].
     */
    const val SIDE_HEIGHT = 1.5f
    const val SIDE_SCALE = SIDE_HEIGHT / Native.SIDE_H
    const val SIDE_LENGTH = SIDE_SCALE * Native.SIDE_W
    const val SIDE_SEGMENTS = 2
    const val SIDE_MIN_Z = SIDE_FENCE_MIN_Z + SIDE_FENCE_SEGMENTS * FENCE_UNIT
    const val SIDE_BACK_Z = SIDE_MIN_Z + SIDE_SEGMENTS * SIDE_LENGTH
    /** The house wall's flat face, about 2.6 m behind the standing spot (where it was): the seen part of the side walls ends on it. */
    const val HOUSE_Z = 2.63f
    const val SIDE_MAX_Z = HOUSE_Z
    /** The middle (z) of side-wall segment [k] (0 = the front one). */
    fun sideSegmentZ(k: Int): Float = SIDE_MIN_Z + (k + 0.5f) * SIDE_LENGTH
    /** The side wall's flat inner face (the line its model is fitted to and its Ivy plane floats in front of). */
    const val SIDE_FACE_X = SIDE_X - SIDE_SCALE * (Native.SIDE_D / 2 - Native.SIDE_FACE_TO_FRONT)
    const val SIDE_PILLAR_OUT = SIDE_SCALE * Native.SIDE_FACE_TO_FRONT
    /** As wide as the outer faces of the two side walls; the height follows from the model's proportions. */
    const val HOUSE_WIDTH = 2 * (SIDE_X + SIDE_SCALE * Native.SIDE_D / 2)
    const val HOUSE_HEIGHT = HOUSE_WIDTH / Native.HOUSE_W * Native.HOUSE_H
    const val HOUSE_STEP_OUT = HOUSE_WIDTH * Native.HOUSE_FACE_TO_FRONT
    const val HOUSE_STEP_HALF = HOUSE_WIDTH * Native.HOUSE_STEP_HALF
    const val HOUSE_STEP_HEIGHT = HOUSE_WIDTH * Native.HOUSE_STEP_HEIGHT
    const val HOUSE_EAVE_Y = HOUSE_WIDTH * Native.HOUSE_EAVE_FROM
    /**
     * The door in the CENTRE of the house wall: the way back to the room garden (a tap shows "Back to room"). No
     * Ivy and no wall item on the door, its frame, its step or under the eave.
     */
    const val DOOR_X = 0f
    const val DOOR_WIDTH = HOUSE_WIDTH * Native.HOUSE_LEAF_W
    const val DOOR_MIN_X = DOOR_X - DOOR_WIDTH / 2
    const val DOOR_MAX_X = DOOR_X + DOOR_WIDTH / 2
    const val DOOR_HEIGHT = HOUSE_WIDTH * Native.HOUSE_LEAF_H
    /** Half the width of the door with its frame and porch; an Ivy plane keeps [DOOR_CLEAR] more. */
    const val DOOR_ZONE_HALF = HOUSE_WIDTH * Native.HOUSE_DOOR_HALF
    const val DOOR_CLEAR = 0.10f
    /** An Ivy and wall-item plane floats this far in front of its wall's flat face. */
    const val SURFACE_FRONT = 0.01f
    /** A house-wall plane keeps this far from the doorstep, the side walls, the ground and the eave. */
    const val HOUSE_PLANE_CLEAR = 0.05f

    /** Where plants and items may stand or be carried: inside the fence and the walls. */
    const val AREA_MIN_X = -(SIDE_X - SIDE_SCALE * Native.SIDE_D / 2 - 0.10f)
    const val AREA_MAX_X = -AREA_MIN_X
    const val AREA_MIN_Z = FENCE_Z + FENCE_DEPTH / 2 + 0.10f
    const val AREA_MAX_Z = HOUSE_Z - 0.10f
    const val AREA_MAX_Y = 2.5f

    /**
     * The Magic Tree's DEFAULT spot: front-left, in front of the sofa, inside the fence and off the stone patch. It is
     * [MAGIC_TREE_SCALE] times its room-garden size (2.3 m tall) and the Magic Meadow grows round it. The player can
     * drag and turn it; the pose is saved in the Immersive Garden's own Magic Tree file ([magicTree]).
     */
    const val MAGIC_TREE_X = -1.75f
    const val MAGIC_TREE_Z = -2.7f
    const val MAGIC_TREE_SCALE = 2.2f
    /** The tree faces the standing spot (a turn about +y from "facing +z"). */
    val MAGIC_TREE_YAW: Float = kotlin.math.atan2(-MAGIC_TREE_X, -MAGIC_TREE_Z)
    /**
     * The pose the tree is shown at. A saved pose is kept when it has today's size (the player's own drag or turn);
     * one from an earlier build (another size, or none) gives the default spot.
     */
    fun magicTree(saved: com.ivory.magicgardenspatial.domain.model.PotTransform?, base: com.ivory.magicgardenspatial.domain.model.PotTransform): com.ivory.magicgardenspatial.domain.model.PotTransform {
        val s = saved?.scale
        val mine = s != null && listOf(s.x, s.y, s.z).all { kotlin.math.abs(it - MAGIC_TREE_SCALE) < 1e-3f } &&
            saved.position.x in AREA_MIN_X..AREA_MAX_X && saved.position.z in AREA_MIN_Z..AREA_MAX_Z
        return if (mine) saved!! else magicTree(base)
    }
    fun magicTree(base: com.ivory.magicgardenspatial.domain.model.PotTransform) = base.copy(
        // The tree's own origin is at half its height: its base is then exactly on the ground.
        position = com.ivory.magicgardenspatial.domain.model.PotVector(MAGIC_TREE_X, MAGIC_TREE_SCALE * com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullHeight / 2, MAGIC_TREE_Z),
        rotation = PotRotation(0f, sin(MAGIC_TREE_YAW / 2f), 0f, cos(MAGIC_TREE_YAW / 2f)),
        scale = com.ivory.magicgardenspatial.domain.model.PotVector(MAGIC_TREE_SCALE, MAGIC_TREE_SCALE, MAGIC_TREE_SCALE))

    /** The stone patch in front of the standing spot, 2.6 m across: only the coffee table stands on it (wholly). */
    const val PATCH_X = 0f
    const val PATCH_Z = -1.4f
    const val PATCH_RADIUS = 1.3f
    /**
     * The stone patch's edge (2026-12-05) is not a circle: it waves in and out, and at [PATCH_GAPS] a rim stone is
     * missing (the edge dips in; grass grows there, see [patchRimTufts]). The radius toward [angle] (radians, 0 = +x,
     * toward +z), as a fraction of [PATCH_RADIUS]: between 0.78 and 0.95. The picture's own stones end at about 0.93.
     */
    val PATCH_GAPS = floatArrayOf(0.6f, 2.3f, 3.9f, 5.2f)
    fun patchEdge(angle: Float): Float {
        // The phases put the widest part toward the sofa (angle pi), where the coffee table stands near the rim.
        var f = 0.90f + 0.03f * sin(3f * angle + 4.712f) + 0.02f * sin(7f * angle + 4.712f)
        // ... and a broad bulge on that side, so that the round table is on stones all the way round.
        run { var d = (angle - 2.9f) % (2 * PI.toFloat()); if (d > PI) d -= 2 * PI.toFloat(); if (d < -PI) d += 2 * PI.toFloat(); f += 0.05f * kotlin.math.exp(-(d / 0.5f) * (d / 0.5f)) }
        for (gap in PATCH_GAPS) {
            var d = (angle - gap) % (2 * PI.toFloat()); if (d > PI) d -= 2 * PI.toFloat(); if (d < -PI) d += 2 * PI.toFloat()
            f -= 0.09f * kotlin.math.exp(-(d / 0.10f) * (d / 0.10f))
        }
        return f.coerceIn(0.78f, 0.95f)
    }
    /** Grass over the rim: a clump in each gap and a few between them, on the edge itself (x, z). */
    val patchRimTufts: List<Pair<Float, Float>> = (PATCH_GAPS.toList() + listOf(1.45f, 1.9f, 4.55f, 5.9f)).map { a ->
        val r = PATCH_RADIUS * patchEdge(a); PATCH_X + r * cos(a) to PATCH_Z + r * sin(a) }

    /** A box of furniture: centre of its foot, size along x, y and z (in the yard's axes, after its turn). */
    data class Box(val name: String, val x: Float, val z: Float, val sizeX: Float, val height: Float, val sizeZ: Float) {
        val minX get() = x - sizeX / 2; val maxX get() = x + sizeX / 2; val minZ get() = z - sizeZ / 2; val maxZ get() = z + sizeZ / 2
    }
    /** Real sizes, each model at its native proportions. Sofa 1.6 m wide, its back to the left fence, facing +x. */
    const val SOFA_WIDTH = 1.6f
    val sofa = Box("sofa", -1.85f, -1.2f, SOFA_WIDTH * Native.SOFA_D, SOFA_WIDTH * Native.SOFA_H, SOFA_WIDTH)
    /** The round coffee table in front of the sofa: 0.9 m across, its top 0.40 m high. */
    const val COFFEE_SIZE = 0.9f
    val coffeeTable = Box("coffee_table", -0.75f, -1.2f, COFFEE_SIZE * Native.COFFEE_D, COFFEE_SIZE * Native.COFFEE_H, COFFEE_SIZE)
    const val COFFEE_TOP_HEIGHT = COFFEE_SIZE * Native.COFFEE_TOP
    const val COFFEE_TOP_RADIUS = 0.36f
    /** The round table front-right: 0.75 m tall, so 0.94 m across; its top is 0.74 m high. */
    const val TABLE_X = 1.85f
    const val TABLE_Z = -1.9f
    const val TABLE_FULL_HEIGHT = 0.75f
    const val TABLE_SIZE = TABLE_FULL_HEIGHT / Native.TABLE_H
    const val TABLE_HEIGHT = TABLE_SIZE * Native.TABLE_TOP
    /** The part of the top a plant may stand on. */
    const val TABLE_RADIUS = 0.40f
    /** Two chairs, 0.9 m tall, one each side of the table along z, each facing it. */
    const val CHAIR_HEIGHT = 0.9f
    const val CHAIR_GAP = 0.09f
    private const val CHAIR_REACH = TABLE_SIZE / 2 + CHAIR_GAP + CHAIR_HEIGHT * Native.CHAIR_D / 2
    val chairs = listOf(
        Box("chair_front", TABLE_X, TABLE_Z - CHAIR_REACH, CHAIR_HEIGHT * Native.CHAIR_W, CHAIR_HEIGHT, CHAIR_HEIGHT * Native.CHAIR_D),
        Box("chair_back", TABLE_X, TABLE_Z + CHAIR_REACH, CHAIR_HEIGHT * Native.CHAIR_W, CHAIR_HEIGHT, CHAIR_HEIGHT * Native.CHAIR_D))
    const val CHAIR_SEAT_HEIGHT = 0.45f
    val table = Box("table", TABLE_X, TABLE_Z, TABLE_SIZE, TABLE_FULL_HEIGHT, TABLE_SIZE)

    /** Everything solid that stands in the yard, as boxes on the ground: for the no-intersection test and the contact shadows. */
    data class Solid(val name: String, val minX: Float, val maxX: Float, val minZ: Float, val maxZ: Float, val height: Float)
    private fun Box.solid() = Solid(name, minX, maxX, minZ, maxZ, height)
    val furniture: List<Solid> get() = listOf(sofa.solid(), coffeeTable.solid(), table.solid()) + chairs.map { it.solid() }
    val structures: List<Solid> get() = listOf(
        Solid("fence_front", -HALF_WIDTH, HALF_WIDTH, FENCE_Z - FENCE_DEPTH / 2, FENCE_Z + FENCE_DEPTH / 2, FENCE_HEIGHT),
        Solid("fence_left", -SIDE_X - FENCE_DEPTH / 2, -SIDE_X + FENCE_DEPTH / 2, SIDE_FENCE_MIN_Z, SIDE_MIN_Z, FENCE_HEIGHT),
        Solid("fence_right", SIDE_X - FENCE_DEPTH / 2, SIDE_X + FENCE_DEPTH / 2, SIDE_FENCE_MIN_Z, SIDE_MIN_Z, FENCE_HEIGHT),
        Solid("side_wall_left", -SIDE_X - SIDE_SCALE * Native.SIDE_D / 2, -SIDE_X + SIDE_SCALE * Native.SIDE_D / 2, SIDE_MIN_Z, SIDE_MAX_Z, SIDE_HEIGHT),
        Solid("side_wall_right", SIDE_X - SIDE_SCALE * Native.SIDE_D / 2, SIDE_X + SIDE_SCALE * Native.SIDE_D / 2, SIDE_MIN_Z, SIDE_MAX_Z, SIDE_HEIGHT),
        Solid("house_wall", -HOUSE_WIDTH / 2, HOUSE_WIDTH / 2, HOUSE_Z, HOUSE_Z + HOUSE_WIDTH * (Native.HOUSE_D - Native.HOUSE_FACE_TO_FRONT), HOUSE_HEIGHT),
        Solid("house_step", -HOUSE_STEP_HALF, HOUSE_STEP_HALF, HOUSE_Z - HOUSE_STEP_OUT, HOUSE_Z, HOUSE_STEP_HEIGHT))
    /** The Magic Tree's footprint at its default spot (its crown is wider above head height; this is the trunk and roots). */
    const val MAGIC_TREE_RADIUS = 0.62f
    val magicTreeSolid: Solid get() = Solid("magic_tree", MAGIC_TREE_X - MAGIC_TREE_RADIUS, MAGIC_TREE_X + MAGIC_TREE_RADIUS, MAGIC_TREE_Z - MAGIC_TREE_RADIUS, MAGIC_TREE_Z + MAGIC_TREE_RADIUS, MAGIC_TREE_SCALE * com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullHeight)

    /**
     * One flat, upright, invisible plane for Magic Ivy and wall items. ([x], [z]) is the centre of its bottom
     * edge; its front (local +z) is turned by [yaw] about +y (0 = facing +z). The plane is the local z = 0
     * rectangle, [width] wide and [height] tall, standing on the ground.
     */
    data class Wall(val id: String, val x: Float, val z: Float, val yaw: Float, val width: Float, val height: Float,
                    /** The plane's lower edge above the ground (a wall's base stands out in front of its face). */
                    val bottom: Float = 0f) {
        val rotation: PotRotation get() = PotRotation(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))
        val pose: IvyWallPose get() = IvyWallPose(SurfacePoint(x, 0f, z), rotation)
        /** The rectangle in the plane's own axes, counter-clockwise seen from its front. */
        val local: DetectedSurface get() = DetectedSurface(id, listOf(
            SurfacePoint(-width / 2, bottom, 0f), SurfacePoint(width / 2, bottom, 0f),
            SurfacePoint(width / 2, height, 0f), SurfacePoint(-width / 2, height, 0f)),
            listOf(0, 1, 2, 0, 2, 3), SurfaceOrientation.Vertical, "WALL")
        fun wall() = IvyWall(id, local, pose)
    }

    private const val HALF_TURN = PI.toFloat()
    /** Fixed IDs: a saved stroke or wall item belongs to its plane by this ID. The fence is not one of them. */
    val walls: List<Wall> = run {
        // Side walls: the flat stone face of each segment between its two pillars, above the base and below the cap
        // (measured). The back segment's face is seen only as far as the house wall.
        val sideZ = sideSegmentZ(0)
        val sideWidth = SIDE_LENGTH * (1 - 2 * Native.SIDE_PILLAR) - 0.06f
        val backFrom = SIDE_MIN_Z + SIDE_LENGTH * (1 + Native.SIDE_PILLAR) + 0.03f; val backTo = HOUSE_Z - 0.05f
        val sideBottom = SIDE_SCALE * Native.SIDE_FACE_BOTTOM + 0.02f; val sideTop = SIDE_SCALE * Native.SIDE_FACE_TOP - 0.02f
        // The house wall (2026-12-05): its flat face on both sides of the door takes Ivy and wall items again. Not the
        // door, not the step (the planes begin beside it) and not the eave (they end under it).
        val houseFrom = HOUSE_STEP_HALF + HOUSE_PLANE_CLEAR; val houseTo = SIDE_FACE_X - HOUSE_PLANE_CLEAR
        val houseTop = HOUSE_EAVE_Y - HOUSE_PLANE_CLEAR
        listOf(
            Wall(SURFACE_PREFIX + "wall-left", -SIDE_FACE_X + SURFACE_FRONT, sideZ, HALF_TURN / 2, sideWidth, sideTop, sideBottom),
            Wall(SURFACE_PREFIX + "wall-right", SIDE_FACE_X - SURFACE_FRONT, sideZ, -HALF_TURN / 2, sideWidth, sideTop, sideBottom),
            Wall(SURFACE_PREFIX + "wall-left-back", -SIDE_FACE_X + SURFACE_FRONT, (backFrom + backTo) / 2, HALF_TURN / 2, backTo - backFrom, sideTop, sideBottom),
            Wall(SURFACE_PREFIX + "wall-right-back", SIDE_FACE_X - SURFACE_FRONT, (backFrom + backTo) / 2, -HALF_TURN / 2, backTo - backFrom, sideTop, sideBottom),
            // Named from the wall's own front, as before: "right" is at the player's left when they face the house.
            Wall(SURFACE_PREFIX + "wall-house-right", -(houseFrom + houseTo) / 2, HOUSE_Z - SURFACE_FRONT, HALF_TURN, houseTo - houseFrom, houseTop, HOUSE_PLANE_CLEAR),
            Wall(SURFACE_PREFIX + "wall-house-left", (houseFrom + houseTo) / 2, HOUSE_Z - SURFACE_FRONT, HALF_TURN, houseTo - houseFrom, houseTop, HOUSE_PLANE_CLEAR))
    }
    fun ivyWalls(): Map<String, IvyWall> = walls.associate { it.id to it.wall() }
    /**
     * The one house-wall plane of the first build (the door was at one side then). Its strokes stay in the file as
     * they are and are shown where they were painted, except one that crosses today's door ([bind]).
     */
    const val LEGACY_HOUSE = SURFACE_PREFIX + "wall-house"

    private fun rectangle(id: String, minX: Float, maxX: Float, minZ: Float, maxZ: Float, y: Float, label: String) = DetectedSurface(id, listOf(
        SurfacePoint(minX, y, minZ), SurfacePoint(minX, y, maxZ), SurfacePoint(maxX, y, maxZ), SurfacePoint(maxX, y, minZ)),
        listOf(0, 1, 2, 0, 2, 3), SurfaceOrientation.Up, label)

    /** The ground plants stand on (y = 0). */
    val ground: DetectedSurface = rectangle(SURFACE_PREFIX + "ground", AREA_MIN_X, AREA_MAX_X, AREA_MIN_Z, AREA_MAX_Z, 0f, "FLOOR")
    private fun round(id: String, x: Float, z: Float, y: Float, radius: Float): DetectedSurface {
        val n = 16
        val ring = List(n) { i -> val a = 2 * PI * i / n; SurfacePoint(x + (radius * cos(a)).toFloat(), y, z + (radius * sin(a)).toFloat()) }
        return DetectedSurface(id, listOf(SurfacePoint(x, y, z)) + ring, (0 until n).flatMap { i -> listOf(0, 1 + (i + 1) % n, 1 + i) }, SurfaceOrientation.Up, "TABLE")
    }
    /** The two round table tops at the models' real top heights. */
    val coffeeTableTop: DetectedSurface = round(SURFACE_PREFIX + "coffee-table-top", coffeeTable.x, coffeeTable.z, COFFEE_TOP_HEIGHT, COFFEE_TOP_RADIUS)
    val tableTop: DetectedSurface = round(SURFACE_PREFIX + "table-top", TABLE_X, TABLE_Z, TABLE_HEIGHT, TABLE_RADIUS)
    /**
     * The height of the surface a contact shadow lies on: the table top an item stands on (its centre over the top
     * and its underside at the top's height or above, with a little slack), else the ground.
     */
    fun shadowSurface(x: Float, z: Float, underside: Float): Float {
        for ((cx, cz, top, radius) in listOf(listOf(coffeeTable.x, coffeeTable.z, COFFEE_TOP_HEIGHT, COFFEE_TOP_RADIUS), listOf(TABLE_X, TABLE_Z, TABLE_HEIGHT, TABLE_RADIUS)))
            if (kotlin.math.hypot(x - cx, z - cz) <= radius && underside >= top - 0.05f) return top
        return 0f
    }
    /**
     * Final fix 2026-12-06, display only: an item saved on a table top before the top heights were corrected has
     * its underside up to [RESEAT_M] under the top. It is shown standing on the top; its saved place is not
     * rewritten (it is saved at the new height when the player next moves it).
     */
    const val RESEAT_M = 0.012f
    fun reseated(x: Float, z: Float, underside: Float): Float {
        for ((cx, cz, top, radius) in listOf(listOf(coffeeTable.x, coffeeTable.z, COFFEE_TOP_HEIGHT, COFFEE_TOP_RADIUS), listOf(TABLE_X, TABLE_Z, TABLE_HEIGHT, TABLE_RADIUS)))
            if (kotlin.math.hypot(x - cx, z - cz) <= radius && underside < top && underside >= top - RESEAT_M) return top
        return underside
    }
    /** The horizontal surfaces, for the existing placement rules: the ground and the two table tops. */
    val supports: List<DetectedSurface> = listOf(ground, coffeeTableTop, tableTop)

    /**
     * Restore rule for a stroke saved on one of the planes: the plane is found by its fixed ID, its shape must be
     * unchanged and the whole path must still lie on it. No anchor, session or scene fingerprint is involved. The
     * real-wall rule ([IvySpatialBinding.bind]) is not used and not changed.
     */
    fun bind(s: IvySavedStroke, walls: Map<String, IvyWall>): IvySpatialBinding.Bound? {
        if (!s.path.planeId.startsWith(SURFACE_PREFIX)) return null
        if (s.path.planeId == LEGACY_HOUSE) return bindLegacy(s, walls)
        val current = walls[s.path.planeId]?.takeIf { it.valid } ?: return null
        if (current.local.vertices != s.wall.local.vertices || current.local.indices != s.wall.local.indices) return null
        val p = s.path.points
        if (p.isEmpty() || !p.all(current::contains) || !p.zipWithNext().all { (a, b) -> current.covers(a, b) }) return null
        val id = "ivy-restored-${s.path.id}"
        return IvySpatialBinding.Bound(s.path.copy(planeId = id), s.wall.copy(id = id, local = s.wall.local.copy(id = id), pose = restoredPose(s, current)), "immersive-plane")
    }

    /**
     * Where a saved stroke's plane is for showing it. Since round 7 the planes are handed to the Ivy where the yard
     * really is in the Stage ([current]); before, they were handed over in the yard's own coordinates, and a stroke
     * was saved (and shown, and erased) with that pose. Such a stroke keeps that pose, so that it stays exactly where
     * the player painted it; nothing in the file is rewritten. Every other stroke is on today's plane.
     */
    internal fun restoredPose(s: IvySavedStroke, current: IvyWall): IvyWallPose {
        val own = walls.firstOrNull { it.id == s.path.planeId }?.wall()?.pose ?: return current.pose
        fun near(a: IvyWallPose, b: IvyWallPose) = (a.position - b.position).length() < 0.001f &&
            kotlin.math.abs(a.rotation.x * b.rotation.x + a.rotation.y * b.rotation.y + a.rotation.z * b.rotation.z + a.rotation.w * b.rotation.w) > 0.999999f
        return if (near(s.wall.pose, own) && !near(own, current.pose)) own else current.pose
    }

    /**
     * A stroke saved on the first build's single house-wall plane. The yard was rebuilt on 2026-12-04 (the house
     * wall stands further back), so its saved place is now in mid-air: it is not shown. Nothing is rewritten or
     * deleted; the stroke stays in the file. (A stroke on a plane whose size changed is not shown either: [bind].)
     */
    @Suppress("UNUSED_PARAMETER")
    private fun bindLegacy(s: IvySavedStroke, walls: Map<String, IvyWall>): IvySpatialBinding.Bound? = null
}
