package com.ivory.magicgardenspatial.content

import android.content.Context
import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.CoreModelTemplates
import com.ivory.magicgardenspatial.content.assets.MeadowAssets
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.surface.PlantFootprint
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.pico.spatial.core.ecs.animation.AnimationBindTarget
import com.pico.spatial.core.ecs.animation.AnimationPlayConfig
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.animation.EaseType
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val TAG = "MagicGardenGrass"

/** v1.1 Grass Patch: every size is here. The art is the former meadow ring, cut down to one patch. */
internal object GrassPatchTuning {
    /** Width of the painted grass a player sees, in metres (where the paint has half faded). */
    const val VISIBLE_M = 0.36f
    /** The painted edge sits at this fraction of the ground texture's half-size (see Meadow/build_meadow.py). */
    const val TEXTURE_EDGE_FRACTION = 0.80f
    /** Edge length of the square ground quad. */
    const val GROUND_SIZE_M = VISIBLE_M / TEXTURE_EDGE_FRACTION
    /**
     * The tufts are the first ring of the meadow model (`Ring_0`: tufts 0.20 m to 0.43 m from the centre, up to
     * 0.142 m high). Drawn in across the ground to this fraction (0.08 m to 0.17 m from the centre) and to this
     * fraction of their height (0.10 m).
     */
    const val TUFTS_SPREAD = 0.40f
    const val TUFTS_HEIGHT = 0.70f
    /** Collider and first-placement footprint: a low box on the surface. The root is at its centre. */
    const val WIDTH = 0.36f
    const val HEIGHT = 0.10f
    /** The ground lies this far above the surface, in metres; each patch a little differently, so two that overlap do not shimmer. */
    const val LIFT_M = 0.004f
    const val LIFT_STEP_M = 0.0006f
    const val LIFT_STEPS = 8
    const val GROUND_BRIGHTNESS = 1.0f

    /** Relative to the root; used before an instance exists (first placement). */
    val footprint = PlantFootprint(SurfacePoint(-WIDTH / 2, -HEIGHT / 2, -WIDTH / 2), SurfacePoint(WIDTH / 2, HEIGHT / 2, WIDTH / 2))

    fun lift(id: String): Float = LIFT_M + LIFT_STEP_M * abs(id.hashCode() % LIFT_STEPS)
}

/** Instrumentation-facing evidence. It cannot say how a patch looks. */
internal object GrassPatchDiagnostics {
    val kits = AtomicInteger()
    val kitsReleased = AtomicInteger()
    val created = AtomicInteger()
    /** Patches made without tufts (the model copy was unusable): ground only. */
    val groundOnly = AtomicInteger()
    val failures = AtomicInteger()
    /** Native readback of the last patch made: model entities under its root, and ring nodes kept. */
    @Volatile var lastModels = 0
    @Volatile var lastRings = 0
    /** The last patch made has exactly one collider and one interactable, both on its root. */
    @Volatile var lastInputOnRootOnly = false
    /** The last ground made: smallest and largest distance of its rim from its centre, in metres, and its rim points. */
    @Volatile var lastRimMin = Float.NaN
    @Volatile var lastRimMax = Float.NaN
    val rims = java.util.concurrent.ConcurrentHashMap<String, List<Float>>()
    /** Flower Patch look (evening round): the last patch's colour set, flowers and fireflies; per patch ID its colour set. */
    @Volatile var lastVariant = -1
    @Volatile var lastFlowers = 0
    /** Round 8: how many of the kit's flower models stand in the last patch (0: the flowers built from simple shapes). */
    @Volatile var lastKitFlowers = 0
    /** Round 8: the kit's flower models that are loaded for this garden (file names). */
    @Volatile var kitFlowerFiles: Set<String> = emptySet()
    @Volatile var lastFireflies = 0
    val variants = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Patches without flowers (their meshes could not be made): grass only. */
    val flowerFailures = AtomicInteger()
    /** Firefly tweens that exist now (0 when no patch is shown), sets of them started, and whether a firefly was seen to move. */
    val sparkAnimations = AtomicInteger()
    val sparkStarts = AtomicInteger()
    @Volatile var sparkMoved: Boolean? = null
}

/**
 * What a garden scene needs to make Grass Patches at once, on the Main thread: one reference to the shared
 * ground texture and the pristine tufts template (process-level, never parented; see [CoreModelTemplates]).
 *
 * Ownership: each patch owns its root, its ground mesh and material, and its own copy of the tufts. Nothing is
 * shared between patches except the texture, which no entity owns. The scene releases the kit after it has
 * destroyed every patch.
 */
internal class GrassPatchKit private constructor(private val ground: MeadowAssets.Ground, private val template: Entity,
    /** Round 8: the pristine flower models (file name to template); empty when they could not be loaded. */
    private val flowerTemplates: Map<String, Pair<com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition, Entity>> = emptyMap()) {
    private var released = false
    /** The fireflies' native tweens, per patch root: started a moment after the patch is in the scene, closed with the patch. */
    private class Sparks(val movers: List<Entity>, val dots: List<Entity>, val plan: List<com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Firefly>) {
        var job: kotlinx.coroutines.Job? = null
        val controllers = mutableListOf<AnimationPlaybackController>(); val resources = mutableListOf<AnimationResource>()
    }
    private val sparks = HashMap<Entity, Sparks>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)

    private fun closeSparks(root: Entity) {
        val s = sparks.remove(root) ?: return
        s.job?.cancel()
        for (c in s.controllers) try { c.stop() } catch (_: Exception) {}
        for (r in s.resources) try { r.close() } catch (_: Exception) {}
        GrassPatchDiagnostics.sparkAnimations.addAndGet(-s.resources.size)
        s.controllers.clear(); s.resources.clear()
    }

    private fun tint(c: com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan.Tint, opacity: Float = 1f) =
        if (opacity >= 1f) UnlitMaterial.create().apply { setBaseColor(Color4(c.r, c.g, c.b, 1f)); setCullingMode(MaterialCullingMode.NONE) }
        else UnlitMaterial.create(BlendingMode.TRANSPARENT).apply { setBaseColor(Color4(c.r, c.g, c.b, 1f)); setCullingMode(MaterialCullingMode.NONE); setDepthTest(true); setDepthWrite(false); setOpacity(opacity) }

    private fun solid(name: String, positions: List<Vector3>, indices: List<Int>, material: UnlitMaterial): ModelEntity {
        val lo = Vector3(positions.minOf { it.x }, positions.minOf { it.y }, positions.minOf { it.z }); val hi = Vector3(positions.maxOf { it.x }, positions.maxOf { it.y }, positions.maxOf { it.z })
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, List(positions.size) { Vector2(0.5f, 0.5f) })
        val mesh = try { MeshResource.createWithMeshModel(model, BoundingBox((lo + hi) * 0.5f, (hi - lo) * 0.5f + Vector3(0.001f, 0.001f, 0.001f)), name) } catch (e: Throwable) { material.close(); throw e }
        return try { ModelEntity(mesh, material).apply { setName(name) } } catch (e: Throwable) { material.close(); mesh.close(); throw e }
    }

    /**
     * The flowers of one patch, as four meshes under one holder (stems, the two petal colours, the hearts), and its
     * fireflies. [bottom] is the surface's height under the root. Visual only: no collider, no interactable.
     */
    /** Round 8: the kit's flowers of this patch under [holder]. @return how many stand (0: none of the models is loaded). Throws when one cannot be made. */
    private fun kitFlowers(id: String, holder: Entity): Int {
        val plan = com.ivory.magicgardenspatial.domain.decor.KitFlowers.stands(id)
        if (plan.isEmpty() || plan.any { it.file !in flowerTemplates }) return 0
        for ((i, stand) in plan.withIndex()) {
            val (asset, template) = flowerTemplates.getValue(stand.file)
            val copy = checkNotNull(CoreModelTemplates.copy(asset, template)) { "clone of ${stand.file}" }
            val at = Entity().apply { setName("FlowerPatchKit_$i") }
            try {
                val nodes = mutableListOf<Entity>()
                fun walk(e: Entity) { nodes += e; e.getChildren().forEach(::walk) }
                walk(copy)
                // Imported nodes stay visual: only the patch's root takes a ray.
                for (e in nodes) {
                    if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
                    if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
                }
                CutoutMaterials.apply(copy, stand.file)
                val b = copy.getVisualBounds(null, true, true)
                val tall = b.max.y - b.min.y
                check(!b.isEmpty() && tall.isFinite() && tall > 1e-4f) { "bounds of ${stand.file}" }
                val k = stand.height / tall
                // The model's foot (the middle of its base) on the stand's point; turned about the vertical there.
                copy.transform().setPosition(Vector3(-(b.min.x + b.max.x) / 2, -b.min.y, -(b.min.z + b.max.z) / 2))
                at.transform().setPosition(Vector3(stand.x, 0f, stand.z)).setScaleVector(Vector3(k, k, k))
                    .setQuaternion(com.pico.spatial.core.math.Quat(0f, kotlin.math.sin(stand.yaw / 2f), 0f, kotlin.math.cos(stand.yaw / 2f)))
                at.addChild(copy); holder.addChild(at)
            } catch (e: Exception) { runCatching { copy.destroy() }; runCatching { at.destroy() }; throw e }
        }
        return plan.size
    }

    private fun flowers(id: String, body: Entity, bottom: Float): Sparks {
        val plan = com.ivory.magicgardenspatial.domain.decor.FlowerPatchPlan
        val palette = plan.palette(id); val all = plan.flowers(id)
        val holder = Entity().apply { setName("FlowerPatchFlowers"); transform().setPosition(Vector3(0f, bottom, 0f)) }
        body.addChild(holder)
        val tag = id.take(8)
        // Round 8: the kit's flower models when they are loaded; otherwise the flowers built from simple shapes.
        val stands = try { kitFlowers(id, holder) } catch (e: Exception) {
            Log.w(TAG, "FLOWER_PATCH_KIT_FAILED id=$id", e)
            holder.getChildren().filter { it.getName().startsWith("FlowerPatchKit") }.forEach { runCatching { holder.removeChild(it); it.destroy() } }
            0
        }
        GrassPatchDiagnostics.lastKitFlowers = stands
        if (stands == 0) {
        // Stems: a thin three-sided column from the ground to the head.
        val sp = ArrayList<Vector3>(); val si = ArrayList<Int>()
        for (f in all) {
            val at = sp.size; val w = 0.0035f
            for (k in 0 until 3) { val a = 2 * Math.PI * k / 3; val x = (w * Math.cos(a)).toFloat(); val z = (w * Math.sin(a)).toFloat()
                sp.add(Vector3(f.x + x, 0f, f.z + z)); sp.add(Vector3(f.headX + x * 0.7f, f.height, f.headZ + z * 0.7f)) }
            for (k in 0 until 3) { val a = at + 2 * k; val b = at + 2 * ((k + 1) % 3); si.addAll(listOf(a, b, a + 1, b, b + 1, a + 1)) }
        }
        holder.addChild(solid("FlowerPatchStems_$tag", sp, si, tint(plan.stem)))
        // Petals: each a small kite that rises a little toward its tip, round the head. Two colours, two meshes.
        for (second in listOf(false, true)) {
            val pp = ArrayList<Vector3>(); val pi = ArrayList<Int>()
            for (f in all.filter { it.second == second }) for (k in 0 until f.petals) {
                val a = f.turn + 2 * Math.PI.toFloat() * k / f.petals; val dx = kotlin.math.cos(a); val dz = kotlin.math.sin(a)
                val r = f.head; val w = r * 0.42f; val at = pp.size
                pp.add(Vector3(f.headX, f.height, f.headZ))
                pp.add(Vector3(f.headX + dx * r * 0.55f - dz * w, f.height + r * 0.22f, f.headZ + dz * r * 0.55f + dx * w))
                pp.add(Vector3(f.headX + dx * r, f.height + r * 0.34f, f.headZ + dz * r))
                pp.add(Vector3(f.headX + dx * r * 0.55f + dz * w, f.height + r * 0.22f, f.headZ + dz * r * 0.55f - dx * w))
                pi.addAll(listOf(at, at + 1, at + 2, at, at + 2, at + 3))
            }
            if (pp.isNotEmpty()) holder.addChild(solid("FlowerPatchPetals${if (second) "B" else "A"}_$tag", pp, pi, tint(if (second) palette.second else palette.petal)))
        }
        // Hearts: a small four-sided point in the middle of each head.
        val hp = ArrayList<Vector3>(); val hi = ArrayList<Int>()
        for (f in all) {
            val at = hp.size; val r = f.head * 0.30f; val y = f.height + 0.002f
            hp.add(Vector3(f.headX, y + r * 0.9f, f.headZ))
            for (k in 0 until 4) { val a = Math.PI / 2 * k; hp.add(Vector3(f.headX + (r * Math.cos(a)).toFloat(), y, f.headZ + (r * Math.sin(a)).toFloat())) }
            for (k in 0 until 4) hi.addAll(listOf(at, at + 1 + (k + 1) % 4, at + 1 + k))
        }
        holder.addChild(solid("FlowerPatchHearts_$tag", hp, hi, tint(palette.heart)))
        }
        // Fireflies: a small golden point with a faint halo, each on its own mover. Their tweens start later ([startSparks]).
        val flies = plan.fireflies(id); val movers = ArrayList<Entity>(); val dots = ArrayList<Entity>()
        fun gem(name: String, r: Float, opacity: Float): ModelEntity {
            val p = listOf(Vector3(0f, r, 0f), Vector3(r, 0f, 0f), Vector3(0f, 0f, r), Vector3(-r, 0f, 0f), Vector3(0f, 0f, -r), Vector3(0f, -r, 0f))
            return solid(name, p, listOf(0, 2, 1, 0, 3, 2, 0, 4, 3, 0, 1, 4, 5, 1, 2, 5, 2, 3, 5, 3, 4, 5, 4, 1), tint(plan.glow, opacity))
        }
        for ((i, fly) in flies.withIndex()) {
            val mover = Entity().apply { setName("FlowerPatchFirefly_$i"); transform().setPosition(Vector3(fly.fromX, fly.fromY, fly.fromZ)) }
            val dot = Entity().apply { setName("FlowerPatchFireflyDot_$i") }
            dot.addChild(gem("FlowerPatchFireflyCore_${tag}_$i", 0.0045f, 0.95f)); dot.addChild(gem("FlowerPatchFireflyHalo_${tag}_$i", 0.012f, 0.22f))
            mover.addChild(dot); holder.addChild(mover); movers.add(mover); dots.add(dot)
        }
        GrassPatchDiagnostics.lastVariant = plan.variant(id); GrassPatchDiagnostics.lastFlowers = if (stands > 0) stands else all.size; GrassPatchDiagnostics.lastFireflies = flies.size
        GrassPatchDiagnostics.variants[id] = plan.variant(id)
        return Sparks(movers, dots, flies)
    }

    /** Native tweens only: a slow drift there and back, and a slow pulse. Started once the patch has been in the scene for a moment. */
    private fun startSparks(root: Entity, s: Sparks) {
        s.job = scope.launch {
            kotlinx.coroutines.delay(SPARK_SETTLE_MS)
            if (released || sparks[root] !== s) return@launch
            try {
                fun play(e: Entity, r: AnimationResource) { s.resources += r; GrassPatchDiagnostics.sparkAnimations.incrementAndGet(); s.controllers += e.playAnimation(r, AnimationPlayConfig(0f, com.pico.spatial.core.ecs.animation.AnimationTransitionMode.DEFAULT, 0, 1f)) }
                for ((i, fly) in s.plan.withIndex()) {
                    play(s.movers[i], AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "FlowerPatchFireflyDrift_$i", bindTarget = AnimationBindTarget.bindPosition(),
                        from = Vector3(fly.fromX, fly.fromY, fly.fromZ), to = Vector3(fly.toX, fly.toY, fly.toZ), duration = fly.seconds, delay = fly.delay,
                        repeatMode = com.pico.spatial.core.ecs.animation.RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT)))
                    play(s.dots[i], AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "FlowerPatchFireflyPulse_$i", bindTarget = AnimationBindTarget.bindScale(),
                        from = Vector3(0.55f, 0.55f, 0.55f), to = Vector3(1f, 1f, 1f), duration = 1.3f + 0.3f * i, delay = fly.delay,
                        repeatMode = com.pico.spatial.core.ecs.animation.RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT)))
                }
                GrassPatchDiagnostics.sparkStarts.incrementAndGet()
                // Native readback, once: the first firefly has left its starting point.
                val first = s.plan.first(); kotlinx.coroutines.delay(((first.delay + 1.5f) * 1000).toLong())
                if (sparks[root] === s) s.movers.first().transform().position.let { p ->
                    GrassPatchDiagnostics.sparkMoved = abs(p.x - first.fromX) + abs(p.y - first.fromY) + abs(p.z - first.fromZ) > 1e-4f }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { GrassPatchDiagnostics.failures.incrementAndGet(); Log.w(TAG, "FLOWER_PATCH_SPARKS_FAILED", e) }
        }
    }

    /** Main thread. Throws when the patch cannot be made; nothing is left behind then. */
    fun create(id: String, transform: PotTransform): DecorInstance {
        check(!released && !ground.closed) { "Grass kit released" }
        val t = GrassPatchTuning
        val d = GrassPatchDiagnostics
        val root = Entity().apply { setName("GrassPatch_${id.replace('-', '_')}") }
        try {
            val height = t.HEIGHT
            val width = t.WIDTH
            val bottom = -height / 2
            val body = root
            body.addChild(groundMesh(id, t.GROUND_SIZE_M).apply { transform().setPosition(Vector3(0f, bottom + t.lift(id), 0f)) })
            var rings = 0
            val copy = CoreModelTemplates.copy(SpatialAssetCatalog.MeadowTufts, template)
            if (copy != null) {
                val all = mutableListOf<Entity>()
                fun walk(e: Entity) { all += e; e.getChildren().forEach(::walk) }
                walk(copy)
                val first = all.firstOrNull { it.getName() == "Ring_0" }
                if (first == null) copy.destroy()
                else {
                    // Only the first ring belongs to a patch. The others are nodes of this copy alone: removing
                    // them leaves the template and every other patch as they are.
                    for (e in all) if (e !== first && e.getName().startsWith("Ring_")) { e.getParent()?.removeChild(e); e.destroy() }
                    val kept = mutableListOf<Entity>()
                    fun keep(e: Entity) { kept += e; e.getChildren().forEach(::keep) }
                    keep(copy)
                    // Imported nodes stay visual: only the root takes a ray.
                    for (e in kept) {
                        if (e.components[CollisionComponent::class.java] != null) e.components.remove(CollisionComponent::class.java)
                        if (e.components[InteractableComponent::class.java] != null) e.components.remove(InteractableComponent::class.java)
                    }
                    val holder = Entity().apply { setName("GrassPatchTufts") }
                    body.addChild(holder)
                    holder.transform().setPosition(Vector3(0f, bottom, 0f))
                        .setScaleVector(Vector3(t.TUFTS_SPREAD, t.TUFTS_HEIGHT, t.TUFTS_SPREAD))
                    holder.addChild(copy)
                    rings = 1
                }
            }
            if (rings == 0) { d.groundOnly.incrementAndGet(); Log.w(TAG, "GRASS_PATCH_GROUND_ONLY id=$id") }
            // Evening round: the flowers and fireflies that make this a Flower Patch. A failure leaves the grass.
            val made = try { flowers(id, body, bottom) } catch (e: Exception) {
                d.flowerFailures.incrementAndGet(); Log.w(TAG, "FLOWER_PATCH_FLOWERS_FAILED id=$id", e)
                body.getChildren().firstOrNull { it.getName() == "FlowerPatchFlowers" }?.let { runCatching { body.removeChild(it); it.destroy() } }
                null
            }
            root.components.set(InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(root)
            root.components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(Vector3(width, height, width))),
                physicsMaterial = PhysicsMaterialResource()))
            root.applyTransform(transform)
            val nodes = mutableListOf<Entity>()
            fun list(e: Entity) { nodes += e; e.getChildren().forEach(::list) }
            list(root)
            d.lastModels = nodes.count { it.components[ModelComponent::class.java] != null }
            d.lastRings = rings
            d.lastInputOnRootOnly = nodes.all { e ->
                val collider = e.components[CollisionComponent::class.java] != null
                val interactable = e.components[InteractableComponent::class.java] != null
                if (e === root) collider && interactable else !collider && !interactable
            }
            d.created.incrementAndGet()
            if (made != null) { sparks[root] = made; startSparks(root, made) }
            return DecorInstance(id, root, SpatialObjectType.GRASS_PATCH) { closeSparks(root) }
        } catch (e: Exception) { d.failures.incrementAndGet(); closeSparks(root); root.destroy(); throw e }
    }

    /** Main thread, after the scene has destroyed its patches. */
    fun release() {
        if (released) return
        released = true
        sparks.keys.toList().forEach(::closeSparks); scope.cancel()
        MeadowAssets.release(ground)
        GrassPatchDiagnostics.kitsReleased.incrementAndGet()
    }

    /**
     * The painted grass in the surface plane, [size] across where the picture's corners would be. Not a square
     * and not a circle: the mesh follows this patch's own outline ([GrassOutline], from its ID), stretched so that
     * the picture's soft faded edge lies on that outline. Own mesh and own material; the texture is the shared one.
     */
    private fun groundMesh(id: String, size: Float, outline: FloatArray? = null): ModelEntity {
        val h = size / 2
        val rim = outline ?: com.ivory.magicgardenspatial.domain.decor.GrassOutline.radii(id)
        val n = rim.size
        val positions = arrayListOf(Vector3(0f, 0f, 0f)); val uvs = arrayListOf(Vector2(0.5f, 0.5f))
        // Two rings: half way and the rim. The picture's half-size is on the rim, wherever the rim is.
        for (f in listOf(0.5f, 1f)) for (k in 0 until n) {
            val a = 2 * Math.PI * k / n; val x = Math.cos(a).toFloat(); val z = Math.sin(a).toFloat()
            positions.add(Vector3(x * h * rim[k] * f, 0f, z * h * rim[k] * f)); uvs.add(Vector2(0.5f + 0.5f * f * x, 0.5f + 0.5f * f * z))
        }
        val indices = ArrayList<Int>()
        for (k in 0 until n) {
            val next = (k + 1) % n
            indices.addAll(listOf(0, 1 + next, 1 + k))
            val a = 1 + k; val b = 1 + next; val c = 1 + n + k; val e = 1 + n + next
            indices.addAll(listOf(a, b, e, a, e, c))
        }
        val model = MeshModel(positions, indices, List(positions.size) { Vector3(0f, 1f, 0f) }, List(positions.size) { Vector4(1f, 0f, 0f, 1f) }, uvs)
        val name = "GrassPatchGround_${id.take(8)}"
        val reach = h * rim.max()   // this patch's own furthest rim point, not the largest any patch may have
        val mesh = MeshResource.createWithMeshModel(model, BoundingBox(Vector3(0f, 0f, 0f), Vector3(reach, 0.002f, reach)), name)
        // Where the paint has half faded (what a player sees as the edge), per rim point.
        val seen = rim.map { it * h * GrassPatchTuning.TEXTURE_EDGE_FRACTION }
        GrassPatchDiagnostics.lastRimMin = seen.min(); GrassPatchDiagnostics.lastRimMax = seen.max(); GrassPatchDiagnostics.rims[id] = seen
        val material = try {
            UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                val b = GrassPatchTuning.GROUND_BRIGHTNESS
                setBaseColorTexture(ground.texture); setBaseColor(Color4(b, b, b, 1f)); setCullingMode(MaterialCullingMode.NONE)
                setDepthTest(true); setDepthWrite(false); setOpacity(1f)
            }
        } catch (e: Throwable) { mesh.close(); throw e }
        val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); mesh.close(); throw e }
        entity.setName(name)
        return entity
    }

    companion object {
        /** New entities are part of the scene for this long before a tween is started on them. */
        const val SPARK_SETTLE_MS = 400L
        /**
         * Loads what patches need. Never throws except for cancellation: on a failure it returns null, the garden
         * shows no grass and the Inventory slot cannot place (the records stay saved).
         */
        /** The kit's flower models as pristine templates (process-level; the Magic Meadow uses them too). Throws when one is missing. */
        suspend fun kitFlowerTemplates(context: Context, loader: AssetModelLoader): Map<String, Pair<com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition, Entity>> {
            val kit = com.ivory.magicgardenspatial.domain.decor.KitFlowers
            val packaged = com.ivory.magicgardenspatial.domain.ivy.CourtyardModels.manifest(context.assets.open(kit.MANIFEST).bufferedReader().use { it.readText() })
            return kit.files.associateWith { file ->
                val p = checkNotNull(packaged[file]) { "$file is not packaged" }
                val asset = com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition("naturekit_" + file.substringBeforeLast('.'), "${kit.FOLDER}/$file", p.sha256, p.bytes, 1f, 1f)
                asset to CoreModelTemplates.template(loader, asset)
            }
        }
        suspend fun load(context: Context, loader: AssetModelLoader): GrassPatchKit? {
            var ground: MeadowAssets.Ground? = null
            return try {
                ground = MeadowAssets.acquire(context)
                currentCoroutineContext().ensureActive()
                val template = CoreModelTemplates.template(loader, SpatialAssetCatalog.MeadowTufts)
                currentCoroutineContext().ensureActive()
                // Round 8: the kit's flower models. All or none; without them the flowers are built from simple shapes.
                val flowers = try { kitFlowerTemplates(context, loader) } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    Log.w(TAG, "FLOWER_KIT_UNAVAILABLE usingBuiltFlowers=true", e); emptyMap<String, Pair<com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition, Entity>>()
                }
                currentCoroutineContext().ensureActive()
                GrassPatchDiagnostics.kitFlowerFiles = flowers.keys.toSet()
                GrassPatchDiagnostics.kits.incrementAndGet()
                Log.i(TAG, "GRASS_KIT_READY textureRefs=${MeadowAssets.references} kitFlowers=${flowers.keys.sorted()}")
                GrassPatchKit(ground, template, flowers)
            } catch (e: Throwable) {
                ground?.let(MeadowAssets::release)
                if (e is CancellationException) throw e
                GrassPatchDiagnostics.failures.incrementAndGet()
                Log.w(TAG, "GRASS_KIT_FAILED", e)
                null
            }
        }
    }
}
