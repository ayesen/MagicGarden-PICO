package com.ivory.magicgardenspatial.content.roomgarden

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.MeadowAssets
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.decor.WallFace
import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.ivy.CourtyardModels
import com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
import com.ivory.magicgardenspatial.domain.ivy.IvyWall
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition
import com.ivory.magicgardenspatial.domain.surface.DetectedSurface
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.resource.TextureColorSpace
import com.pico.spatial.core.ecs.resource.TextureCreateOption
import com.pico.spatial.core.ecs.resource.TextureEncoding
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the Ivy session needs from "the walls". Implemented by the real plane session and the Immersive Garden. */
internal interface IvySurfaceSource {
    /** True for code-defined surfaces: no plane tracking, no world anchors, restore by fixed surface ID. */
    val virtual: Boolean get() = false
    fun wallGeometry(): Map<String, IvyWall>
    fun trackingRunning(): Boolean
    fun trackingStatus(): String
    fun wallCount(): Int
    fun drawingMode(enabled: Boolean)
    fun wallId(entity: Entity?): String?
    fun drawingInventory(): String
    /** The wall of the stroke in progress keeps its estimate; nothing to do for a surface that never changes. */
    fun holdWall(id: String?) {}
}

/**
 * 2026-12-04 loading: the Courtyard models are imported in the background from the moment the player chooses the
 * Immersive Garden (while the send-off and the portal play), into the process's model templates, one after the
 * other in the order the garden asks for them. The garden then only copies them. Safe to call again; a failure is
 * logged and the garden imports that model itself, as before.
 */
internal object CourtyardPreload {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false
    @Volatile var ms = -1L
    @Synchronized fun start(context: android.content.Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        scope.launch {
            val begin = android.os.SystemClock.uptimeMillis()
            val packaged = try { app.assets.open(CourtyardModels.MANIFEST).bufferedReader().use { CourtyardModels.manifest(it.readText()) } } catch (e: Exception) { emptyMap() }
            val loader = AssetModelLoader(app)
            val order = listOf(CourtyardModels.SIDE_WALL, CourtyardModels.HOUSE_WALL, CourtyardModels.FENCE, CourtyardModels.SOFA, CourtyardModels.COFFEE_TABLE, CourtyardModels.TABLE, CourtyardModels.CHAIR)
            for (file in order) packaged[file]?.let { p -> loader.prefetchQuietly(SpatialAssetDefinition(p.id, "${CourtyardModels.FOLDER}/$file", p.sha256, p.bytes, 1f, 1f)) }
            ms = android.os.SystemClock.uptimeMillis() - begin
            Log.i(ImmersiveGardenSession.TAG, "IMMERSIVE_PRELOAD models=${order.count { it in packaged }} ms=$ms")
        }
    }
}

/** Sizes, colours and asset paths of the Immersive Garden's surroundings. */
internal object ImmersiveGardenTuning {
    /**
     * The sky: a 360 degree equirectangular panorama (2:1), made from the supplied picture by
     * Tools/Immersive/make_sky.py (see Tools/Immersive/README.md).
     */
    const val SKY_ASSET = "textures/immersive/sky.jpg"
    /** The gradient drawn by the same script: shown when the panorama cannot be used. */
    const val SKY_GRADIENT_ASSET = "textures/immersive/sky_gradient.jpg"
    /** The stone patch: loaded by the SDK's own decoder (straight alpha), shown with blending so its soft edge shows no fringe. */
    const val STONE_TEXTURE_MAX_WIDTH = 1024
    /**
     * The horizon is at eye level: the sky sphere and its scenery band are centred this high above the ground
     * (headset round of 2026-12-04; a sky centred on the floor put the horizon 4 degrees below the eyes).
     */
    const val EYE_LEVEL = 1.5f
    /**
     * The ground reaches the horizon: a disc of the sky's own ground colour ([SKY_GROUND], the colour of
     * sky_base.jpg below the band: GROUND_RGB in Tools/Immersive/make_sky_band.py, which checks it against the picture), [GROUND_RADIUS] wide
     * (the sky sphere hides what lies beyond it). The painted lawn covers the yard and [LAWN_HALF] around it, and
     * fades into that colour between [FADE_FROM] (just outside the fence corners) and [FADE_TO] metres from the
     * standing spot: there is no edge between lawn and sky.
     */
    val SKY_GROUND = Color4(156 / 255f, 164 / 255f, 70 / 255f, 1f)
    const val GROUND_FADE_ASSET = "textures/immersive/ground_fade.png"
    /**
     * Contact shadows (2026-12-04, the first look priority): soft dark blobs, laid flat under all
     * furniture, along the walls, under every fence post, under the Magic Tree and under each placed plant and
     * decoration. Without them everything looked as if it floated.
     */
    val SHADOW_COLOR = Color4(0.03f, 0.05f, 0.02f, 1f)
    /**
     * Fourteen layers of 14 percent, all of them over the inner part of the blob (all but [SHADOW_SOFT] of its
     * radius), one fewer with each step to the edge (six layers showed as rings). They are blended in linear light, so
     * the middle (12 percent of the lawn's light left) looks about 60 percent darker, the outermost ring about 7.
     */
    const val SHADOW_LAYERS = 14
    const val SHADOW_LAYER_OPACITY = 0.14f
    /** The part of a blob's radius over which it fades out. */
    const val SHADOW_SOFT = 0.5f
    /** A blob is this much wider than what it lies under. */
    const val SHADOW_SPREAD = 1.6f
    /**
     * Shadows lie on the surface a thing stands on (2026-12-05: at 3 cm above it they seemed to float under small
     * things). On the ground 1 cm; the painted lawn was lowered instead ([LAWN_Y]), because a blob less than 2 cm
     * above the lawn was not drawn on the emulator from a few metres away (depth precision). On a table top 6 mm.
     */
    const val SHADOW_LIFT = 0.010f
    const val TABLE_SHADOW_LIFT = 0.006f
    /**
     * Heights of the flat layers, from below: the painted lawn, the stone patch (drawn with the solid things, so
     * that everything see-through above it shows: the Magic Meadow and Flower Patch grounds at +4 to +8 mm, the
     * shadows at +10 mm), then y = 0 where everything stands.
     */
    const val LAWN_Y = -0.012f
    const val PATCH_Y = -0.006f
    const val MAX_OBJECT_SHADOWS = 80
    const val GROUND_RADIUS = 45f
    const val LAWN_HALF = 10.2f
    const val FADE_FROM = 4.7f
    const val FADE_TO = 10f
    const val FADE_END = 15f
    /** Shown when no sky picture can be used: warm daylight, never black. */
    val SKY_FALLBACK = Color4(0.96f, 0.80f, 0.62f, 1f)
    /** The flat lawn under the painted one: the average colour of the meadow ground texture. */
    val GROUND_COLOR = Color4(0.455f, 0.549f, 0.176f, 1f)
    /** The painted lawn: square cells of the meadow ground texture's inner part, mirrored cell to cell so the seams match. */
    const val GROUND_CELL_M = 0.6f
    const val GROUND_UV_MIN = 0.3f
    const val GROUND_UV_MAX = 0.7f
    /** Three directional lights (the values of the SDK lighting sample), so plants are lit without the room's light. */
    const val KEY = 2100f
    const val FILL = 1050f
    const val BACK = 650f
    /**
     * 2026-12-04: a warm golden key light from the front-left, where the sky's glow is (it travels to the back
     * right and down), a warm fill from the other side, and a soft light from below-behind that lifts the shadows.
     * Directional lights: the environment-lighting route was not taken (see the handoff: no KTX tool on this PC).
     */
    val KEY_DIRECTION = Vector3(0.45f, -0.62f, 0.64f)
    val KEY_COLOR = Color4(1f, 0.87f, 0.64f, 1f)
    val FILL_DIRECTION = Vector3(-0.62f, -0.38f, -0.68f)
    val FILL_COLOR = Color4(1f, 0.91f, 0.80f, 1f)
    val LIFT_DIRECTION = Vector3(-0.15f, 0.55f, -0.82f)
    val LIFT_COLOR = Color4(0.96f, 0.93f, 1f, 1f)
    // Placeholder colours of the furniture and walls (plain boxes until the Courtyard models are supplied).
    val WALL = Color4(0.93f, 0.89f, 0.80f, 1f)
    val WALL_CAP = Color4(0.62f, 0.50f, 0.38f, 1f)
    val HOUSE = Color4(0.96f, 0.93f, 0.86f, 1f)
    val DOOR_FRAME = Color4(0.45f, 0.33f, 0.22f, 1f)
    val DOOR_GLASS = Color4(0.62f, 0.76f, 0.82f, 1f)
    val FENCE = Color4(0.97f, 0.96f, 0.92f, 1f)
    val STONE = Color4(0.70f, 0.68f, 0.62f, 1f)
    val WOOD = Color4(0.60f, 0.44f, 0.28f, 1f)
    val CUSHION = Color4(0.86f, 0.80f, 0.66f, 1f)
}

/** Counters for native tests. */
internal object ImmersiveGardenDiagnostics {
    val created = AtomicInteger()
    val closed = AtomicInteger()
    /** Sessions whose surroundings exist now. */
    val live = AtomicInteger()
    /** "flat" until a picture is on the sphere, then "panorama" or "gradient". */
    @Volatile var sky = "none"
    /** True when the sky will not change any more. */
    @Volatile var skySettled = false
    /** The halves of the sharp horizon band that are shown (2, or 0 with a fallback sky). */
    @Volatile var skyBands = 0
    /** How long the garden showed the flat colour before its sky picture: 0 when the preloaded pictures were ready. */
    @Volatile var skyWaitMs = -1L
    @Volatile var ground = "none"
    /** The lawn's fade into the sky's ground colour is shown. */
    @Volatile var groundFade = false
    /** Contact shadows shown: the fixed ones (furniture, walls, fence) and those under plants and decorations. */
    @Volatile var fixedShadows = 0
    @Volatile var objectShadows = 0
    /** Grass tufts standing against posts, wall bases and furniture. */
    @Volatile var tufts = 0
    @Volatile var walls = 0
    @Volatile var lights = 0
    @Volatile var props = 0
    /** Largest distance of a plane's corners from its ideal flat, upright rectangle, in metres. */
    @Volatile var wallFlatError = Float.NaN
    @Volatile var targetsEnabled = false
    /** The house door's tap target exists and takes a ray. */
    @Volatile var doorTarget = false
    /** Per piece: "placeholder", "pending" (its model is loading) or "model". */
    val pieces = ConcurrentHashMap<String, String>()
    /** Model entities in the scene (a chair twice, every fence segment, every pot). */
    val modelUses = AtomicInteger()
    /** Listed files that could not be loaded or fitted: their placeholders were built instead. */
    val modelFailures = AtomicInteger()
    /** "texture" or "flat". */
    @Volatile var stonePatch = "none"
    /** The patch is cut out by alpha and drawn with the solid things (false: blended, the fallback). */
    @Volatile var stonePatchMasked = false
    /** Each object shadow as shown: x, y, z, and the height of the surface it lies on. */
    @Volatile var objectShadowSpots: List<FloatArray> = emptyList()
    /** True when no listed model is still loading. */
    @Volatile var modelsSettled = false
    /** The last fit, per file: bounds as measured and the bounds after the fit, in the place's own axes. */
    val fits = ConcurrentHashMap<String, String>()
    /** Per file: min x, y, z and max x, y, z of its first use after the fit, in the place's own axes. */
    val fitted = ConcurrentHashMap<String, List<Float>>()
}

/** The key of the house door's light in [com.ivory.magicgardenspatial.content.MagicDoorLight]. */
internal const val HOUSE_DOOR_LIGHT = "house-door"

/**
 * v1.1 Immersive Garden (StageStyle.Full): sky, lawn, lights, the balcony (side walls, fence, house wall,
 * furniture: each a supplied Courtyard model when one is packaged, see [CourtyardModels], otherwise a placeholder
 * of plain boxes), the invisible Ivy planes and the house door's tap target. Everything hangs under one root at the Stage origin; the
 * system aligns the Stage to the player each time it opens. No plane tracking, no anchors, no saves. Attached
 * before every other feature, so the player never looks at black.
 */
internal class ImmersiveGardenSession(private val context: Context) : RoomGardenFeature, IvySurfaceSource {
    override val virtual = true
    private var garden: Entity? = null
    private val owners = linkedMapOf<String, Entity>()
    private val hits = mutableListOf<Entity>()
    /** The house door's tap target (the way back to the room garden). Not a ray target in Plant / Erase Ivy. */
    private var door: Entity? = null
    private var doorWanted = true
    private var walls = emptyMap<String, IvyWall>()
    private val textures = mutableListOf<TextureResource>()
    private var meadow: MeadowAssets.Ground? = null
    private var groundFar: UnlitMaterial? = null
    private var lawnSlab: Entity? = null
    private var drawing = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val loader = AssetModelLoader(context)
    private val stepMs = linkedMapOf<String, Long>()
    private val L = ImmersiveGardenLayout
    private val T = ImmersiveGardenTuning

    override fun attach(root: Entity) {
        val begin = android.os.SystemClock.uptimeMillis()
        val g = Entity().apply { setName("ImmersiveGardenRoot") }
        root.addChild(g); garden = g
        val d = ImmersiveGardenDiagnostics
        d.sky = "none"; d.ground = "none"; d.groundFade = false; d.walls = 0; d.lights = 0; d.props = 0; d.wallFlatError = Float.NaN
        d.pieces.clear(); d.fits.clear(); d.fitted.clear(); d.modelUses.set(0); d.modelFailures.set(0); d.stonePatch = "none"; d.modelsSettled = false
        val packaged = packaged()
        // A piece whose model is packaged waits for it (no placeholder flashes first); the others are built now.
        fun build(piece: String) { if (CourtyardModels.pieceFiles.getValue(piece) in packaged) d.pieces[piece] = "pending" else placeholder(g, piece) }
        step("sky") { sky(g) }
        step("ground") {
            // The ground to the horizon, in the sky's own ground colour, 5 cm under y = 0; and until the painted
            // lawn is there, a lawn-coloured slab under the yard (its top 2 cm under y = 0).
            val far = flat(T.SKY_GROUND)
            groundFar = far
            g.addChild(ModelEntity(ringMesh("ImmersiveGardenGroundFar", listOf(0f to -0.05f, T.GROUND_RADIUS to -0.05f), listOf(0.99f, 0.99f)), far).apply { setName("ImmersiveGardenGroundFar") })
            lawnSlab = box(g, "Lawn", 0f, -0.04f, (L.FENCE_Z + L.HOUSE_Z) / 2, 2 * L.HALF_WIDTH + 1f, 0.04f, L.HOUSE_Z - L.FENCE_Z + 1f, flat(T.GROUND_COLOR))
            d.ground = "flat"
        }
        step("lights") {
            light(g, "Key", T.KEY_DIRECTION, T.KEY_COLOR, T.KEY)
            light(g, "Fill", T.FILL_DIRECTION, T.FILL_COLOR, T.FILL)
            light(g, "Back", T.LIFT_DIRECTION, T.LIFT_COLOR, T.BACK)
        }
        step("balcony") { (CourtyardModels.pieceFiles.keys.filter { it.startsWith("side_wall_") } + listOf("fence", "house_wall")).forEach(::build) }
        step("furniture") { stonePatch(g); listOf("sofa", "coffee_table", "table", "chair_front", "chair_back").forEach(::build) }
        step("ivyPlanes") { L.walls.forEach { plane(g, it) } }
        scope.launch { shadows(g) }
        scope.launch { tufts(g) }
        step("door") {
            // An invisible box over the door, whatever the wall looks like (placeholder or supplied model).
            door = Entity().apply {
                setName("ImmersiveHouseDoorTarget")
                transform().setPosition(Vector3(L.DOOR_X, L.DOOR_HEIGHT / 2, L.HOUSE_Z - 0.03f))
                components.set(CollisionComponent(listOf(ShapeResource.createBox(Vector3(L.DOOR_WIDTH, L.DOOR_HEIGHT, 0.10f))), PhysicsMaterialResource()))
                components.set(InteractableComponent())
                runCatching { components.set(com.pico.spatial.core.ecs.HoverEffectComponent()) }
                enabled = doorWanted
            }.also { g.addChild(it) }
            // The door's light, when the house wall is the supplied model (the placeholder wall has no such door).
            if (CourtyardModels.HOUSE_WALL in packaged) runCatching {
                val holder = Entity().apply {
                    setName("ImmersiveHouseDoorLight")
                    // The wall faces the player: its front is -z here, so the holder is turned half round.
                    transform().setPosition(Vector3(L.DOOR_X, 0f, L.HOUSE_Z)).setQuaternion(com.pico.spatial.core.math.Quat(0f, 1f, 0f, 0f))
                }
                g.addChild(holder)
                com.ivory.magicgardenspatial.content.MagicDoorLight.attach(HOUSE_DOOR_LIGHT, holder, com.ivory.magicgardenspatial.content.MagicDoorLightPlan.house(L.HOUSE_WIDTH, L.HOUSE_HEIGHT))
            }.onFailure { Log.w(TAG, "IMMERSIVE_DOOR_LIGHT_FAILED", it) }
            ImmersiveGardenDiagnostics.doorTarget = doorWanted
        }
        walls = L.ivyWalls().filterKeys { it in owners }
        refreshStageWalls(g)
        d.walls = owners.size
        d.wallFlatError = flatError(g)
        d.created.incrementAndGet(); d.live.incrementAndGet()
        Log.i(TAG, "IMMERSIVE_CREATED durationMs=${android.os.SystemClock.uptimeMillis() - begin} stepsMs=$stepMs sky=${d.sky} ground=${d.ground} " +
            "ivyPlanes=${walls.keys} lights=${d.lights} props=${d.props} wallFlatError=${d.wallFlatError} stonePatch=${d.stonePatch} packaged=${packaged.keys.sorted()} pieces=${d.pieces.toSortedMap()}")
        if (packaged.keys.any { it.endsWith(".glb") }) scope.launch { models(g, packaged) } else d.modelsSettled = true
        // The painted lawn needs the shared meadow texture, which loads off the main thread; the flat lawn shows until then.
        scope.launch {
            try {
                val texture = MeadowAssets.acquire(context)
                if (garden !== g) { MeadowAssets.release(texture); return@launch }
                meadow = texture
                // The lawn's fade into the sky's ground colour: one small straight-alpha picture, used for the ring
                // over the lawn's outer part and (its solid end) for the far ground, so both are one colour.
                val fade = native(T.GROUND_FADE_ASSET, "ImmersiveGardenGroundFade")
                if (garden !== g) return@launch
                g.addChild(paintedGround(texture))
                runCatching { lawnSlab?.let { it.getParent()?.removeChild(it); it.destroy() } }; lawnSlab = null
                if (fade != null) {
                    groundFar?.let { it.setBaseColorTexture(fade); it.setBaseColor(Color4(1f, 1f, 1f, 1f)) }
                    val ring = UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
                        setBaseColorTexture(fade); setCullingMode(MaterialCullingMode.NONE); setDepthTest(true); setDepthWrite(false); setOpacity(1f) }
                    // Clear at the fence corners, solid from FADE_TO on; it rises a few centimetres with the distance so
                    // that it never shimmers against the lawn under it.
                    g.addChild(ModelEntity(ringMesh("ImmersiveGardenGroundFade", listOf(T.FADE_FROM to 0.004f, T.FADE_TO to 0.03f, T.FADE_END to 0.05f), listOf(0.01f, 0.99f, 0.99f)), ring)
                        .apply { setName("ImmersiveGardenGroundFade") })
                    d.groundFade = true
                }
                d.ground = "painted"
                Log.i(TAG, "IMMERSIVE_GROUND painted=true fade=${fade != null}")
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "IMMERSIVE_GROUND_TEXTURE_FAILED usingFlatColour=true", e) }
        }
    }

    private inline fun step(name: String, block: () -> Unit) {
        // A failed part must not take the Stage down; the log names what is missing.
        val t = android.os.SystemClock.uptimeMillis()
        try { block() } catch (e: Exception) { Log.e(TAG, "IMMERSIVE_STEP_FAILED step=$name", e) }
        stepMs[name] = android.os.SystemClock.uptimeMillis() - t
    }

    private fun flat(color: Color4) = UnlitMaterial.create().apply { setBaseColor(color) }

    private fun texture(asset: String, maxWidth: Int): TextureResource {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(asset).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Not a picture: $asset" }
        var sample = 1
        while (bounds.outWidth / sample > maxWidth) sample *= 2
        val bitmap: Bitmap = checkNotNull(context.assets.open(asset).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }) { "Cannot decode $asset" }
        val made = try { TextureResource.create(bitmap) } finally { bitmap.recycle() }
        textures.add(made)
        Log.i(TAG, "IMMERSIVE_TEXTURE asset=$asset size=${bounds.outWidth}x${bounds.outHeight} sample=$sample")
        return made
    }

    /**
     * The sky sphere shows the flat colour at once; the picture (the panorama, else the gradient) is decoded on
     * an IO worker and put on it when ready, so entering never waits for it.
     */
    private fun sky(g: Entity) {
        val d = ImmersiveGardenDiagnostics
        val material = UnlitMaterial.create().apply { setCullingMode(MaterialCullingMode.NONE); setBaseColor(T.SKY_FALLBACK) }
        g.addChild(ModelEntity(skyMesh(), material).apply { setName("ImmersiveGardenSky"); transform().setPosition(Vector3(0f, T.EYE_LEVEL, 0f)) })
        d.sky = "flat"; d.skySettled = false; d.skyBands = 0; d.skyWaitMs = -1
        // The pictures decoded once for the whole app (ImmersiveSky): normally ready before the garden is entered.
        if (!failSkyForTest && skyAssetsForTest == null) {
            val pending = ImmersiveSky.preload(context)
            val show = { p: ImmersiveSky.Pictures ->
                material.setBaseColorTexture(p.base); material.setBaseColor(Color4(1f, 1f, 1f, 1f))
                if (p.front != null && p.back != null) for ((texture, start, name) in listOf(Triple(p.front, com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.SkyBand.FRONT_U, "Front"), Triple(p.back, com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.SkyBand.BACK_U, "Back"))) {
                    val band = UnlitMaterial.create().apply { setCullingMode(MaterialCullingMode.NONE); setBaseColorTexture(texture) }
                    g.addChild(ModelEntity(bandMesh(start), band).apply { setName("ImmersiveGardenSkyBand$name"); transform().setPosition(Vector3(0f, T.EYE_LEVEL, 0f)) }); d.skyBands++
                }
                d.sky = p.name
            }
            val began = android.os.SystemClock.uptimeMillis()
            @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
            val ready = if (pending.isCompleted) runCatching { pending.getCompleted() }.getOrNull() else null
            if (ready != null) {
                runCatching { show(ready) }.onFailure { Log.w(TAG, "IMMERSIVE_SKY_SHOW_FAILED", it) }
                d.skyWaitMs = 0; d.skySettled = true
                Log.i(TAG, "IMMERSIVE_SKY shown=${d.sky} waitMs=0 preloadMs=${ImmersiveSky.loadMs}")
                return
            }
            scope.launch {
                val p = runCatching { pending.await() }.getOrNull()
                if (!isActive || garden !== g) return@launch
                if (p != null) runCatching { show(p) }.onFailure { Log.w(TAG, "IMMERSIVE_SKY_SHOW_FAILED", it) }
                d.skyWaitMs = android.os.SystemClock.uptimeMillis() - began; d.skySettled = true
                Log.i(TAG, "IMMERSIVE_SKY shown=${d.sky} waitMs=${d.skyWaitMs} preloadMs=${ImmersiveSky.loadMs}")
            }
            return
        }
        scope.launch {
            for ((asset, name) in skyAssetsForTest ?: listOf(T.SKY_ASSET to "panorama", T.SKY_GRADIENT_ASSET to "gradient")) {
                try {
                    check(!failSkyForTest) { "test" }
                    val begin = android.os.SystemClock.uptimeMillis()
                    // The native decode cannot be interrupted: its result is used or closed, never dropped.
                    val loaded = withContext(Dispatchers.IO + NonCancellable) {
                        TextureResource.load(cached(asset).absolutePath, LoadType.FROM_STORAGE, TextureCreateOption().apply {
                            this.name = "ImmersiveGardenSky"; colorSpace = TextureColorSpace.SRGB; textureEncoding = TextureEncoding.SRGB
                        })
                    }
                    if (!isActive || garden !== g) { runCatching { loaded.close() }; return@launch }
                    textures.add(loaded)
                    material.setBaseColorTexture(loaded); material.setBaseColor(Color4(1f, 1f, 1f, 1f))
                    d.sky = name
                    Log.i(TAG, "IMMERSIVE_SKY shown=$name asset=$asset loadMs=${android.os.SystemClock.uptimeMillis() - begin}")
                    break
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { Log.w(TAG, "IMMERSIVE_SKY_TEXTURE_FAILED asset=$asset", e) }
            }
            d.skySettled = true
        }
    }

    /**
     * The sky sphere, built here so the picture's place is certain (the SDK sphere's own texture layout is not
     * documented): see [ImmersiveGardenLayout.skyDirection]. The first and last columns are separate vertices at
     * the same place behind the player, so the picture does not wrap backwards across the seam.
     */
    private fun skyMesh(): MeshResource {
        val columns = 64; val rows = 32; val r = L.SKY_RADIUS
        val positions = ArrayList<Vector3>(); val normals = ArrayList<Vector3>(); val uvs = ArrayList<Vector2>()
        for (j in 0..rows) for (i in 0..columns) {
            val u = i / columns.toFloat(); val v = j / rows.toFloat()
            val d = L.skyDirection(u, v)
            positions.add(Vector3(d.x * r, d.y * r, d.z * r)); normals.add(Vector3(-d.x, -d.y, -d.z)); uvs.add(Vector2(u, 1f - v))   // texture rows count from the bottom (seen on the emulator, 2026-12-04)
        }
        val indices = ArrayList<Int>()
        for (j in 0 until rows) for (i in 0 until columns) {
            val a = j * (columns + 1) + i; val b = a + 1; val c = a + columns + 1; val e = c + 1
            indices.addAll(listOf(a, b, e, a, e, c))
        }
        val model = MeshModel(positions, indices, normals, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        return MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(r, r, r)), "ImmersiveGardenSky")
    }

    /** A copy of a packaged picture as a file, for the SDK's file loader. Rewritten each time: the asset may change with a build. */
    /** One half of the horizon band ([ImmersiveGardenLayout.SkyBand]), from the panorama's column [startU] half a turn on. */
    private fun bandMesh(startU: Float): MeshResource {
        val columns = 48; val rows = 12; val b = com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout.SkyBand
        val positions = ArrayList<Vector3>(); val normals = ArrayList<Vector3>(); val uvs = ArrayList<Vector2>()
        for (j in 0..rows) for (i in 0..columns) {
            val u = startU + 0.5f * i / columns; val v = b.TOP_V + (b.BOTTOM_V - b.TOP_V) * j / rows
            val p = b.point(u, v); val n = kotlin.math.sqrt(p.x * p.x + p.z * p.z)
            positions.add(Vector3(p.x, p.y, p.z)); normals.add(Vector3(-p.x / n, 0f, -p.z / n)); uvs.add(Vector2(b.pictureU(u, startU), 1f - b.pictureV(v)))
        }
        val indices = ArrayList<Int>()
        for (j in 0 until rows) for (i in 0 until columns) {
            val a = j * (columns + 1) + i; val c = a + columns + 1
            indices.addAll(listOf(a, a + 1, c + 1, a, c + 1, c))
        }
        val model = MeshModel(positions, indices, normals, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        val r = L.SKY_RADIUS
        return MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(r, r, r)), "ImmersiveGardenSkyBand")
    }

    private fun cached(asset: String): File {
        val directory = File(context.cacheDir, "spatial-textures")
        check(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "Cannot create texture cache" }
        val target = File(directory, "immersive-" + asset.substringAfterLast('/'))
        val temporary = File(directory, "${target.name}.${android.os.Process.myPid()}.tmp")
        try {
            context.assets.open(asset).use { input -> FileOutputStream(temporary).use { input.copyTo(it); it.fd.sync() } }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } finally { temporary.delete() }
    }

    private fun light(g: Entity, name: String, direction: Vector3, color: Color4, intensity: Float) {
        g.addChild(Entity().apply {
            setName("ImmersiveGardenLight$name")
            transform().setQuaternion(fromForward(direction))
            components.set(DirectionalLightComponent(color, intensity, false))
        })
        ImmersiveGardenDiagnostics.lights++
    }

    /** Shortest rotation from the default light direction (0,0,-1) to [d]. */
    private fun fromForward(d: Vector3): Quat {
        val l = sqrt(d.x * d.x + d.y * d.y + d.z * d.z); val x = d.x / l; val y = d.y / l; val z = d.z / l
        val w = 1f - z
        if (w < 1e-5f) return Quat(0f, 1f, 0f, 0f)
        val n = sqrt(y * y + x * x + w * w)
        return Quat(y / n, -x / n, 0f, w / n)
    }

    /** A placeholder box: centre ([x], [y], [z]), size along x, y and z. Visual only: no collider, so it never takes a ray. */
    private fun box(parent: Entity, name: String, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, material: UnlitMaterial): ModelEntity {
        val made = ModelEntity(MeshResource.createBox(Vector3(sx, sy, sz)), material).apply { setName("Immersive$name"); transform().setPosition(Vector3(x, y, z)) }
        parent.addChild(made); ImmersiveGardenDiagnostics.props++
        return made
    }
    private fun disc(parent: Entity, name: String, x: Float, y: Float, z: Float, radius: Float, height: Float, material: UnlitMaterial) {
        parent.addChild(ModelEntity(MeshResource.createCylinder(height, radius), material).apply { setName("Immersive$name"); transform().setPosition(Vector3(x, y, z)) })
        ImmersiveGardenDiagnostics.props++
    }

    /** The placeholder of one piece (the names of [CourtyardModels.pieceFiles]), under its own entity. */
    private fun placeholder(garden: Entity, piece: String) {
        val g = Entity().apply { setName("ImmersivePlaceholder_$piece") }
        garden.addChild(g)
        val wood = flat(T.WOOD)
        when (piece) {
            "side_wall_left", "side_wall_right", "side_wall_left_back", "side_wall_right_back" -> {
                val side = if (piece.startsWith("side_wall_left")) -1f else 1f
                // The front segment, and the seen part of the back one (as far as the house wall).
                val from = if (piece.endsWith("_back")) L.SIDE_MIN_Z + L.SIDE_LENGTH else L.SIDE_MIN_Z
                val to = if (piece.endsWith("_back")) L.SIDE_MAX_Z else L.SIDE_MIN_Z + L.SIDE_LENGTH
                val sideZ = (from + to) / 2; val sideLength = to - from
                // The inner face is exactly at x = +-HALF_WIDTH; the Ivy plane floats 1 cm in front of it.
                box(g, "SideWall", side * (L.SIDE_FACE_X + 0.05f), L.SIDE_HEIGHT / 2, sideZ, 0.10f, L.SIDE_HEIGHT, sideLength, flat(T.WALL))
                box(g, "SideWallCap", side * (L.SIDE_FACE_X + 0.05f), L.SIDE_HEIGHT + 0.02f, sideZ, 0.16f, 0.04f, sideLength, flat(T.WALL_CAP))
            }
            "fence" -> {
                val fence = flat(T.FENCE)
                // The fence turns the corners and meets the side walls.
                for (side in listOf(-1f, 1f)) fence(g, if (side < 0) "FenceSideLeft" else "FenceSideRight", side * L.SIDE_X, side * L.SIDE_X, L.SIDE_FENCE_MIN_Z, L.SIDE_MIN_Z, fence)
                fence(g, "FenceFront", -L.HALF_WIDTH, L.HALF_WIDTH, L.FENCE_Z, L.FENCE_Z, fence)
            }
            "house_wall" -> {
                // The house wall behind the player, wider than the balcony, with the door (a picture only).
                box(g, "HouseWall", 0f, L.HOUSE_HEIGHT / 2, L.HOUSE_Z + 0.10f, L.HOUSE_WIDTH, L.HOUSE_HEIGHT, 0.20f, flat(T.HOUSE))
                val doorX = (L.DOOR_MIN_X + L.DOOR_MAX_X) / 2; val doorWidth = L.DOOR_MAX_X - L.DOOR_MIN_X
                box(g, "DoorFrame", doorX, L.DOOR_HEIGHT / 2, L.HOUSE_Z - 0.01f, doorWidth, L.DOOR_HEIGHT, 0.02f, flat(T.DOOR_FRAME))
                box(g, "DoorGlass", doorX, L.DOOR_HEIGHT / 2 + 0.04f, L.HOUSE_Z - 0.022f, doorWidth - 0.16f, L.DOOR_HEIGHT - 0.24f, 0.004f, flat(T.DOOR_GLASS))
                box(g, "DoorHandle", L.DOOR_MIN_X + 0.11f, 1.0f, L.HOUSE_Z - 0.035f, 0.03f, 0.12f, 0.03f, flat(T.WALL_CAP))
            }
            "sofa" -> {
                // Sofa on the left, its back to the left wall.
                val s = L.sofa; val cushion = flat(T.CUSHION)
                box(g, "SofaBase", s.x, 0.20f, s.z, s.sizeX, 0.40f, s.sizeZ, wood)
                box(g, "SofaSeat", s.x + 0.04f, 0.45f, s.z, s.sizeX - 0.12f, 0.10f, s.sizeZ - 0.20f, cushion)
                box(g, "SofaBack", s.x - s.sizeX / 2 + 0.07f, s.height / 2 + 0.2f, s.z, 0.14f, s.height - 0.4f, s.sizeZ, wood)
                for (end in listOf(-1f, 1f)) box(g, "SofaArm${if (end < 0) "Front" else "Back"}", s.x, 0.48f, s.z + end * (s.sizeZ / 2 - 0.05f), s.sizeX, 0.16f, 0.10f, wood)
            }
            "coffee_table" -> {
                // Coffee table in front of the sofa: its top is a surface plants can stand on.
                val c = L.coffeeTable
                box(g, "CoffeeTableTop", c.x, c.height - 0.02f, c.z, c.sizeX, 0.04f, c.sizeZ, wood)
                for (i in listOf(-1f, 1f)) for (j in listOf(-1f, 1f))
                    box(g, "CoffeeTableLeg", c.x + i * (c.sizeX / 2 - 0.04f), (c.height - 0.04f) / 2, c.z + j * (c.sizeZ / 2 - 0.04f), 0.04f, c.height - 0.04f, 0.04f, wood)
            }
            "table" -> {
                // Round table on the right: its top is a surface too.
                disc(g, "TableTop", L.TABLE_X, L.TABLE_HEIGHT - 0.015f, L.TABLE_Z, L.TABLE_RADIUS, 0.03f, wood)
                disc(g, "TableLeg", L.TABLE_X, (L.TABLE_HEIGHT - 0.03f) / 2, L.TABLE_Z, 0.04f, L.TABLE_HEIGHT - 0.03f, wood)
                disc(g, "TableFoot", L.TABLE_X, 0.01f, L.TABLE_Z, 0.22f, 0.02f, wood)
            }
            "chair_front", "chair_back" -> {
                val chair = L.chairs.first { it.name == piece }
                // Each chair's back is on the side away from the table.
                val away = if (chair.z < L.TABLE_Z) -1f else 1f
                box(g, "ChairSeat_${chair.name}", chair.x, L.CHAIR_SEAT_HEIGHT - 0.02f, chair.z, chair.sizeX, 0.04f, chair.sizeZ, wood)
                box(g, "ChairBack_${chair.name}", chair.x, (L.CHAIR_SEAT_HEIGHT + chair.height) / 2, chair.z + away * (chair.sizeZ / 2 - 0.02f), chair.sizeX, chair.height - L.CHAIR_SEAT_HEIGHT, 0.04f, wood)
                for (i in listOf(-1f, 1f)) for (j in listOf(-1f, 1f))
                    box(g, "ChairLeg_${chair.name}", chair.x + i * (chair.sizeX / 2 - 0.03f), (L.CHAIR_SEAT_HEIGHT - 0.04f) / 2, chair.z + j * (chair.sizeZ / 2 - 0.03f), 0.03f, L.CHAIR_SEAT_HEIGHT - 0.04f, 0.03f, wood)
            }
            else -> error("No placeholder for $piece")
        }
        ImmersiveGardenDiagnostics.pieces[piece] = "placeholder"
    }

    /** The files the sync script listed in the manifest. No manifest or an unreadable one: placeholders only. */
    private fun packaged(): Map<String, CourtyardModels.Packaged> = packagedForTest ?: try {
        context.assets.open(CourtyardModels.MANIFEST).bufferedReader().use { CourtyardModels.manifest(it.readText()) }
    } catch (e: IOException) { emptyMap() }

    /**
     * Loads every packaged Courtyard model and stands it at its places, fitted from its measured bounds. A file
     * that does not load or cannot be fitted gets its placeholders instead. One file at a time, off the main
     * thread for the import; the garden is usable meanwhile.
     */
    private suspend fun models(g: Entity, packaged: Map<String, CourtyardModels.Packaged>) {
        val d = ImmersiveGardenDiagnostics
        // Dressing: flower pots and mossy rocks, when the owner has supplied them.
        // Round 8: and bushes (the Stylized Nature MegaKit's, packed by Tools/Immersive/pack_naturekit.py).
        val pots = (CourtyardModels.pots(packaged.keys) + CourtyardModels.rocks(packaged.keys) + CourtyardModels.bushes(packaged.keys)).groupBy { it.file }
        val order = listOf(CourtyardModels.SIDE_WALL, CourtyardModels.HOUSE_WALL, CourtyardModels.FENCE, CourtyardModels.SOFA,
            CourtyardModels.COFFEE_TABLE, CourtyardModels.TABLE, CourtyardModels.CHAIR) + pots.keys.sorted()
        for (file in order.filter { it in packaged }) {
            val pieces = CourtyardModels.pieceFiles.filterValues { it == file }.keys
            val loose = mutableListOf<Entity>(); val placed = mutableListOf<Entity>()
            try {
                val p = packaged.getValue(file)
                val asset = assetForTest?.invoke(file) ?: SpatialAssetDefinition(p.id, "${CourtyardModels.FOLDER}/$file", p.sha256, p.bytes, 1f, 1f)
                // The process keeps one pristine template of each model (imported in the background from the moment the
                // player chose this garden, see [CourtyardPreload]); the garden gets its own copy.
                val first = loader.instantiate(asset)
                if (garden !== g) { runCatching { first.destroy() }; return }
                loose.add(first)
                // Round 8: a bush is leaf cards cut out by their texture's alpha.
                if (CourtyardModels.isBush(file)) com.ivory.magicgardenspatial.content.CutoutMaterials.apply(first, file)
                // The model's own bounds, before it is parented anywhere.
                val b = first.getVisualBounds(null, true, true)
                val min = PotVector(b.min.x, b.min.y, b.min.z); val max = PotVector(b.max.x, b.max.y, b.max.z)
                val places = when {
                    file == CourtyardModels.FENCE -> CourtyardModels.fence(min, max)
                    file in pots -> pots.getValue(file)
                    else -> CourtyardModels.places.filter { it.file == file }
                }
                check(places.isNotEmpty()) { "No place for $file with bounds $min..$max" }
                val holders = places.map { checkNotNull(CourtyardModels.holder(min, max, it)) { "Bounds of $file cannot be fitted: $min..$max" } }
                // Every further use is a copy, made while the model has no parent.
                repeat(places.size - 1) { loose.add(checkNotNull(first.clone(Entity.CloneOptions(true, false))) { "clone" }) }
                for ((i, place) in places.withIndex()) {
                    val h = holders[i]
                    val at = Entity().apply {
                        setName("ImmersiveModel_${place.piece}_$i")
                        transform().setPosition(Vector3(place.x, 0f, place.z)).setQuaternion(Quat(0f, sin(place.yaw / 2f), 0f, cos(place.yaw / 2f)))
                    }
                    val holder = Entity().apply {
                        setName("ImmersiveModelHolder")
                        transform().setPosition(Vector3(h.offset.x, h.offset.y, h.offset.z)).setScaleVector(Vector3(h.scale.x, h.scale.y, h.scale.z))
                    }
                    at.addChild(holder); g.addChild(at); placed.add(at)
                    holder.addChild(loose.removeAt(0))
                }
                val fitted = placed.first().getChildren().first().getVisualBounds(placed.first(), true, true)
                d.fitted[file] = listOf(fitted.min.x, fitted.min.y, fitted.min.z, fitted.max.x, fitted.max.y, fitted.max.z)
                d.fits[file] = "source=$min..$max fitted=${fitted.min}..${fitted.max} scale=${holders.first().scale} uses=${places.size}"
                d.modelUses.addAndGet(places.size)
                pieces.forEach { d.pieces[it] = "model" }
                Log.i(TAG, "IMMERSIVE_MODEL file=$file ${d.fits[file]}")
            } catch (e: CancellationException) {
                loose.forEach { runCatching { it.destroy() } }
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "IMMERSIVE_MODEL_FAILED file=$file usingPlaceholder=${pieces.isNotEmpty()}", e)
                (loose + placed).forEach { runCatching { it.destroy() } }
                d.modelFailures.incrementAndGet()
                if (garden === g) pieces.forEach { runCatching { placeholder(g, it) }.onFailure { x -> Log.e(TAG, "IMMERSIVE_PLACEHOLDER_FAILED piece=$it", x) } }
            }
        }
        d.modelsSettled = true
        Log.i(TAG, "IMMERSIVE_MODELS_SETTLED pieces=${d.pieces.toSortedMap()} uses=${d.modelUses.get()} failures=${d.modelFailures.get()}")
    }

    /**
     * A packaged picture decoded by the SDK's own loader on an IO worker: straight (not premultiplied) alpha, as the
     * meadow ground is. (An Android Bitmap is premultiplied; shown with blending that gives a dark fringe.) Null on failure.
     */
    private suspend fun native(asset: String, name: String): TextureResource? = try {
        val loaded = withContext(Dispatchers.IO + NonCancellable) {
            TextureResource.load(cached(asset).absolutePath, LoadType.FROM_STORAGE, TextureCreateOption().apply {
                this.name = name; colorSpace = TextureColorSpace.SRGB; textureEncoding = TextureEncoding.SRGB
                mipmapMode = com.pico.spatial.core.ecs.resource.TextureMipmapMode.GENERATE_ALL
            })
        }
        if (garden == null) { runCatching { loaded.close() }; null } else { textures.add(loaded); loaded }
    } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "IMMERSIVE_TEXTURE_FAILED asset=$asset", e); null }

    /**
     * Grass tufts against the fence posts, the wall bases and the furniture's feet ([CourtyardModels.tuftSpots]):
     * each a copy of the meadow model's first ring of tufts, drawn in, turned and sized a little differently from
     * spot to spot. Visual only (no ray target). A failure leaves the yard without them.
     */
    private suspend fun tufts(g: Entity) {
        try {
            val asset = com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog.MeadowTufts
            val template = com.ivory.magicgardenspatial.content.assets.CoreModelTemplates.template(loader, asset)
            if (garden !== g) return
            val root = Entity().apply { setName("ImmersiveGardenTufts") }; g.addChild(root)
            var made = 0
            for ((i, spot) in CourtyardModels.tuftSpots.withIndex()) {
                val copy = com.ivory.magicgardenspatial.content.assets.CoreModelTemplates.copy(asset, template) ?: break
                val all = mutableListOf<Entity>()
                fun walk(e: Entity) { all += e; e.getChildren().forEach(::walk) }
                walk(copy)
                val first = all.firstOrNull { it.getName() == "Ring_0" }
                if (first == null) { copy.destroy(); break }
                for (e in all) if (e !== first && e.getName().startsWith("Ring_")) { e.getParent()?.removeChild(e); e.destroy() }
                val kept = mutableListOf<Entity>()
                fun keep(e: Entity) { kept += e; e.getChildren().forEach(::keep) }
                keep(copy)
                for (e in kept) {
                    if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
                    if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
                }
                val spread = 0.55f + 0.12f * ((i * 7) % 5) / 4f; val tall = 0.9f + 0.5f * ((i * 3) % 4) / 3f; val yaw = i * 2.4f
                root.addChild(Entity().apply {
                    setName("ImmersiveGardenTuft_$i")
                    transform().setPosition(Vector3(spot.first, 0f, spot.second)).setQuaternion(Quat(0f, sin(yaw / 2f), 0f, cos(yaw / 2f))).setScaleVector(Vector3(spread, tall, spread))
                    addChild(copy)
                })
                made++
                if (i % 4 == 3) kotlinx.coroutines.yield()
                if (garden !== g) return
            }
            ImmersiveGardenDiagnostics.tufts = made
            Log.i(TAG, "IMMERSIVE_TUFTS made=$made of=${CourtyardModels.tuftSpots.size}")
        } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "IMMERSIVE_TUFTS_FAILED", e) }
    }

    /**
     * Contact shadows. The fixed ones (furniture, walls, fence posts) are made once; the Magic Tree's and those of
     * placed plants and decorations follow [objectShadows], which the garden screen calls a few times a second.
     */
    private var shadowRoot: Entity? = null
    private val objectBlobs = ArrayList<ModelEntity?>()
    private val objectSizes = ArrayList<Long>()
    private var blobSerial = 0
    /**
     * One blob: an ellipse of the real size made of [ImmersiveGardenTuning.SHADOW_LAYERS] flat layers, each smaller
     * than the one under it, in one mesh with one plain dark see-through material: where more layers overlap it is
     * darker, so the edge is soft. No picture: on the emulator blobs that used a picture were drawn on open lawn but
     * not under the furniture (2026-12-04, cause not found), plain ones were drawn everywhere.
     */
    private fun blob(name: String, x: Float, y: Float, z: Float, sizeX: Float, sizeZ: Float): ModelEntity? {
        val root = shadowRoot ?: return null
        val n = 24; val layers = T.SHADOW_LAYERS
        val positions = ArrayList<Vector3>(); val indices = ArrayList<Int>()
        for (layer in 0 until layers) {
            val f = 1f - layer * (T.SHADOW_SOFT / (layers - 1)); val h = layer * 0.0003f
            val centre = positions.size
            positions.add(Vector3(0f, h, 0f))
            for (i in 0 until n) { val a = 2 * Math.PI * i / n; positions.add(Vector3(sizeX / 2 * f * cos(a).toFloat(), h, sizeZ / 2 * f * sin(a).toFloat())) }
            for (i in 0 until n) { indices.add(centre); indices.add(centre + 1 + (i + 1) % n); indices.add(centre + 1 + i) }
        }
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, List(positions.size) { Vector2(0.5f, 0.5f) })
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(sizeX / 2, 0.004f, sizeZ / 2)), "${name}_${++blobSerial}")
        val material = UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
            setBaseColor(T.SHADOW_COLOR); setCullingMode(MaterialCullingMode.NONE); setDepthTest(true); setDepthWrite(false); setOpacity(T.SHADOW_LAYER_OPACITY) }
        return ModelEntity(mesh, material).apply { setName(name); transform().setPosition(Vector3(x, y, z)); root.addChild(this) }
    }
    private suspend fun shadows(g: Entity) {
        val d = ImmersiveGardenDiagnostics
        if (garden !== g) return
        try {
            shadowRoot = Entity().apply { setName("ImmersiveGardenShadows") }.also { g.addChild(it) }
            val k = T.SHADOW_SPREAD; val y = T.SHADOW_LIFT
            var fixed = 0
            // Furniture: one blob under each piece.
            for (f in L.furniture) { blob("ImmersiveShadow_${f.name}", (f.minX + f.maxX) / 2, y, (f.minZ + f.maxZ) / 2, (f.maxX - f.minX) * k, (f.maxZ - f.minZ) * k); fixed++ }
            // Walls: a long soft band along each base, on the yard's side.
            for (side in listOf(-1f, 1f)) { blob("ImmersiveShadow_side_wall", side * (L.SIDE_FACE_X - 0.05f), y, (L.SIDE_MIN_Z + L.SIDE_MAX_Z) / 2, 0.9f, (L.SIDE_MAX_Z - L.SIDE_MIN_Z) * 1.1f); fixed++ }
            for (side in listOf(-1f, 1f)) { blob("ImmersiveShadow_house_wall", side * (L.HOUSE_STEP_HALF + L.SIDE_FACE_X) / 2, y, L.HOUSE_Z - 0.05f, (L.SIDE_FACE_X - L.HOUSE_STEP_HALF) * 1.25f, 1.0f); fixed++ }
            blob("ImmersiveShadow_house_step", 0f, y, L.HOUSE_Z - L.HOUSE_STEP_OUT / 2, 2 * L.HOUSE_STEP_HALF * 1.3f, L.HOUSE_STEP_OUT * 1.5f); fixed++
            // Fence: a blob under every post (the two ends of every segment) and a faint band under each run.
            val posts = LinkedHashSet<Pair<Int, Int>>()
            for (r in CourtyardModels.fenceRuns) {
                val length = maxOf(kotlin.math.abs(r.x1 - r.x0), kotlin.math.abs(r.z1 - r.z0)); val n = Math.round(length / L.FENCE_UNIT).coerceAtLeast(1)
                for (i in 0..n) posts.add(Math.round((r.x0 + (r.x1 - r.x0) * i / n) * 20) to Math.round((r.z0 + (r.z1 - r.z0) * i / n) * 20))
                val alongX = r.z0 == r.z1
                blob("ImmersiveShadow_fence_run", (r.x0 + r.x1) / 2, y, (r.z0 + r.z1) / 2, if (alongX) length * 1.05f else 0.5f, if (alongX) 0.5f else length * 1.05f); fixed++
            }
            for ((px, pz) in posts) { blob("ImmersiveShadow_fence_post", px / 20f, y, pz / 20f, 0.55f, 0.55f); fixed++ }
            d.fixedShadows = fixed
            Log.i(TAG, "IMMERSIVE_SHADOWS fixed=$fixed posts=${posts.size}")
        } catch (e: Exception) { Log.w(TAG, "IMMERSIVE_SHADOWS_FAILED", e) }
    }

    /**
     * Main thread. [spots]: for each standing plant or decoration its centre x, the height of its underside, its
     * centre z and its width and depth. One blob each, reused from call to call; the rest are hidden.
     */
    fun objectShadows(spots: List<FloatArray>) {
        if (shadowRoot == null) return
        val shown = (shadowSpotsForTest ?: spots).take(T.MAX_OBJECT_SHADOWS); val placed = ArrayList<FloatArray>()
        for ((i, s) in shown.withIndex()) {
            // A blob is remade only when what it lies under changes size (to 4 cm); else it is only moved.
            val w = s[3] * T.SHADOW_SPREAD; val d = s[4] * T.SHADOW_SPREAD
            val key = Math.round(w * 25).toLong() * 1000 + Math.round(d * 25)
            if (i >= objectBlobs.size) { objectBlobs.add(null); objectSizes.add(-1L) }
            if (objectSizes[i] != key) {
                objectBlobs[i]?.let { it.getParent()?.removeChild(it); runCatching { it.destroy() } }
                objectBlobs[i] = blob("ImmersiveShadow_object_$i", s[0], 0f, s[2], w, d); objectSizes[i] = key
            }
            // On the surface the thing stands on: the table top under it, else the ground. Never at the thing's own height.
            val surface = L.shadowSurface(s[0], s[2], s[1])
            val y = surface + if (surface > 0f) T.TABLE_SHADOW_LIFT else T.SHADOW_LIFT + 0.002f
            objectBlobs[i]?.let { it.transform().setPosition(Vector3(s[0], y, s[2])); it.enabled = true }
            placed.add(floatArrayOf(s[0], y, s[2], surface))
        }
        ImmersiveGardenDiagnostics.objectShadowSpots = placed
        for (i in shown.size until objectBlobs.size) objectBlobs[i]?.enabled = false
        ImmersiveGardenDiagnostics.objectShadows = shown.size
    }

    /** A flat ring (or disc) round the standing spot: [rings] are (radius, height) from the inside out, [us] the picture's u at each. */
    private fun ringMesh(name: String, rings: List<Pair<Float, Float>>, us: List<Float>): MeshResource {
        val n = 64
        val positions = ArrayList<Vector3>(); val uvs = ArrayList<Vector2>()
        for ((k, ring) in rings.withIndex()) for (i in 0..n) {
            val a = 2 * Math.PI * i / n
            positions.add(Vector3(ring.first * cos(a).toFloat(), ring.second, ring.first * sin(a).toFloat())); uvs.add(Vector2(us[k], 0.5f))
        }
        val indices = ArrayList<Int>()
        for (k in 0 until rings.size - 1) for (i in 0 until n) {
            val a = k * (n + 1) + i; val b = a + 1; val c = a + n + 1; val e = c + 1
            indices.addAll(listOf(a, b, e, a, e, c))
        }
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        val r = rings.last().first
        return MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(r, 0.1f, r)), name)
    }

    /** The round stone patch: the supplied picture when it is packaged, else a flat stone colour. */
    private fun stonePatch(g: Entity) {
        val d = ImmersiveGardenDiagnostics
        val packaged = try { context.assets.open(CourtyardModels.STONE_PATCH_TEXTURE).close(); true } catch (e: IOException) { false }
        if (packaged) scope.launch {
            val picture = native(CourtyardModels.STONE_PATCH_TEXTURE, "ImmersiveStonePatch")
            if (garden !== g) return@launch
            if (picture == null) { disc(g, "StonePatch", L.PATCH_X, 0.003f, L.PATCH_Z, L.PATCH_RADIUS, 0.006f, flat(T.STONE)); d.stonePatch = "flat"; return@launch }
            try {
            // 2026-12-05: the edge follows L.patchEdge (waves, gaps where a rim stone is missing), not a circle.
            val n = 120; val r = L.PATCH_RADIUS
            val positions = arrayListOf(Vector3(0f, 0f, 0f)); val uvs = arrayListOf(Vector2(0.5f, 0.5f))
            for (i in 0 until n) {
                val a = 2 * Math.PI * i / n; val x = cos(a).toFloat(); val z = sin(a).toFloat(); val f = L.patchEdge(a.toFloat())
                // The picture's top is the far side of the patch (away from the player).
                positions.add(Vector3(r * f * x, 0f, r * f * z)); uvs.add(Vector2(0.5f + 0.5f * f * x, 0.5f - 0.5f * f * z))
            }
            val indices = (0 until n).flatMap { i -> listOf(0, 1 + (i + 1) % n, 1 + i) }
            val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
            val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(r, 0.002f, r)), "ImmersiveStonePatch")
            // 2026-12-05: cut out by the picture's alpha (masked), not blended. It is then drawn with the solid things
            // and writes depth, so the see-through things lying on it (meadow, Flower Patches, shadows) are drawn
            // after it and show; blended, it was sorted as one big see-through thing and hid them. If the masked
            // material cannot be made: blended as before.
            val masked = runCatching { UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.MASKED).apply {
                setBaseColorTexture(picture); setCullingMode(MaterialCullingMode.NONE); setOpacityThreshold(0.5f) } }.getOrNull()
            val material = masked ?: UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
                setBaseColorTexture(picture); setCullingMode(MaterialCullingMode.NONE); setDepthTest(true); setDepthWrite(false); setOpacity(1f) }
            g.addChild(ModelEntity(mesh, material).apply { setName("ImmersiveStonePatch"); transform().setPosition(Vector3(L.PATCH_X, T.PATCH_Y, L.PATCH_Z)) })
            d.props++; d.stonePatch = "texture"; d.stonePatchMasked = masked != null
            Log.i(TAG, "IMMERSIVE_STONE_PATCH picture=true masked=${masked != null} edge=irregular")
            } catch (e: Exception) {
                Log.w(TAG, "IMMERSIVE_STONE_TEXTURE_FAILED usingFlatColour=true", e)
                disc(g, "StonePatch", L.PATCH_X, 0.003f, L.PATCH_Z, L.PATCH_RADIUS, 0.006f, flat(T.STONE)); d.stonePatch = "flat"
            }
        } else {
            disc(g, "StonePatch", L.PATCH_X, 0.003f, L.PATCH_Z, L.PATCH_RADIUS, 0.006f, flat(T.STONE))
            d.stonePatch = "flat"
        }
    }

    /** A low picket fence along a straight line on the ground, from ([x0], [z0]) to ([x1], [z1]); it runs along x or along z. */
    private fun fence(g: Entity, name: String, x0: Float, x1: Float, z0: Float, z1: Float, material: UnlitMaterial) {
        val alongX = z0 == z1
        val length = if (alongX) x1 - x0 else z1 - z0
        val cx = (x0 + x1) / 2; val cz = (z0 + z1) / 2
        for ((i, y) in listOf(0.25f, 0.60f).withIndex())
            box(g, "${name}Rail$i", cx, y, cz, if (alongX) length else 0.03f, 0.05f, if (alongX) 0.03f else length, material)
        val pickets = maxOf(2, (length / 0.15f).toInt() + 1)
        val mesh = MeshResource.createBox(Vector3(if (alongX) 0.07f else 0.02f, L.FENCE_HEIGHT, if (alongX) 0.02f else 0.07f))
        for (i in 0 until pickets) {
            val t = i / (pickets - 1f)
            g.addChild(ModelEntity(mesh, material).apply {
                setName("Immersive${name}Picket$i"); transform().setPosition(Vector3(x0 + (x1 - x0) * t, L.FENCE_HEIGHT / 2, z0 + (z1 - z0) * t)) })
            ImmersiveGardenDiagnostics.props++
        }
    }

    /** One invisible Ivy plane: only a ray target, exactly flat and upright, enabled only in Plant / Erase Ivy. */
    private fun plane(g: Entity, w: ImmersiveGardenLayout.Wall) {
        val q = w.rotation
        val owner = Entity().apply { setName("ImmersiveIvyPlane_${w.id}") }
        g.addChild(owner)
        owner.transform().setPosition(Vector3(w.x, 0f, w.z)).setQuaternion(Quat(q.x, q.y, q.z, q.w))
        val wall = w.wall()
        val corners = wall.local.vertices.map { Vector3(it.x, it.y, it.z) }
        // The same two-sided static triangle target as a detected wall.
        val front = PlaneMeshGeometry.create(corners, wall.local.indices, "ImmersiveIvyFront_${w.id}")
        val reverse = PlaneMeshGeometry.create(corners, wall.reverseTriangleIndices, "ImmersiveIvyBack_${w.id}")
        val hit = Entity().apply { setName("ImmersiveIvyTarget_${w.id}") }
        owner.addChild(hit)
        hit.components.set(CollisionComponent(listOf(ShapeResource.createStaticMesh(front), ShapeResource.createStaticMesh(reverse)), PhysicsMaterialResource()))
        hit.components.set(InteractableComponent())
        hit.enabled = drawing
        hits.add(hit); owners[w.id] = owner
    }

    /** Measured from the entities: how far each plane's corners are from the layout's flat, upright rectangle. */
    private fun flatError(g: Entity): Float {
        var worst = 0f
        for ((id, owner) in owners) {
            val wall = L.ivyWalls().getValue(id)
            for (v in wall.local.vertices) {
                val actual = owner.convertPositionTo(Vector3(v.x, v.y, v.z), g)
                val ideal = wall.pose.toStage(v)
                worst = maxOf(worst, Vector3(actual.x - ideal.x, actual.y - ideal.y, actual.z - ideal.z).length())
            }
        }
        return worst
    }

    /** The painted lawn: the yard and [ImmersiveGardenTuning.LAWN_HALF] round the standing spot, in cells of the meadow texture's inner part, mirrored from cell to cell. */
    private fun paintedGround(ground: MeadowAssets.Ground): ModelEntity {
        val half = T.LAWN_HALF
        val n = Math.round(2 * half / T.GROUND_CELL_M); val step = 2 * half / n
        val positions = ArrayList<Vector3>(); val uvs = ArrayList<Vector2>()
        for (j in 0..n) for (i in 0..n) {
            positions.add(Vector3(-half + i * step, 0f, -half + j * step))
            uvs.add(Vector2(if (i % 2 == 0) T.GROUND_UV_MIN else T.GROUND_UV_MAX, if (j % 2 == 0) T.GROUND_UV_MIN else T.GROUND_UV_MAX))
        }
        val indices = ArrayList<Int>()
        for (j in 0 until n) for (i in 0 until n) {
            val a = j * (n + 1) + i; val b = a + 1; val c = a + n + 1; val e = c + 1
            indices.addAll(listOf(a, e, b, a, c, e))
        }
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(half, 0.002f, half)), "ImmersiveGardenPaintedGround")
        val b = com.ivory.magicgardenspatial.content.GrassPatchTuning.GROUND_BRIGHTNESS
        val material = UnlitMaterial.create().apply { setBaseColorTexture(ground.texture); setBaseColor(Color4(b, b, b, 1f)); setCullingMode(MaterialCullingMode.NONE) }
        return ModelEntity(mesh, material).apply { setName("ImmersiveGardenPaintedGround"); transform().setPosition(Vector3(0f, T.LAWN_Y, 0f)) }
    }

    /** The ground and the two table tops, for the existing placement rules. */
    fun supports(): List<DetectedSurface> = if (garden == null) emptyList() else L.supports
    /** Frozen copies of the planes an item can hang on, facing [toward]. */
    fun wallFaces(toward: SurfacePoint?): List<WallFace> =
        if (com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.hideWalls) emptyList() else (if (garden == null) emptyList() else walls.values).mapNotNull { WallMount.face(it, toward) }

    /**
     * Tests and diagnostics: every entity of the yard that can stop a ray (it has a collider) and is enabled, as
     * "name" or "name+interactable". Only the Ivy planes' targets (in Plant / Erase Ivy) and the house door's target
     * (outside them) may be here: a model's own collider would stand between the player and a plane.
     */
    internal fun rayStoppers(): List<String> {
        val out = mutableListOf<String>()
        fun walk(e: Entity, on: Boolean) {
            val enabled = on && e.enabled
            if (enabled && e.components[CollisionComponent::class.java] != null)
                out += e.getName() + if (e.components[InteractableComponent::class.java] != null) "+interactable" else ""
            e.getChildren().forEach { walk(it, enabled) }
        }
        garden?.let { walk(it, true) }
        return out
    }

    /** Tests and diagnostics: the same for the whole scene the yard is in, with each one's place in the yard's coordinates. */
    internal fun sceneRayStoppers(): List<String> {
        val g = garden ?: return emptyList()
        var top: Entity = g
        while (true) top = top.getParent() ?: break
        val out = mutableListOf<String>()
        fun walk(e: Entity, on: Boolean) {
            val enabled = on && e.enabled
            if (enabled && e.components[CollisionComponent::class.java] != null) {
                val p = e.convertPositionTo(Vector3.ZERO, g)
                out += "${e.getName()}@%.2f,%.2f,%.2f".format(p.x, p.y, p.z) + if (e.components[InteractableComponent::class.java] != null) "+interactable" else ""
            }
            e.getChildren().forEach { walk(it, enabled) }
        }
        walk(top, true)
        return out
    }

    /** True when [entity] is the house door's tap target. */
    fun isDoor(entity: Entity?): Boolean = entity != null && entity === door
    /** The door takes a ray only outside Plant / Erase Ivy, so it is never in the way of painting. */
    fun doorTarget(enabled: Boolean) { doorWanted = enabled; door?.let { if (it.enabled != enabled) it.enabled = enabled }; ImmersiveGardenDiagnostics.doorTarget = door?.enabled == true }

    /**
     * The planes for the Ivy, in the coordinates the Ivy works in: the Stage's (the world's), like a detected wall.
     *
     * Round 7 (2026-12-05), the house wall took no Ivy on the headset: the yard is built in the scene root's own
     * coordinates, and that root is not at the Stage's origin (0.256 m behind it, on the headset and the emulator
     * alike). A pointer's point is handed to the Ivy in Stage coordinates, so on the house wall it lay 0.256 m behind
     * the plane and was refused; on a side wall the same offset only slid along the wall, so those worked.
     * [walls] stays in the yard's own coordinates (wall items use it); this is [walls] moved to where the yard
     * really is. Entities are read on the main thread only; elsewhere the last answer is returned.
     */
    override fun wallGeometry(): Map<String, IvyWall> {
        val g = garden ?: return emptyMap()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) refreshStageWalls(g)
        return stageWalls
    }
    private var stageWalls = emptyMap<String, IvyWall>()
    private var stageKey: List<Float>? = null
    private fun refreshStageWalls(g: Entity) {
        val o = g.convertPositionTo(Vector3.ZERO, null); val z = g.convertPositionTo(Vector3(0f, 0f, 1f), null)
        val yaw = kotlin.math.atan2(z.x - o.x, z.z - o.z)
        val key = listOf(o.x, o.y, o.z, yaw)
        if (key == stageKey && stageWalls.keys == walls.keys) return
        if (!key.all { it.isFinite() }) return
        stageKey = key
        val still = kotlin.math.abs(yaw) < 1e-4f
        val turn = com.ivory.magicgardenspatial.domain.model.PotRotation(0f, kotlin.math.sin(yaw / 2f), 0f, kotlin.math.cos(yaw / 2f))
        stageWalls = if (still && o.x == 0f && o.y == 0f && o.z == 0f) walls else walls.mapValues { (_, w) ->
            val p = g.convertPositionTo(Vector3(w.pose.position.x, w.pose.position.y, w.pose.position.z), null)
            val q = w.pose.rotation
            val r = if (still) q else com.ivory.magicgardenspatial.domain.model.PotRotation(
                turn.w * q.x + turn.y * q.z, turn.w * q.y + turn.y * q.w, turn.w * q.z - turn.y * q.x, turn.w * q.w - turn.y * q.y)
            w.copy(pose = w.pose.copy(position = SurfacePoint(p.x, p.y, p.z), rotation = r))
        }
        Log.i(TAG, "IMMERSIVE_IVY_STAGE yardOrigin=$o yawDeg=${Math.toDegrees(yaw.toDouble())} planes=${stageWalls.size}")
    }
    override fun trackingRunning() = garden != null
    override fun trackingStatus() = "IMMERSIVE"
    override fun wallCount() = wallGeometry().size
    override fun drawingMode(enabled: Boolean) {
        if (drawing == enabled && hits.all { it.enabled == enabled }) return
        drawing = enabled
        hits.forEach { if (it.enabled != enabled) it.enabled = enabled }
        ImmersiveGardenDiagnostics.targetsEnabled = enabled
        Log.i(TAG, "IMMERSIVE_IVY_TARGETS enabled=$enabled count=${hits.size}")
    }
    override fun wallId(entity: Entity?): String? {
        var node = entity
        while (node != null) {
            owners.entries.firstOrNull { it.value == node }?.let { return it.key }
            node = node.getParent()
        }
        return null
    }
    override fun drawingInventory() = "immersivePlanes=${walls.keys} targetsEnabled=$drawing"

    /** Every Courtyard model stands (or its placeholder does): the yard is complete. */
    val settled: Boolean get() = ImmersiveGardenDiagnostics.modelsSettled

    override fun close() {
        scope.cancel()
        val had = garden != null
        hits.clear(); owners.clear(); walls = emptyMap(); stageWalls = emptyMap(); stageKey = null; door = null; shadowRoot = null; objectBlobs.clear(); objectSizes.clear(); groundFar = null; lawnSlab = null
        ImmersiveGardenDiagnostics.fixedShadows = 0; ImmersiveGardenDiagnostics.tufts = 0; ImmersiveGardenDiagnostics.objectShadows = 0; ImmersiveGardenDiagnostics.doorTarget = false
        garden?.let { runCatching { it.destroy() } }; garden = null
        // After every material that used them is gone.
        textures.forEach { runCatching { it.close() } }; textures.clear()
        meadow?.let { runCatching { MeadowAssets.release(it) } }; meadow = null
        ImmersiveGardenDiagnostics.targetsEnabled = false
        if (had) { ImmersiveGardenDiagnostics.closed.incrementAndGet(); ImmersiveGardenDiagnostics.live.decrementAndGet() }
        Log.i(TAG, "IMMERSIVE_CLOSED")
    }

    companion object {
        const val TAG = "MagicGardenImmersive"
        /** Test only: the next sessions cannot use the sky picture, to prove the flat-colour fallback. */
        @Volatile internal var failSkyForTest = false
        /** Tests only: the spots to lay object shadows under, in place of the scene's own. */
        @Volatile internal var shadowSpotsForTest: List<FloatArray>? = null
        /** Test only: the sky pictures to try, in order, with the name each reports. */
        @Volatile internal var skyAssetsForTest: List<Pair<String, String>>? = null
        /** Test only: the manifest to use instead of the packaged one, and the asset to load for a file. */
        @Volatile internal var packagedForTest: Map<String, CourtyardModels.Packaged>? = null
        @Volatile internal var assetForTest: ((String) -> SpatialAssetDefinition?)? = null
    }
}
