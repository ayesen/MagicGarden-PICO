package com.ivory.magicgardenspatial.content

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.withFrameNanos
import com.ivory.magicgardenspatial.content.assets.MagicTreeInstance
import com.ivory.magicgardenspatial.content.assets.RuneVfxTemplates
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.platform.StartupTrace
import com.ivory.magicgardenspatial.ui.magictree.MagicTreePresentation
import com.ivory.magicgardenspatial.ui.magictree.RuneFrame
import com.ivory.magicgardenspatial.ui.magictree.RuneRgba
import com.ivory.magicgardenspatial.ui.magictree.RuneRingGeometry
import com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations
import com.ivory.magicgardenspatial.ui.magictree.RuneSeedGeometry
import com.ivory.magicgardenspatial.ui.magictree.RuneSeedMotion
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxPlanner
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxPreview
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxStyle
import com.ivory.magicgardenspatial.ui.magictree.RuneVisualKind
import com.ivory.magicgardenspatial.ui.magictree.RuneVisualTarget
import com.ivory.magicgardenspatial.ui.magictree.approxEquals
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.DrawOrderGroup
import com.pico.spatial.core.ecs.DrawOrderGroupComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.animation.AnimationBindTarget
import com.pico.spatial.core.ecs.animation.AnimationPlayConfig
import com.pico.spatial.core.ecs.animation.AnimationPlaybackController
import com.pico.spatial.core.ecs.animation.AnimationTransitionMode
import com.pico.spatial.core.ecs.animation.EaseType
import com.pico.spatial.core.ecs.animation.MaterialTarget
import com.pico.spatial.core.ecs.animation.RepeatMode
import com.pico.spatial.core.ecs.animation.TweenAnimation
import com.pico.spatial.core.ecs.resource.AnimationResource
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Vector4
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private const val TAG = "MagicGardenRuneVfx"

/** Instrumentation-facing counters; Main-confined except the atomics. */
internal object RuneVfxDiagnostics {
    val live = AtomicInteger()
    val created = AtomicInteger()
    val closed = AtomicInteger()
    val failures = AtomicInteger()
    /** Mesh replacements and material/transform writes; idle must not increase these. */
    val writes = AtomicInteger()
    val rigs = mutableMapOf<String, WeakReference<MagicTreeRuneVfx>>()
    @Volatile var lastFrame: RuneFrame? = null
    /** Per-space last applied frame and count of applied frames carrying a seed (Phase D). */
    val lastFrames = java.util.concurrent.ConcurrentHashMap<String, RuneFrame>()
    val seedFrames = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
    /** Per-space count of claim celebrations started as native timelines. */
    val celebrations = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
    /** Per-space count of celebrations confirmed visible by native readback, and the last latency record. */
    val seedVisible = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
    val lastSeedLatency = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Per-space count of Ready hovers started (bind, space switch, restart, reaching Ready). */
    val hoverStarts = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
}

/**
 * Per-tree rune ring rig (Phase C). Layers live under a VFX root parented to the app-owned
 * `MagicTreeAnchor_Rune_Ring_Center` frame (+Z standoff). Every ModelEntity owns its own material
 * and mesh; textures come from [RuneVfxTemplates] and are never closed here. No VFX entity has a
 * collider or interactable, and nothing is under the tree's visual, so bounds/hit targets are unchanged.
 */
internal class MagicTreeRuneVfx private constructor(val space: String, val root: Entity, private val layers: Map<String, Layer>,
    private val pooledMeshes: List<MeshResource>?, private val seedRise: Entity, private val seedBob: Entity,
    private val seedEmerge: Entity, private val seedScale: Entity) {
    class Layer(val entity: ModelEntity, val material: UnlitMaterial, val mesh: MeshResource)

    /** One runtime tween (breathing loop or a one-shot timeline) and every resource it was built from. */
    private class Tween(val range: Pair<Float, Float>?, val controller: AnimationPlaybackController, val resources: List<AnimationResource>)

    private var closed = false
    private var lastLit: RuneRingGeometry.LitRange? = null
    private var lastPulse: Double? = null
    private val tints = mutableMapOf<String, Pair<RuneRgba, Float>>()
    private var lastSpark: Triple<Double?, Float, Float>? = null
    private val tweens = mutableMapOf<String, Tween>()
    /** Keys whose opacity/transform a one-shot native timeline owns until the given uptime ms. */
    private val owned = mutableMapOf<String, Long>()
    private var lastRelease: Long? = null
    /** Orb at its resting (invisible) values; false after a hover or celebration wrote them. */
    private var seedIdle = false
    /**
     * Orb state (2026-11-15 hover redesign). Idle: invisible at rest. Hover: Ready, floating in the hollow
     * (bob + glow loops in phase with the halo breath). Releasing: a hover ending without a celebration fades
     * out. Celebrating: the claim timeline. Every state keeps the orb entities enabled (tweens never dropped).
     */
    private enum class Orb { Idle, Hover, Releasing, Celebrating }
    private var orb = Orb.Idle
    /** When Ready dropped while hovering; the hover waits [RuneSeedMotion.HOVER_GRACE_MS] for a Granted event. */
    private var hoverLostAt: Long? = null
    /** Incremented whenever the halo breath tween (re)starts; the hover loops restart with it to stay in phase. */
    private var haloStamp = 0
    private var hoverStamp = -1
    /** Whether the orb was hovering when [armSeed] ran (the celebration then starts from the hover pose). */
    var armedFromHover = false; private set
    /** Halo kept enabled between [armSeed] and [playCelebration] so the flash never targets a disabled entity. */
    private var haloArmed = false
    private var visible = false
    val layerNames get() = layers.keys
    val isClosed get() = closed
    val usesPooledMeshes get() = pooledMeshes != null
    /** Diagnostics: running breathing-tween ranges by layer. */
    val tweenRanges: Map<String, Pair<Float, Float>> get() = tweens.filterValues { it.range != null }.mapValues { it.value.range!! }
    /** Diagnostics: keys currently owned by a one-shot timeline. */
    val timelineKeys: Set<String> get() = owned.keys.toSet()
    /** The driver keeps ticking until native one-shot timelines and the hover grace are finished. */
    val timelineUntil: Long get() = maxOf(owned.values.maxOrNull() ?: 0L, hoverLostAt?.let { it + RuneSeedMotion.HOVER_GRACE_MS + 1 } ?: 0L)
    /** Diagnostics: orb state name, and whether the hover loops started in the same slice as the halo breath. */
    val orbMode: String get() = orb.name
    val hoverSynced: Boolean get() = orb == Orb.Hover && "SeedBob" in tweens && hoverStamp == haloStamp

    fun entity(name: String) = layers[name]?.entity
    /** Diagnostics (tests): a layer's material and the seed pivots, for native readback only. */
    internal fun material(name: String) = layers[name]?.material
    internal val seedPivots get() = seedRise to seedEmerge
    internal val seedBobber get() = seedBob
    internal val seedScaler get() = seedScale
    /** Uptime when the rig last became visible (its entities enabled); readiness needs a settled frame. */
    private var visibleSinceMs = 0L

    /** Writes only values that changed since the previous frame. */
    fun apply(frame: RuneFrame) {
        if (closed) return
        RuneVfxDiagnostics.lastFrame = frame
        RuneVfxDiagnostics.lastFrames[space] = frame
        if (frame.seed != null) RuneVfxDiagnostics.seedFrames.getOrPut(space) { AtomicInteger() }.incrementAndGet()
        val now = SystemClock.uptimeMillis()
        expireTimelines(now)
        tint("Base", frame.baseTint, frame.baseOpacity)
        val lit = frame.lit
        if (lit != lastLit) {
            if (lit != null) {
                val band = RuneRingGeometry.lit(lit)
                replace("Lit", band); replace("Overlay", band)
            }
            lastLit = lit
        }
        // One-shot timelines start once per planner start value, before any static write this frame.
        if (visible && frame.releaseStartMs != null && frame.releaseStartMs != lastRelease) { lastRelease = frame.releaseStartMs; startRelease(frame, now) }
        // The claim celebration is started by the driver ([armSeed] -> one frame -> [playCelebration]).
        show("Lit", lit != null)
        tint("Lit", frame.litTint, frame.litOpacity)
        show("Overlay", (lit != null && frame.overlayOpacity > 0f) || "Overlay" in owned)
        opacity("Overlay", RuneVfxStyle.Glow, frame.overlayOpacity,
            if (frame.shimmer && frame.overlayBreath > 0f) (frame.overlayOpacity - frame.overlayBreath).coerceAtLeast(0f) to frame.overlayOpacity + frame.overlayBreath else null)
        // Ready hover: entering it restarts the halo breath so the hover loops start in the same native slice.
        val wantHover = visible && frame.seedHover
        if (wantHover) hoverLostAt = null
        val enterHover = wantHover && orb == Orb.Idle
        if (enterHover && "Halo" !in owned && tweens["Halo"] != null) stopTween("Halo")
        // Soft halo: Ready breathing (tween) or static; the claim flash / release fade is a native timeline.
        show("Halo", frame.haloOpacity > 0.001f || frame.haloBreath > 0f || "Halo" in owned || haloArmed)
        opacity("Halo", RuneVfxStyle.Glow, frame.haloOpacity,
            if (frame.haloBreath > 0f) (frame.haloOpacity - frame.haloBreath).coerceAtLeast(0f) to frame.haloOpacity + frame.haloBreath else null)
        when {
            enterHover -> startHover(now)
            orb == Orb.Hover && !wantHover -> {
                // A claim drops Ready just before its Granted event: keep the hover briefly so the celebration starts from it.
                val lost = hoverLostAt ?: now.also { hoverLostAt = it }
                if (now - lost >= RuneSeedMotion.HOVER_GRACE_MS) releaseHover(now, "grace")
            }
            orb == Orb.Hover && hoverStamp != haloStamp -> startHoverLoops() // Halo breath restarted (DEV tuning).
        }
        if (orb == Orb.Hover) tint("SeedCore", RuneVfxStyle.SeedCore, 1f)
        // QA fix: the SDK drops playAnimation on a disabled entity (Phase D A/B spike), so the orb layers stay
        // enabled while the rig is visible and rest invisible (opacity 0, scale 0.001) when not shown.
        if (orb == Orb.Idle) idleSeed()
        show("SeedCore", true); show("SeedGlow", true)
        if (frame.pulseDeg != lastPulse && frame.pulseDeg != null) replace("Pulse", RuneRingGeometry.pulseWindow(frame.pulseDeg))
        lastPulse = frame.pulseDeg ?: lastPulse
        show("Pulse", frame.pulseDeg != null && frame.pulseOpacity > 0.01f)
        if (frame.pulseDeg != null) tint("Pulse", RuneVfxStyle.Lit, frame.pulseOpacity)
        val spark = Triple(frame.sparkDeg, frame.sparkOpacity, frame.sparkScale)
        if (spark != lastSpark) {
            frame.sparkDeg?.let { deg ->
                val (x, y) = RuneRingGeometry.sparkCenter(deg)
                val e = checkNotNull(layers["Spark"]).entity
                e.transform().setPosition(Vector3(x, y, Z_SPARK)).setScaleVector(Vector3(frame.sparkScale, frame.sparkScale, 1f))
                RuneVfxDiagnostics.writes.incrementAndGet()
                tint("Spark", RuneVfxStyle.Spark, frame.sparkOpacity)
            }
            lastSpark = spark
        }
        show("Spark", frame.sparkDeg != null)
    }

    /** Hidden: disable the subtree and stop runtime tweens. Shown again only after a snapped frame. */
    fun setVisible(value: Boolean) {
        if (closed || visible == value) return
        visible = value
        if (value) visibleSinceMs = SystemClock.uptimeMillis()
        if (!value) {
            if (orb == Orb.Hover) StartupTrace.mark("RUNE_VFX_SEED_HOVER", "space=$space state=stop reason=hidden")
            stopTweens(); owned.clear(); haloArmed = false; seedIdle = false; orb = Orb.Idle; hoverLostAt = null; armedFromHover = false
        }
        root.enabled = value
        RuneVfxDiagnostics.writes.incrementAndGet()
    }

    /** Teardown order (§5.3): stop tweens → disable → destroy subtree. Templates survive. */
    fun close() {
        if (closed) return
        closed = true
        try { stopTweens(); owned.clear() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TWEEN_STOP_FAILED", e) }
        try { root.enabled = false; root.getParent()?.removeChild(root); root.destroy() }
        catch (e: Exception) { Log.w(TAG, "RUNE_VFX_DESTROY_FAILED space=$space", e) }
        // Borrowed global meshes survive their entities; hand them back (or close) explicitly.
        pooledMeshes?.let(RuneMeshPool::give)
        RuneVfxDiagnostics.live.decrementAndGet(); RuneVfxDiagnostics.closed.incrementAndGet()
        Log.i(TAG, "RUNE_VFX_DETACHED space=$space live=${RuneVfxDiagnostics.live.get()}")
    }

    /**
     * Static opacity when [range] is null; otherwise a REVERSE tween over [range] (restarted only when the
     * range changes, e.g. DEV halo tuning). Tweens start only while visible; hiding stops them all.
     * A layer owned by a one-shot timeline is left alone until the timeline expires.
     */
    private fun opacity(name: String, color: RuneRgba, static: Float, range: Pair<Float, Float>?) {
        if (name in owned) return
        val running = tweens[name]
        if (range == null) { if (running != null) stopTween(name); tint(name, color, static); return }
        val r = running?.range
        if (r != null && r.first.near(range.first) && r.second.near(range.second)) return
        if (running != null) stopTween(name)
        if (!visible) { tint(name, color, static); return }
        val layer = checkNotNull(layers[name])
        try {
            layer.material.setBaseColor(color.color(1f))
            val resource = AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "Rune${name}Breath_$space",
                bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = range.first, to = range.second,
                duration = RuneVfxStyle.ShimmerHalfPeriodSec, repeatMode = RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT))
            val controller = try { layer.entity.playAnimation(resource, PLAY) } catch (e: Throwable) { resource.close(); throw e }
            tweens[name] = Tween(range, controller, listOf(resource))
            tints.remove(name)
            if (name == "Halo") haloStamp++
            RuneVfxDiagnostics.writes.incrementAndGet()
        } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TWEEN_FAILED space=$space layer=$name", e); tint(name, color, static) }
    }

    /** Builds one-shot tween resources; every created resource is tracked so it is closed with the tween. */
    private class Timeline(val label: String) {
        val made = mutableListOf<AnimationResource>()
        private fun add(r: AnimationResource) = r.also { made += it }
        fun opacity(from: Float, to: Float, seconds: Float, delay: Float = 0f, ease: EaseType = EaseType.LINEAR) =
            add(AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "${label}_o${made.size}",
                bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = from, to = to, duration = seconds, delay = delay, easeType = ease)))
        fun position(from: Vector3, to: Vector3, seconds: Float, delay: Float = 0f, ease: EaseType = EaseType.LINEAR) =
            add(AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "${label}_p${made.size}",
                bindTarget = AnimationBindTarget.bindPosition(), from = from, to = to, duration = seconds, delay = delay, easeType = ease)))
        fun scale(from: Vector3, to: Vector3, seconds: Float, delay: Float = 0f, ease: EaseType = EaseType.LINEAR) =
            add(AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "${label}_s${made.size}",
                bindTarget = AnimationBindTarget.bindScale(), from = from, to = to, duration = seconds, delay = delay, easeType = ease)))
        fun sequence(parts: List<AnimationResource>) = add(AnimationResource.sequence(parts))
        fun group(parts: List<AnimationResource>) = add(AnimationResource.group(parts))
    }

    /** Plays [resource] on [entity] as the one-shot owner of [key] for [ms]; closes everything on failure. */
    private fun playOnce(key: String, entity: Entity, timeline: Timeline, resource: AnimationResource, now: Long, ms: Long) {
        stopTween(key)
        try {
            val controller = entity.playAnimation(resource, PLAY)
            tweens[key] = Tween(null, controller, timeline.made.toList())
            owned[key] = now + ms
            tints.remove(key)
            RuneVfxDiagnostics.writes.incrementAndGet()
        } catch (e: Throwable) { timeline.made.forEach { runCatching { it.close() } }; throw e }
    }

    private fun fadeLayer(key: String, color: RuneRgba, from: Float, to: Float, ms: Long, now: Long, ease: EaseType) {
        val layer = checkNotNull(layers[key])
        val t = Timeline("Rune${key}Fade_$space")
        layer.material.setBaseColor(color.color(1f)); layer.material.setOpacity(from)
        playOnce(key, layer.entity, t, t.opacity(from, to, ms / 1000f, ease = ease), now, ms)
    }

    /** Ready → lower (a claim): the closed ring, crisp glow and halo fade out on the runtime clock. */
    private fun startRelease(frame: RuneFrame, now: Long) {
        try {
            val ms = RuneVfxPlanner.RELEASE_MS
            fadeLayer("Lit", frame.litTint, 1f, 0f, ms, now, EaseType.EASE_OUT_CUBIC)
            fadeLayer("Overlay", RuneVfxStyle.Glow, RuneVfxStyle.ReadyOverlayOpacity, 0f, ms, now, EaseType.EASE_OUT_CUBIC)
            if ("Halo" !in owned) fadeLayer("Halo", RuneVfxStyle.Glow, frame.haloOpacity.coerceAtLeast(0f), 0f, ms, now, EaseType.EASE_OUT_CUBIC)
            StartupTrace.mark("RUNE_VFX_RELEASE", "space=$space")
        } catch (e: Exception) { RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_TIMELINE_FAILED space=$space release", e) }
    }

    /** Writes the orb's resting values: invisible, at the start pose. Main thread. */
    private fun idleSeed() {
        if (seedIdle) return
        for (key in listOf("SeedCore", "SeedGlow")) {
            val layer = checkNotNull(layers[key])
            layer.material.setOpacity(0f); tints.remove(key)
        }
        seedScale.transform().setScaleVector(Vector3(SEED_REST_SCALE, SEED_REST_SCALE, SEED_REST_SCALE))
        seedEmerge.transform().setPosition(Vector3(0f, 0f, RuneSeedMotion.START_Z_M)); seedRise.transform().setPosition(Vector3.ZERO)
        seedBob.transform().setPosition(Vector3.ZERO)
        seedIdle = true
        RuneVfxDiagnostics.writes.incrementAndGet()
    }

    /** Back to the invisible rest state; stops the hover loops. The next [apply] writes the rest values. */
    private fun enterIdle() {
        for (k in ORB_SHOTS) if (k in owned) { owned.remove(k); stopTween(k) }
        stopTween("SeedBob"); stopTween("SeedGlow")
        orb = Orb.Idle; seedIdle = false; hoverLostAt = null
    }

    /**
     * Ready hover: the orb sits in the hollow centre at full size and fades in, then bobs and pulses in phase
     * with the halo breath (whose tween the caller restarted in this same slice). All on enabled entities.
     */
    private fun startHover(now: Long) {
        try {
            enterIdle(); idleSeed()
            seedEmerge.transform().setPosition(Vector3(0f, 0f, RuneSeedMotion.HOVER_Z_M))
            seedScale.transform().setScaleVector(Vector3(1f, 1f, 1f))
            orb = Orb.Hover; seedIdle = false
            fadeLayer("SeedCore", RuneVfxStyle.SeedCore, 0f, 1f, RuneSeedMotion.HOVER_FADE_IN_MS, now, EaseType.EASE_OUT)
            startHoverLoops()
            RuneVfxDiagnostics.hoverStarts.getOrPut(space) { AtomicInteger() }.incrementAndGet()
            StartupTrace.mark("RUNE_VFX_SEED_HOVER", "space=$space state=start haloStamp=$haloStamp synced=$hoverSynced")
        } catch (e: Exception) {
            RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_TIMELINE_FAILED space=$space hover", e)
            enterIdle()
        }
    }

    /** (Re)starts the bob and glow pulse loops; same half period and ease as the halo breath, started now. */
    private fun startHoverLoops() {
        stopTween("SeedBob"); if ("SeedGlow" !in owned) stopTween("SeedGlow")
        val m = RuneSeedMotion
        try {
            val bob = AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "RuneSeedBob_$space",
                bindTarget = AnimationBindTarget.bindPosition(), from = Vector3(0f, -m.BOB_M, 0f), to = Vector3(0f, m.BOB_M, 0f),
                duration = RuneVfxStyle.ShimmerHalfPeriodSec, repeatMode = RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT))
            val bobController = try { seedBob.playAnimation(bob, PLAY) } catch (e: Throwable) { bob.close(); throw e }
            tweens["SeedBob"] = Tween(null, bobController, listOf(bob))
            if ("SeedGlow" !in owned) {
                val glow = checkNotNull(layers["SeedGlow"])
                glow.material.setBaseColor(RuneVfxStyle.SeedGlow.color(1f))
                val pulse = AnimationResource.generateWithTweenAnimation(TweenAnimation.createTweenAnimation(name = "RuneSeedGlowPulse_$space",
                    bindTarget = AnimationBindTarget.bindMaterial(0, MaterialTarget.OPACITY), from = m.HOVER_GLOW_LOW, to = m.HOVER_GLOW_HIGH,
                    duration = RuneVfxStyle.ShimmerHalfPeriodSec, repeatMode = RepeatMode.REVERSE, repeatCount = 100_000, easeType = EaseType.EASE_INOUT))
                val glowController = try { glow.entity.playAnimation(pulse, PLAY) } catch (e: Throwable) { pulse.close(); throw e }
                tweens["SeedGlow"] = Tween(m.HOVER_GLOW_LOW to m.HOVER_GLOW_HIGH, glowController, listOf(pulse))
                tints.remove("SeedGlow")
            }
            hoverStamp = haloStamp
            RuneVfxDiagnostics.writes.incrementAndGet()
        } catch (e: Exception) { RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_TWEEN_FAILED space=$space hover_loops", e) }
    }

    /** A hover that ends without a celebration (DEV preview change, reset) fades out, then the orb rests. */
    private fun releaseHover(now: Long, reason: String) {
        hoverLostAt = null
        try {
            stopTween("SeedGlow")
            orb = Orb.Releasing
            val ms = RuneSeedMotion.HOVER_FADE_OUT_MS
            fadeLayer("SeedCore", RuneVfxStyle.SeedCore, 1f, 0f, ms, now, EaseType.EASE_OUT_CUBIC)
            fadeLayer("SeedGlow", RuneVfxStyle.SeedGlow, RuneSeedMotion.HOVER_GLOW_MID, 0f, ms, now, EaseType.EASE_OUT_CUBIC)
            StartupTrace.mark("RUNE_VFX_SEED_HOVER", "space=$space state=release reason=$reason")
        } catch (e: Exception) {
            RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_TIMELINE_FAILED space=$space hover_release", e)
            enterIdle()
        }
    }

    /**
     * Claim step 1. A hovering orb is kept exactly where it is (the celebration starts from the hover pose);
     * otherwise a still-running celebration/release is stopped and the (enabled, invisible) orb is put at its
     * start values. The halo stays enabled. The driver then checks [seedReady] before playing.
     */
    fun armSeed(): Boolean {
        if (closed || !visible) return false
        armedFromHover = orb == Orb.Hover
        if (!armedFromHover) { enterIdle(); idleSeed() }
        if ("Halo" in owned) { owned.remove("Halo"); stopTween("Halo") }
        show("SeedCore", true); show("SeedGlow", true)
        haloArmed = true; show("Halo", true)
        return true
    }

    /** Undoes [armSeed] when a pending celebration is dropped; the next frame re-applies the halo state. */
    fun disarmSeed() { haloArmed = false }

    /**
     * Native readback: the rig has been visible >= [SEED_SETTLE_MS] and the root and every celebration entity
     * are enabled. (The orb is either at rest or hovering; both are valid starting points.)
     */
    fun seedReady(now: Long = SystemClock.uptimeMillis()): Boolean {
        if (closed || !visible || !root.enabled || now - visibleSinceMs < SEED_SETTLE_MS) return false
        return listOf("SeedCore", "SeedGlow", "Halo").all { checkNotNull(layers[it]).entity.enabled }
    }

    /** Native readback of the orb: material opacity and uniform scale (what the renderer uses). */
    fun seedReadback(): Pair<Float, Float>? {
        if (closed) return null
        val core = checkNotNull(layers["SeedCore"])
        return core.material.getOpacity() to seedScale.transform().scaleVector.x
    }

    /**
     * Claim step 2 (after [armSeed]): the halo flashes once while the seed pivots move forward (Z) and rise (Y)
     * and the orb holds and fades. From a hover (the normal Ready case) it starts at the hover pose, fully lit,
     * with a short pop and the bob loop still running; otherwise it emerges from inside the hollow and grows,
     * as before. All are one-shot runtime tweens on enabled entities, timed by [tl] (DEV pacing included).
     */
    fun playCelebration(frame: RuneFrame, tl: RuneSeedMotion.Timeline, now: Long): Boolean {
        if (closed || !visible) return false
        val fromHover = orb == Orb.Hover
        val m = RuneSeedMotion
        fun s(ms: Long) = ms / 1000f
        val buildStart = SystemClock.uptimeMillis()
        try {
            // Halo flash: from the current halo value up to the peak and back to zero.
            val halo = checkNotNull(layers["Halo"])
            val h = Timeline("RuneHaloFlash_$space")
            val start = frame.haloOpacity.coerceIn(0f, m.FLASH_PEAK)
            show("Halo", true)
            halo.material.setBaseColor(RuneVfxStyle.Glow.color(1f)); halo.material.setOpacity(start)
            playOnce("Halo", halo.entity, h, h.sequence(listOf(h.opacity(start, m.FLASH_PEAK, s(tl.flashPeak), ease = EaseType.EASE_OUT),
                h.opacity(m.FLASH_PEAK, 0f, s(tl.flashEnd - tl.flashPeak), ease = EaseType.EASE_INOUT))), now, tl.flashEnd)
            haloArmed = false
            if (fromHover) {
                playFromHover(tl, now)
                orb = Orb.Celebrating; hoverLostAt = null
                RuneVfxDiagnostics.celebrations.getOrPut(space) { AtomicInteger() }.incrementAndGet()
                StartupTrace.mark("RUNE_VFX_SEED_TIMELINE", "space=$space fromHover=true startMs=${SystemClock.uptimeMillis() - buildStart} durationMs=${tl.duration}")
                return true
            }
            // Seed pivots: emerge forward from inside the hollow, then rise along the ring plane.
            val e = Timeline("RuneSeedEmerge_$space")
            playOnce("SeedEmerge", seedEmerge, e, e.position(Vector3(0f, 0f, m.START_Z_M), Vector3(0f, 0f, m.OUT_Z_M), s(tl.emergeEnd - tl.appear),
                delay = s(tl.appear), ease = EaseType.EASE_OUT_CUBIC), now, tl.duration)
            val r = Timeline("RuneSeedRise_$space")
            playOnce("SeedRise", seedRise, r, r.position(Vector3.ZERO, Vector3(0f, m.RISE_M, 0f), s(tl.riseEnd - tl.riseStart),
                delay = s(tl.riseStart), ease = EaseType.EASE_INOUT), now, tl.duration)
            // Orb size on its own pivot: grow (ease-out), hold, shrink to half while fading.
            val g = Timeline("RuneSeedScale_$space")
            fun v(k: Float) = Vector3(k, k, k)
            playOnce("SeedScale", seedScale, g, g.sequence(listOf(g.scale(v(SEED_REST_SCALE), v(1f), s(tl.growEnd - tl.appear), delay = s(tl.appear), ease = EaseType.EASE_OUT_CUBIC),
                g.scale(v(1f), v(1f), s(tl.hold)), g.scale(v(1f), v(0.5f), s(tl.duration - tl.fadeStart), ease = EaseType.EASE_IN))), now, tl.duration)
            // Orb and glow opacity: plain sequences on the (always enabled) layers.
            for ((key, peak) in listOf("SeedCore" to 1f, "SeedGlow" to 0.85f)) {
                val layer = checkNotNull(layers[key])
                layer.material.setBaseColor((if (key == "SeedCore") RuneVfxStyle.SeedCore else RuneVfxStyle.SeedGlow).color(1f))
                val t = Timeline("Rune${key}_$space")
                playOnce(key, layer.entity, t, t.sequence(listOf(t.opacity(0f, peak, s(tl.appearFade), delay = s(tl.appear), ease = EaseType.EASE_OUT),
                    t.opacity(peak, peak, s(tl.fadeStart - tl.appear - tl.appearFade)), t.opacity(peak, 0f, s(tl.duration - tl.fadeStart), ease = EaseType.EASE_IN))),
                    now, tl.duration)
            }
            seedIdle = false; orb = Orb.Celebrating; hoverLostAt = null
            RuneVfxDiagnostics.celebrations.getOrPut(space) { AtomicInteger() }.incrementAndGet()
            StartupTrace.mark("RUNE_VFX_SEED_TIMELINE", "space=$space fromHover=false startMs=${SystemClock.uptimeMillis() - buildStart} durationMs=${tl.duration}")
            return true
        } catch (e: Exception) {
            RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_TIMELINE_FAILED space=$space celebration", e)
            for (k in CELEBRATION_KEYS) { stopTween(k); owned.remove(k) }
            haloArmed = false; enterIdle()
            return false
        }
    }

    /** The celebration from the hover pose: same flash/rise/fade timing; the bob loop keeps floating the orb. */
    private fun playFromHover(tl: RuneSeedMotion.Timeline, now: Long) {
        val m = RuneSeedMotion
        fun s(ms: Long) = ms / 1000f
        fun v(k: Float) = Vector3(k, k, k)
        val e = Timeline("RuneSeedEmerge_$space")
        playOnce("SeedEmerge", seedEmerge, e, e.position(Vector3(0f, 0f, m.HOVER_Z_M), Vector3(0f, 0f, m.OUT_Z_M), s(tl.emergeEnd - tl.appear),
            delay = s(tl.appear), ease = EaseType.EASE_OUT_CUBIC), now, tl.duration)
        val r = Timeline("RuneSeedRise_$space")
        playOnce("SeedRise", seedRise, r, r.position(Vector3.ZERO, Vector3(0f, m.RISE_M, 0f), s(tl.riseEnd - tl.riseStart),
            delay = s(tl.riseStart), ease = EaseType.EASE_INOUT), now, tl.duration)
        val half = (tl.growEnd - tl.appear) / 2
        val g = Timeline("RuneSeedScale_$space")
        playOnce("SeedScale", seedScale, g, g.sequence(listOf(g.scale(v(1f), v(m.HOVER_POP), s(half), delay = s(tl.appear), ease = EaseType.EASE_OUT),
            g.scale(v(m.HOVER_POP), v(1f), s(tl.growEnd - tl.appear - half), ease = EaseType.EASE_INOUT), g.scale(v(1f), v(1f), s(tl.hold)),
            g.scale(v(1f), v(0.5f), s(tl.duration - tl.fadeStart), ease = EaseType.EASE_IN))), now, tl.duration)
        val core = checkNotNull(layers["SeedCore"])
        core.material.setBaseColor(RuneVfxStyle.SeedCore.color(1f)); core.material.setOpacity(1f)
        val c = Timeline("RuneSeedCore_$space")
        playOnce("SeedCore", core.entity, c, c.sequence(listOf(c.opacity(1f, 1f, s(tl.fadeStart)),
            c.opacity(1f, 0f, s(tl.duration - tl.fadeStart), ease = EaseType.EASE_IN))), now, tl.duration)
        val glow = checkNotNull(layers["SeedGlow"])
        glow.material.setBaseColor(RuneVfxStyle.SeedGlow.color(1f))
        val lift = tl.appear + tl.appearFade
        val w = Timeline("RuneSeedGlow_$space")
        playOnce("SeedGlow", glow.entity, w, w.sequence(listOf(w.opacity(m.HOVER_GLOW_MID, 0.85f, s(lift), ease = EaseType.EASE_OUT),
            w.opacity(0.85f, 0.85f, s(tl.fadeStart - lift)), w.opacity(0.85f, 0f, s(tl.duration - tl.fadeStart), ease = EaseType.EASE_IN))), now, tl.duration)
    }

    /** Ends finished one-shot timelines; static values are rewritten by this frame's normal path. */
    private fun expireTimelines(now: Long) {
        for ((key, until) in owned.entries.toList()) if (now >= until) { owned.remove(key); stopTween(key) }
        // A finished celebration or hover release returns the orb to rest; a Ready rig re-enters the hover next.
        if ((orb == Orb.Celebrating || orb == Orb.Releasing) && ORB_SHOTS.none { it in owned }) enterIdle()
    }

    private fun stopTween(name: String) {
        val t = tweens.remove(name) ?: return
        try { t.controller.stop() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_TWEEN_STOP_FAILED $name", e) } finally {
            t.resources.asReversed().forEach { try { it.close() } catch (_: Exception) {} }
            tints.remove(name)
            RuneVfxDiagnostics.writes.incrementAndGet()
        }
    }

    private fun stopTweens() { for (name in tweens.keys.toList()) stopTween(name) }

    private fun tint(name: String, color: RuneRgba, opacity: Float) {
        if (name in owned) return
        val previous = tints[name]
        if (previous != null && previous.first.approxEquals(color) && kotlin.math.abs(previous.second - opacity) < 1e-3f) return
        val m = checkNotNull(layers[name]).material
        m.setBaseColor(color.color(1f)); m.setOpacity(opacity)
        tints[name] = color to opacity
        RuneVfxDiagnostics.writes.incrementAndGet()
    }

    private fun show(name: String, value: Boolean) {
        val e = checkNotNull(layers[name]).entity
        if (e.enabled != value) { e.enabled = value; RuneVfxDiagnostics.writes.incrementAndGet() }
    }

    private fun replace(name: String, band: RuneRingGeometry.Band) {
        check(checkNotNull(layers[name]).mesh.replaceWithMeshModel(band.model(), BOUNDS)) { "Rune mesh replace failed: $name" }
        RuneVfxDiagnostics.writes.incrementAndGet()
    }

    companion object {
        const val ANCHOR = "Rune_Ring_Center"
        private val Z_SPARK = 4 * RuneRingGeometry.LAYER_STEP_M
        private const val Z_SEED_GLOW = 0.0005f
        /** Resting orb scale (invisible); the orb entities stay enabled so tweens are never dropped. */
        private const val SEED_REST_SCALE = 0.001f
        /** Orb keys a one-shot timeline can own (the hover bob is a loop, not a one-shot). */
        private val ORB_SHOTS = setOf("SeedCore", "SeedGlow", "SeedEmerge", "SeedRise", "SeedScale")
        private val CELEBRATION_KEYS = listOf("Halo", "SeedEmerge", "SeedRise", "SeedScale", "SeedCore", "SeedGlow")
        /** The rig must have been visible (entities enabled) this long before a celebration starts. */
        private const val SEED_SETTLE_MS = 250L
        private val PLAY get() = AnimationPlayConfig(0f, AnimationTransitionMode.DEFAULT, 0, 1f)
        private val BOUNDS get() = RuneRingGeometry.boundsHalfExtent.let { (x, y, z) -> BoundingBox(Vector3(0f, 0f, 0f), Vector3(x, y, z)) }
        private val HALO_BOUNDS get() = RuneRingGeometry.haloBoundsHalfExtent.let { (x, y, z) -> BoundingBox(Vector3(0f, 0f, 0f), Vector3(x, y, z)) }
        private val SEED_BOUNDS get() = (RuneSeedMotion.GLOW_SIZE_M / 2).let { h -> BoundingBox(Vector3(0f, 0f, 0f), Vector3(h, h, RuneSeedMotion.CORE_RADIUS_M)) }

        /** Layer names in DrawOrderGroup order (higher draws on top). */
        val LAYERS = listOf("Base", "Lit", "Overlay", "Pulse", "Spark", "Halo", "SeedCore", "SeedGlow")

        /**
         * Creates the rig on Main, one layer (mesh, material, entity) per frame. Each native mesh creation
         * runs right after a frame yield: on the emulator, back-to-back creations each waited for a ~1 s
         * native slot (measured 2.0–3.0 s for five), while frame-aligned creations mostly did not (B2 notes
         * the same quantization). [admit] is rechecked after each yield (mode lease / scene identity);
         * a rejected or cancelled attach destroys what it made.
         */
        suspend fun attach(space: String, tree: MagicTreeInstance, textures: RuneVfxTemplates.Textures, initial: RuneFrame,
            admit: () -> Boolean): MagicTreeRuneVfx {
            val anchor = checkNotNull(tree.anchors[ANCHOR]) { "Rune anchor missing" }
            check(!textures.closed) { "Rune textures closed" }
            val slices = mutableListOf<String>()
            fun <T> timed(label: String, block: () -> T): T {
                val s = SystemClock.elapsedRealtimeNanos()
                try { return block() } finally { slices += "$label:${"%.1f".format((SystemClock.elapsedRealtimeNanos() - s) / 1e6)}" }
            }
            fun gate() {
                if (!admit() || textures.closed) throw CancellationException("Stale rune VFX owner")
            }
            // Higher DrawOrderGroup order draws on top (Phase B): Base < Lit < Overlay < Pulse < Spark < Halo < seed.
            val modes = listOf(BlendingMode.TRANSPARENT, BlendingMode.TRANSPARENT, BlendingMode.ADD, BlendingMode.ADD, BlendingMode.ADD,
                BlendingMode.ADD, BlendingMode.TRANSPARENT, BlendingMode.ADD)
            val texturesByLayer = listOf(textures.ring, textures.ring, textures.ring, textures.ring, textures.spark, textures.halo, textures.spark, textures.spark)
            val specs = LAYERS.indices.map { i -> Spec(LAYERS[i], modes[i], texturesByLayer[i], i + 1) }
            val models = layerModels() // Pure geometry, before any native slice.
            val bounds = layerBounds()
            // Full Space borrows a mesh set pre-created in Shared: emulator Full quantizes native mesh
            // creation to ~1 s Main slots (measured 1.1-3.8 s per entry), while replacement stays fast.
            val pooled = if (space == "Full") RuneMeshPool.take() else null
            val meshes = mutableListOf<MeshResource>()
            val root = Entity().apply { setName("MagicTreeRuneVfx_$space"); enabled = false }
            // Seed pivots (no model): rise (Y) > bob (hover loop) > emerge (Z) > scale > orb + glow; runtime tweens only.
            val seedRise = Entity().apply { setName("MagicTreeRune_SeedRise") }
            val seedBob = Entity().apply { setName("MagicTreeRune_SeedBob") }
            val seedEmerge = Entity().apply { setName("MagicTreeRune_SeedEmerge") }
            val seedScale = Entity().apply { setName("MagicTreeRune_SeedScale") }
            val layers = linkedMapOf<String, Layer>()
            try {
                val group = DrawOrderGroup.create()
                for ((i, spec) in specs.withIndex()) {
                    withFrameNanos { }; currentCoroutineContext().ensureActive(); gate()
                    if (i == 0) timed("root") {
                        anchor.addChild(root); root.transform().setPosition(Vector3(0f, 0f, RuneRingGeometry.STANDOFF_M))
                        root.addChild(seedRise); seedRise.addChild(seedBob); seedBob.addChild(seedEmerge); seedEmerge.addChild(seedScale)
                        seedScale.transform().setScaleVector(Vector3(SEED_REST_SCALE, SEED_REST_SCALE, SEED_REST_SCALE))
                        seedEmerge.transform().setPosition(Vector3(0f, 0f, RuneSeedMotion.START_Z_M))
                    }
                    layers[spec.name] = timed(spec.name) {
                        meshes += pooled?.get(i) ?: MeshResource.createWithMeshModel(models[i], bounds[i], "MagicTreeRune_${spec.name}")
                        when (spec.name) {
                            "SeedCore" -> spec.create(seedScale, group, meshes[i], 0f)
                            "SeedGlow" -> spec.create(seedScale, group, meshes[i], Z_SEED_GLOW)
                            else -> spec.create(root, group, meshes[i], (spec.order - 1) * RuneRingGeometry.LAYER_STEP_M)
                        }
                    }
                }
                val rig = MagicTreeRuneVfx(space, root, layers, pooled, seedRise, seedBob, seedEmerge, seedScale)
                timed("apply") {
                    for (name in LAYERS.drop(1)) layers.getValue(name).entity.enabled = false
                    rig.apply(initial)
                }
                RuneVfxDiagnostics.live.incrementAndGet(); RuneVfxDiagnostics.created.incrementAndGet()
                RuneVfxDiagnostics.rigs[space] = WeakReference(rig)
                val total = slices.sumOf { it.substringAfter(':').toDouble() }
                StartupTrace.mark("RUNE_VFX_MAIN_MS", "space=$space mainMs=${"%.1f".format(total)} pooledMeshes=${pooled != null} slices=$slices")
                StartupTrace.mark("RUNE_VFX_ATTACHED", "space=$space root=${root.id} tree=${tree.root.id} layers=${layers.keys} live=${RuneVfxDiagnostics.live.get()}")
                return rig
            } catch (e: Throwable) {
                try { root.getParent()?.removeChild(root); root.destroy() } catch (_: Exception) {}
                if (seedRise.getParent() == null) try { seedScale.destroy(); seedEmerge.destroy(); seedBob.destroy(); seedRise.destroy() } catch (_: Exception) {}
                if (pooled != null) RuneMeshPool.give(pooled)
                // Meshes not yet owned by an entity are closed explicitly (§5.3: one owner each).
                else for (i in layers.size until meshes.size) try { meshes[i].close() } catch (_: Exception) {}
                throw e
            }
        }

        /** Initial layer geometry in [LAYERS] order. */
        internal fun layerModels(): List<MeshModel> = listOf(RuneRingGeometry.annulus().model(), RuneRingGeometry.band(0.0, 30.0).model(),
            RuneRingGeometry.band(0.0, 30.0).model(), RuneRingGeometry.pulseWindow(0.0).model(), sparkQuad(),
            RuneRingGeometry.haloAnnulus().model(), seedSphere(), sparkQuad(RuneSeedMotion.GLOW_SIZE_M))
        internal fun layerBounds(): List<BoundingBox> = listOf(BOUNDS, BOUNDS, BOUNDS, BOUNDS, BOUNDS, HALO_BOUNDS, SEED_BOUNDS, SEED_BOUNDS)

        private class Spec(val name: String, val mode: BlendingMode, val texture: TextureResource, val order: Int) {
            fun create(parent: Entity, group: DrawOrderGroup, mesh: MeshResource, z: Float): Layer {
                // §5.3: one material and one mesh per entity; the texture is a global template.
                val material = UnlitMaterial.create(mode).apply {
                    setBaseColorTexture(texture); setCullingMode(MaterialCullingMode.NONE)
                    setDepthTest(true); setDepthWrite(false); setOpacity(0f)
                }
                val entity = try { ModelEntity(mesh, material) } catch (e: Throwable) { material.close(); throw e }
                entity.apply {
                    setName("MagicTreeRune_$name"); parent.addChild(this)
                    transform().setPosition(Vector3(0f, 0f, z))
                    components.set(DrawOrderGroupComponent(group, order))
                }
                return Layer(entity, material, mesh)
            }
        }

        /** Seed orb: vertex brightness shades the unlit sphere; every UV samples the spark's opaque centre. */
        internal fun seedSphere(): MeshModel {
            val s = RuneSeedGeometry.sphere()
            val n = s.vertexCount
            val pos = List(n) { Vector3(s.positions[3 * it], s.positions[3 * it + 1], s.positions[3 * it + 2]) }
            val nor = List(n) { Vector3(s.normals[3 * it], s.normals[3 * it + 1], s.normals[3 * it + 2]) }
            val uv = List(n) { Vector2(0.5f, 0.5f) }
            val col = List(n) { Color4(s.brightness[it], s.brightness[it], s.brightness[it], 1f) }
            return MeshModel(pos, s.indices.toList(), nor, List(n) { Vector4(1f, 0f, 0f, 1f) }, uv, uv, col)
        }

        internal fun sparkQuad(size: Float = RuneRingGeometry.SPARK_SIZE_M): MeshModel {
            val h = size / 2
            val pos = listOf(Vector3(-h, h, 0f), Vector3(h, h, 0f), Vector3(h, -h, 0f), Vector3(-h, -h, 0f))
            val uv = listOf(Vector2(0f, 1f), Vector2(1f, 1f), Vector2(1f, 0f), Vector2(0f, 0f))
            return MeshModel(pos, listOf(0, 2, 1, 0, 3, 2), List(4) { Vector3(0f, 0f, 1f) }, List(4) { Vector4(1f, 0f, 0f, 1f) }, uv)
        }
    }
}

private fun RuneRgba.color(alpha: Float) = Color4(r, g, b, alpha)
private fun Float.near(o: Float) = kotlin.math.abs(this - o) < 1e-3f

/**
 * One spare rune mesh set, created frame-aligned in Shared (where native mesh creation is fast) and
 * borrowed by the Full rig, which returns it on close. Pooled meshes are `toGlobal()` resources with this
 * object as their single named owner while spare (section 5.3); the last template release closes them.
 * Main thread only.
 */
internal object RuneMeshPool {
    private const val MAX_SETS = 1
    private val spare = ArrayDeque<List<MeshResource>>()
    val size get() = spare.size
    @Volatile var prewarmed = 0; private set
    @Volatile var borrowed = 0; private set
    @Volatile var closedSets = 0; private set

    fun take(): List<MeshResource>? = spare.removeFirstOrNull()?.also { borrowed++ }

    fun give(set: List<MeshResource>) {
        if (spare.size < MAX_SETS && RuneVfxTemplates.references > 0) spare.addLast(set) else close(set)
    }

    fun closeAll() { while (spare.isNotEmpty()) close(spare.removeFirst()) }

    private fun close(set: List<MeshResource>) {
        set.forEach { try { it.close() } catch (e: Exception) { Log.w(TAG, "RUNE_VFX_POOL_CLOSE_FAILED", e) } }
        closedSets++
    }

    /** Frame-aligned creation of one spare set; abandons (and closes) it if [admit] turns false. */
    suspend fun prewarm(admit: () -> Boolean) {
        if (spare.isNotEmpty()) return
        val models = MagicTreeRuneVfx.layerModels()
        val bounds = MagicTreeRuneVfx.layerBounds()
        val made = mutableListOf<MeshResource>()
        val slices = mutableListOf<String>()
        try {
            for ((i, model) in models.withIndex()) {
                withFrameNanos { }
                currentCoroutineContext().ensureActive()
                if (!admit()) throw CancellationException("Rune mesh prewarm owner gone")
                val s = SystemClock.elapsedRealtimeNanos()
                made += MeshResource.createWithMeshModel(model, bounds[i], "MagicTreeRunePool_$i").also { it.toGlobal() }
                slices += "%.1f".format((SystemClock.elapsedRealtimeNanos() - s) / 1e6)
            }
        } catch (e: Throwable) { close(made); throw e }
        if (spare.isEmpty() && RuneVfxTemplates.references > 0) { spare.addLast(made.toList()); prewarmed++ } else close(made)
        StartupTrace.mark("RUNE_VFX_MESH_PREWARM", "sets=${spare.size} slicesMs=$slices")
    }
}

/** Per-vertex alpha carries the soft fill front; RGB stays white so the material tint applies. */
internal fun RuneRingGeometry.Band.model(): MeshModel {
    val n = vertexCount
    val pos = ArrayList<Vector3>(n); val uv = ArrayList<Vector2>(n); val col = ArrayList<Color4>(n)
    for (i in 0 until n) {
        pos += Vector3(positions[3 * i], positions[3 * i + 1], positions[3 * i + 2])
        uv += Vector2(uvs[2 * i], uvs[2 * i + 1])
        col += Color4(1f, 1f, 1f, alphas[i])
    }
    return MeshModel(pos, indices.toList(), List(n) { Vector3(0f, 0f, 1f) }, List(n) { Vector4(1f, 0f, 0f, 1f) }, uv, uv, col)
}

/** A taken celebration may wait for arming at most this long (Full Space Main slots are ~1 s on the emulator). */
private const val PENDING_MAX_MS = 5_000L
/** The orb counts as visible once its native opacity and scale readbacks pass these values. */
private const val SEED_VISIBLE_OPACITY = 0.05f
private const val SEED_VISIBLE_SCALE = 0.2f

/** One started celebration whose visibility is being confirmed (clock = [RuneSeedCelebrations.clock]). */
private class SeedWatch(val event: RuneSeedCelebrations.Event, val armClock: Long, val playClock: Long, val tl: RuneSeedMotion.Timeline,
    val fromHover: Boolean)

/**
 * Polls the orb's native readback (material opacity, scale) after a celebration starts and logs the first
 * moment it is visible, with the latency from the claim/replay event. Readback only; no writes.
 */
private suspend fun watchSeed(space: String, rig: MagicTreeRuneVfx, w: SeedWatch) {
    val end = w.playClock + w.tl.duration + 500
    var firstOpacity = -1L; var firstScale = -1L; var polls = 0
    while (RuneSeedCelebrations.clock() < end) {
        val (op, sc) = rig.seedReadback() ?: return
        val c = RuneSeedCelebrations.clock(); polls++
        if (op > SEED_VISIBLE_OPACITY && firstOpacity < 0) firstOpacity = c
        if (sc > SEED_VISIBLE_SCALE && firstScale < 0) firstScale = c
        if (firstOpacity >= 0 && firstScale >= 0) {
            val record = "space=$space seq=${w.event.sequence} preview=${w.event.preview} stage=${w.event.stageId} fromHover=${w.fromHover} eventToVisibleMs=${c - w.event.atMs} " +
                "armToVisibleMs=${c - w.armClock} playToVisibleMs=${c - w.playClock} playToOpacityMs=${firstOpacity - w.playClock} " +
                "playToScaleMs=${firstScale - w.playClock} opacity=${"%.2f".format(op)} scale=${"%.2f".format(sc)} polls=$polls"
            RuneVfxDiagnostics.seedVisible.getOrPut(space) { AtomicInteger() }.incrementAndGet()
            RuneVfxDiagnostics.lastSeedLatency[space] = record
            StartupTrace.mark("RUNE_VFX_SEED_VISIBLE", record)
            return
        }
        delay(16)
    }
    RuneVfxDiagnostics.failures.incrementAndGet()
    Log.w(TAG, "RUNE_VFX_SEED_NOT_VISIBLE space=$space seq=${w.event.sequence} firstOpacity=$firstOpacity firstScale=$firstScale polls=$polls")
}

/**
 * Binds one tree's rig to live progression (or the DEV preview) for as long as the caller's scope
 * lives. Snaps on bind and whenever the tree becomes visible; ticks at ≤ 30 Hz only while animating.
 * Visual only: reads [ProductivityRewards] state flows and never calls rewards, claims or saves.
 */
internal suspend fun runMagicTreeRuneVfx(context: Context, space: String, tree: MagicTreeInstance, rewards: ProductivityRewards,
    visible: Flow<Boolean>, previewAllowed: Boolean, epoch: String, admit: () -> Boolean,
    onAttached: (MagicTreeRuneVfx) -> Unit = {}) {
    val textures = try { RuneVfxTemplates.acquire(context) } catch (e: CancellationException) { throw e }
        catch (e: Exception) { RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_RESOURCE_INVALID space=$space texture_load", e); return }
    var rig: MagicTreeRuneVfx? = null
    try {
        val planner = RuneVfxPlanner(dormantProvider = { RuneVfxPreview.dormant(RuneVfxPreview.state.value, previewAllowed, epoch) },
            tuningProvider = { RuneVfxPreview.halo(RuneVfxPreview.state.value, previewAllowed, epoch) })
        // 5B revision: the stage-0 To-Do Tree gift shows as Ready (full ring, halo, hovering seed) in front of
        // the ledger. Read-only here; the claim and its receipt belong to RewardDelivery.
        val delivery = com.ivory.magicgardenspatial.domain.onboarding.RewardDelivery.of(rewards)
        val gift: Flow<Boolean> = delivery?.giftPending ?: kotlinx.coroutines.flow.flowOf(false)
        fun target(): RuneVisualTarget {
            val live = if (delivery?.giftPendingNow() == true) RuneVisualTarget(RuneVisualKind.Ready, 360.0)
                else RuneVisualTarget.from(MagicTreePresentation.from(rewards.state.value, rewards.storageError.value == null))
            return RuneVfxPreview.resolve(live, RuneVfxPreview.state.value, previewAllowed, epoch)
        }
        planner.retarget(target(), SystemClock.uptimeMillis(), snap = true)
        rig = try { MagicTreeRuneVfx.attach(space, tree, textures, planner.frame(SystemClock.uptimeMillis()), admit) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { RuneVfxDiagnostics.failures.incrementAndGet(); Log.w(TAG, "RUNE_VFX_RESOURCE_INVALID space=$space attach", e); return }
        val r = rig
        onAttached(r)
        var wasVisible = false
        /** A taken celebration survives collectLatest restarts until it plays (or is too old). */
        var pending: RuneSeedCelebrations.Event? = null
        val seedWatch = kotlinx.coroutines.flow.MutableStateFlow<SeedWatch?>(null)
        fun applyNow(now: Long) {
            val f = planner.frame(now); r.apply(f); RuneVfxStatus.report(space, RuneVfxStatus.isReady(f))
        }
        try {
        kotlinx.coroutines.coroutineScope {
        if (space == "Shared") launch {
            withFrameNanos { }
            try { RuneMeshPool.prewarm(admit) } catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w(TAG, "RUNE_VFX_RESOURCE_INVALID space=$space mesh_prewarm", e) }
        }
        // Visibility proof: after a celebration starts, poll the orb's native readback until it is visible.
        launch { seedWatch.collectLatest { w -> if (w != null) watchSeed(space, r, w) } }
        combine(combine(rewards.state, rewards.storageError, gift) { _, _, pending -> pending }, RuneVfxPreview.state,
            visible.distinctUntilChanged(), RuneSeedCelebrations.events) {
            _, preview, shown, celebration -> Triple(preview, shown, celebration) }
            .collectLatest { (_, shown, celebration) ->
                if (!admit()) { r.setVisible(false); RuneVfxStatus.clear(space); return@collectLatest }
                val now = SystemClock.uptimeMillis()
                if (!shown) { r.setVisible(false); RuneVfxStatus.clear(space); wasVisible = false; return@collectLatest }
                // Becoming visible (bind, space switch, restart) snaps; live increases animate.
                planner.retarget(target(), now, snap = !wasVisible)
                // A Granted claim (or the DEV replay) plays once, on the first visible rig that takes it.
                if (celebration != null && RuneSeedCelebrations.take(celebration, previewAllowed, epoch)) {
                    pending = celebration
                    StartupTrace.mark("RUNE_VFX_SEED_CELEBRATION", "space=$space stage=${celebration.stageId} preview=${celebration.preview} seq=${celebration.sequence} " +
                        "eventToTakeMs=${RuneSeedCelebrations.clock() - celebration.atMs}")
                }
                applyNow(now); r.setVisible(true); if (!wasVisible) applyNow(now)
                wasVisible = true
                pending?.let { ev ->
                    // QA fix: resources are prebuilt at tree load; a claim only arms the enabled, invisible orb,
                    // waits one rendered frame, confirms readiness by native readback, then starts the clock.
                    if (RuneSeedCelebrations.clock() - ev.atMs > PENDING_MAX_MS) {
                        pending = null; r.disarmSeed(); Log.w(TAG, "RUNE_VFX_SEED_DROPPED space=$space seq=${ev.sequence} reason=stale")
                    } else if (r.armSeed()) {
                        val armClock = RuneSeedCelebrations.clock()
                        val fromHover = r.armedFromHover
                        StartupTrace.mark("RUNE_VFX_SEED_ARMED", "space=$space seq=${ev.sequence} fromHover=$fromHover eventToArmMs=${armClock - ev.atMs}")
                        // Ready = rig visible >= 250 ms and orb/glow/halo entities enabled (native readback).
                        // The orb is enabled since the tree loaded, so this normally passes at once.
                        var waits = 0
                        while (!r.seedReady() && waits < 40) { delay(16); waits++ }
                        if (!admit()) { r.setVisible(false); RuneVfxStatus.clear(space); return@collectLatest }
                        val ready = r.seedReady()
                        val playNow = SystemClock.uptimeMillis()
                        val tl = RuneSeedMotion.Timeline.of(RuneVfxPreview.pacing(RuneVfxPreview.state.value, previewAllowed, epoch))
                        planner.celebrate(playNow, tl, fromHover)
                        val played = r.playCelebration(planner.frame(playNow), tl, playNow)
                        pending = null
                        val playClock = RuneSeedCelebrations.clock()
                        StartupTrace.mark("RUNE_VFX_SEED_PLAY", "space=$space seq=${ev.sequence} played=$played ready=$ready fromHover=$fromHover waits=$waits " +
                            "armToPlayMs=${playClock - armClock} eventToPlayMs=${playClock - ev.atMs} durationMs=${tl.duration}")
                        if (played) seedWatch.value = SeedWatch(ev, armClock, playClock, tl, fromHover)
                        applyNow(playNow)
                    }
                }
                // Kotlin ticks drive the sweep and start/expire one-shot timelines; the claim celebration and
                // release run as runtime tweens because emulator Full Space Main ticks are sparse (Phase D native
                // run5: 2 ticks in 3 s, vs 70 in 2.4 s in Shared). The tick log is perf evidence.
                val loopStart = SystemClock.uptimeMillis(); var ticks = 0; var exit = "cancelled"
                try {
                    while (planner.active(SystemClock.uptimeMillis()) || r.timelineUntil > SystemClock.uptimeMillis()) {
                        delay(RuneVfxPlanner.TICK_MS)
                        if (!admit()) { exit = "not-admitted"; r.setVisible(false); RuneVfxStatus.clear(space); return@collectLatest }
                        applyNow(SystemClock.uptimeMillis()); ticks++
                    }
                    exit = "settled"
                } finally {
                    if (ticks > 0 || exit != "settled") Log.i(TAG, "RUNE_VFX_TICKS space=$space ticks=$ticks ms=${SystemClock.uptimeMillis() - loopStart} exit=$exit")
                }
                applyNow(SystemClock.uptimeMillis())
            }
        }
        } finally { RuneVfxStatus.clear(space) }
    } finally {
        rig?.close()
        RuneVfxTemplates.release(textures)
        if (RuneVfxTemplates.references == 0) RuneMeshPool.closeAll()
    }
}
