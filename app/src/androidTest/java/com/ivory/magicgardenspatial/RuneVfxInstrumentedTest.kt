package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenInputDiagnostics
import com.ivory.magicgardenspatial.content.MagicTreeRuneVfx
import com.ivory.magicgardenspatial.content.RuneVfxDiagnostics
import com.ivory.magicgardenspatial.content.SpaceVisualDiagnostics
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.content.assets.RuneVfxTemplates
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.MagicTreeModel
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.ui.magictree.RuneDormantStyle
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxPreview
import com.ivory.magicgardenspatial.ui.magictree.RuneVisualKind
import com.ivory.magicgardenspatial.ui.roomgarden.VisualSpace
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Rune VFX Phase C native checks; run only under [IsolatedUiProfileRunner] on emulator-5554.
 *
 * Covers: one rig per tree per space, no colliders/interactables on VFX, valid resources after repeated
 * Shared↔Full cycles, idle zero writes, preview never touching profile bytes, and tree bounds unchanged.
 * Visual checkpoints use the Phase B host capture handshake (`cache/rune-phase-c/request.txt` → `ack.txt`);
 * nothing here injects pointer, mouse or camera input. The DEV preview is driven directly (visual only).
 */
@RunWith(AndroidJUnit4::class)
class RuneVfxInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val tag = "MagicGardenRuneQa"
    private val out = JSONObject()
    private val errors = JSONArray()
    private val captures = InstrumentationRegistry.getArguments().getString("captures") == "true"
    private val roundTrips = InstrumentationRegistry.getArguments().getString("roundTrips")?.toInt() ?: 3

    @Test fun runeRingLifecycleAndPreview() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(1500)
            out.put("sharedFirst", inspect("Shared"))
            out.put("sharedBounds", bounds("Shared"))
            out.put("idle", idleWrites())
            out.put("preview", previewSeries("Shared"))
            val cycles = JSONArray()
            repeat(roundTrips) { i ->
                val sharedRig = main { rig("Shared") }
                click("Enter Garden")
                await("Full rune VFX $i", 150_000) { main { rig("Full") != null } }
                SystemClock.sleep(1500)
                val c = JSONObject().put("full", inspect("Full"))
                if (i == 0) { out.put("fullBounds", bounds("Full")); out.put("fullPreview", previewSeries("Full", short = true)) }
                click("Back to Workspace")
                await("Back in Shared $i", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 && rig("Full") == null && rig("Shared") != null } }
                SystemClock.sleep(1500)
                c.put("sharedAfter", inspect("Shared")).put("sharedRigRetained", main { rig("Shared") === sharedRig })
                c.put("counts", counts())
                if (main { RuneVfxDiagnostics.live.get() } != 1) errors.put("cycle $i: live rigs ${main { RuneVfxDiagnostics.live.get() }}")
                cycles.put(c)
            }
            out.put("cycles", cycles)
            out.put("finalCounts", counts())
        } finally {
            main { RuneVfxPreview.reset() }
            out.put("errors", errors)
            val target = File(app.getExternalFilesDir(null), "rune-vfx-phase-c-result.json")
            target.writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_DONE result=$target errors=${errors.length()}")
        }
        assertTrue("Rune QA recorded errors: $errors", errors.length() == 0)
    }

    /**
     * Phase D: Ready halo (static + breathing tweens, DEV tuning), visual-only seed replay in both spaces,
     * then one real Granted claim inside this cache-owned isolated profile (celebrates once; a repeat
     * claim is AlreadyClaimed and plays nothing). No pointer, mouse or camera input.
     */
    @Test fun phaseDHaloAndSeed() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(1500)
            out.put("sharedFirst", inspect("Shared"))
            out.put("sharedBounds", bounds("Shared"))
            out.put("idle", idleWrites())
            val before = profileHashes()
            out.put("sharedHalo", haloSeries("Shared"))
            out.put("sharedSeed", seedReplays("Shared"))
            val changed = profileHashes().let { after -> (before.keys + after.keys).filter { before[it] != after[it] } }
            val guarded = changed.filter { it.contains("progression") || it.contains("todo-tasks") || it.contains("ivy-strokes") || it.contains("pomodoro") }
            out.put("previewProfileFilesChanged", JSONArray(changed))
            if (guarded.isNotEmpty()) errors.put("preview changed guarded profile files $guarded")
            click("Enter Garden")
            await("Full rune VFX", 150_000) { main { rig("Full") != null } }
            SystemClock.sleep(1500)
            out.put("full", inspect("Full")).put("fullBounds", bounds("Full"))
            out.put("fullHalo", haloSeries("Full", short = true))
            out.put("fullSeed", seedReplays("Full", short = true))
            click("Back to Workspace")
            await("Back in Shared", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 && rig("Full") == null && rig("Shared") != null } }
            SystemClock.sleep(1500)
            out.put("sharedAfter", inspect("Shared")).put("counts", counts())
            out.put("realClaim", realClaim("Shared"))
            out.put("finalCounts", counts())
        } finally {
            main { RuneVfxPreview.reset() }
            out.put("errors", errors)
            val target = File(app.getExternalFilesDir(null), "rune-vfx-phase-d-result.json")
            target.writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_DONE result=$target errors=${errors.length()}")
        }
        assertTrue("Rune QA recorded errors: $errors", errors.length() == 0)
    }

    /**
     * Phase D QA-failure probe: DEV seed replays in Shared and Full while the seed's native state is read
     * back every ~25 ms (entity enabled, material opacity, scale, pivot positions). Visual-only preview;
     * no claim, no pointer/mouse/camera input. Writes rune-vfx-seed-probe.json.
     */
    @Test fun phaseDSeedProbe() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(1500)
            out.put("shared", seedProbe("Shared", 3))
            click("Enter Garden")
            await("Full rune VFX", 150_000) { main { rig("Full") != null } }
            SystemClock.sleep(1500)
            out.put("full", seedProbe("Full", 3))
            click("Back to Workspace")
            await("Back in Shared", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 && rig("Full") == null && rig("Shared") != null } }
        } finally {
            main { RuneVfxPreview.reset() }
            out.put("errors", errors)
            File(app.getExternalFilesDir(null), "rune-vfx-seed-probe.json").writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_DONE probe errors=${errors.length()}")
        }
        assertTrue("Rune probe errors: $errors", errors.length() == 0)
    }

    /**
     * A/B spike for the QA failure: which one-shot tween shapes actually change material opacity / scale
     * (native readback)? Throwaway quads under the visible rig root, opacity ≤ 0.9 at a few cm; all closed.
     */
    private fun tweenCompositionSpike(space: String): JSONObject = run {
        val r = JSONObject()
        val epoch = epoch()
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }
        SystemClock.sleep(1200)
        data class Case(val name: String, val enabledAtPlay: Boolean, val build: (MutableList<com.pico.spatial.core.ecs.resource.AnimationResource>) -> com.pico.spatial.core.ecs.resource.AnimationResource)
        fun op(made: MutableList<com.pico.spatial.core.ecs.resource.AnimationResource>, a: Float, b: Float, s: Float, delay: Float = 0f) =
            com.pico.spatial.core.ecs.resource.AnimationResource.generateWithTweenAnimation(com.pico.spatial.core.ecs.animation.TweenAnimation.createTweenAnimation(
                name = "spikeOp${made.size}", bindTarget = com.pico.spatial.core.ecs.animation.AnimationBindTarget.bindMaterial(0, com.pico.spatial.core.ecs.animation.MaterialTarget.OPACITY),
                from = a, to = b, duration = s, delay = delay)).also { made += it }
        fun sc(made: MutableList<com.pico.spatial.core.ecs.resource.AnimationResource>, a: Float, b: Float, s: Float, delay: Float = 0f) =
            com.pico.spatial.core.ecs.resource.AnimationResource.generateWithTweenAnimation(com.pico.spatial.core.ecs.animation.TweenAnimation.createTweenAnimation(
                name = "spikeSc${made.size}", bindTarget = com.pico.spatial.core.ecs.animation.AnimationBindTarget.bindScale(),
                from = com.pico.spatial.core.math.Vector3(a, a, a), to = com.pico.spatial.core.math.Vector3(b, b, b), duration = s, delay = delay)).also { made += it }
        val seq = { m: MutableList<com.pico.spatial.core.ecs.resource.AnimationResource>, p: List<com.pico.spatial.core.ecs.resource.AnimationResource> -> com.pico.spatial.core.ecs.resource.AnimationResource.sequence(p).also { m += it } }
        val grp = { m: MutableList<com.pico.spatial.core.ecs.resource.AnimationResource>, p: List<com.pico.spatial.core.ecs.resource.AnimationResource> -> com.pico.spatial.core.ecs.resource.AnimationResource.group(p).also { m += it } }
        val cases = listOf(
            Case("A_single_op", true) { m -> op(m, 0.1f, 0.9f, 2f) },
            Case("B_sequence_op", true) { m -> seq(m, listOf(op(m, 0.1f, 0.5f, 1f), op(m, 0.5f, 0.9f, 1f))) },
            Case("C_group_op_scale", true) { m -> grp(m, listOf(op(m, 0.1f, 0.9f, 2f), sc(m, 0.1f, 1f, 2f))) },
            Case("D_group_of_sequences", true) { m -> grp(m, listOf(seq(m, listOf(sc(m, 0.1f, 1f, 1f, 0.08f), sc(m, 1f, 1f, 1f))), seq(m, listOf(op(m, 0.1f, 0.5f, 1f, 0.08f), op(m, 0.5f, 0.9f, 1f))))) },
            Case("E_single_op_disabled_at_play", false) { m -> op(m, 0.1f, 0.9f, 2f) },
            Case("F_single_op_delay", true) { m -> op(m, 0.1f, 0.9f, 1.5f, 0.5f) },
            Case("G_sequence_with_hold", true) { m -> seq(m, listOf(op(m, 0.1f, 0.1f, 0.5f), op(m, 0.1f, 0.9f, 1.5f))) },
            Case("H_single_scale", true) { m -> sc(m, 0.1f, 1f, 2f) },
        )
        val h = 0.02f
        for (c in cases) {
            val made = mutableListOf<com.pico.spatial.core.ecs.resource.AnimationResource>()
            val (entity, material, ctl) = main {
                val mesh = com.pico.spatial.core.ecs.resource.MeshResource.createWithMeshModel(MagicTreeRuneVfx.sparkQuad(0.04f),
                    com.pico.spatial.core.ecs.BoundingBox(com.pico.spatial.core.math.Vector3(0f, 0f, 0f), com.pico.spatial.core.math.Vector3(h, h, 0.001f)), "spike_${c.name}")
                val mat = com.pico.spatial.core.ecs.resource.UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply { setOpacity(0.1f) }
                val e = com.pico.spatial.core.ecs.ModelEntity(mesh, mat).apply { setName("RuneSpike_${c.name}"); enabled = c.enabledAtPlay }
                rig(space)!!.root.addChild(e); e.transform().setPosition(com.pico.spatial.core.math.Vector3(0.25f, 0f, 0.05f)).setScaleVector(com.pico.spatial.core.math.Vector3(0.1f, 0.1f, 0.1f))
                val res = c.build(made)
                val controller = e.playAnimation(res, com.pico.spatial.core.ecs.animation.AnimationPlayConfig(0f, com.pico.spatial.core.ecs.animation.AnimationTransitionMode.DEFAULT, 0, 1f))
                if (!c.enabledAtPlay) e.enabled = true
                Triple(e, mat, controller)
            }
            val t0 = SystemClock.uptimeMillis(); val reads = JSONArray()
            for (at in listOf(700L, 1400L, 2400L)) {
                while (SystemClock.uptimeMillis() - t0 < at) SystemClock.sleep(20)
                reads.put(main { JSONObject().put("t", SystemClock.uptimeMillis() - t0)
                    .put("op", (material.javaClass.getMethod("getOpacity").invoke(material) as Float).toDouble())
                    .put("sc", entity.transform().scaleVector.x.toDouble()) })
            }
            main { runCatching { ctl.stop() }; made.asReversed().forEach { runCatching { it.close() } }; entity.getParent()?.removeChild(entity); entity.destroy() }
            val ops = (0 until reads.length()).map { reads.getJSONObject(it).getDouble("op") }
            val scs = (0 until reads.length()).map { reads.getJSONObject(it).getDouble("sc") }
            r.put(c.name, JSONObject().put("reads", reads).put("opacityChanged", ops.any { kotlin.math.abs(it - 0.1) > 0.02 }).put("scaleChanged", scs.any { kotlin.math.abs(it - 0.1) > 0.02 }))
            Log.i(tag, "RUNE_QA_TWEEN_SPIKE space=$space case=${c.name} op=$ops sc=$scs")
        }
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Live, epoch) }
        r
    }

    @Test fun phaseDTweenSpike() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(1500)
            out.put("shared", tweenCompositionSpike("Shared"))
        } finally {
            main { RuneVfxPreview.reset() }
            out.put("errors", errors)
            File(app.getExternalFilesDir(null), "rune-vfx-tween-spike.json").writeText(out.toString(2))
        }
    }

    private fun seedProbe(space: String, replays: Int): JSONObject {
        val r = JSONObject(); val epoch = epoch()
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }
        SystemClock.sleep(2000)
        r.put("hover", hoverState(space).also { expectHover(space, "probe Ready", it) })
        r.put("bob", bobSamples(space))
        for (k in 1..replays) {
            val samples = JSONArray()
            val t0 = SystemClock.uptimeMillis()
            Log.i(tag, "RUNE_QA_SEED_REQUEST space=$space k=$k uptime=$t0")
            main { com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.preview(epoch) }
            var firstEnabled = -1L; var firstVisible = -1L; var firstRise = -1L; var maxOp = 0.0; var maxY = 0.0; var maxScale = 0.0; var maxCall = 0L
            while (SystemClock.uptimeMillis() - t0 < 4000) {
                val c0 = SystemClock.uptimeMillis()
                val s = main {
                    val rig = rig(space)!!
                    val (rise, emerge) = rig.seedPivots
                    val core = rig.entity("SeedCore")!!
                    JSONObject().put("en", core.enabled).put("owned", "SeedCore" in rig.timelineKeys)
                        .put("op", (runCatching { rig.material("SeedCore")!!.javaClass.getMethod("getOpacity").invoke(rig.material("SeedCore")) as Float }.getOrNull() ?: -1f).toDouble())
                        .put("gop", (runCatching { rig.material("SeedGlow")!!.javaClass.getMethod("getOpacity").invoke(rig.material("SeedGlow")) as Float }.getOrNull() ?: -1f).toDouble())
                        .put("sc", rig.seedScaler.transform().scaleVector.x.toDouble())
                        .put("z", emerge.transform().position.z.toDouble()).put("y", rise.transform().position.y.toDouble())
                }
                val call = SystemClock.uptimeMillis() - c0; maxCall = maxOf(maxCall, call)
                val t = c0 - t0
                s.put("t", t).put("callMs", call); samples.put(s)
                if (s.getBoolean("en") && firstEnabled < 0) firstEnabled = t
                if (s.getBoolean("en") && s.getDouble("op") > 0.05 && s.getDouble("sc") > 0.2 && firstVisible < 0) firstVisible = t
                if (s.getDouble("y") > 0.01 && firstRise < 0) firstRise = t
                maxOp = maxOf(maxOp, s.getDouble("op")); maxY = maxOf(maxY, s.getDouble("y")); maxScale = maxOf(maxScale, s.getDouble("sc"))
                SystemClock.sleep(25)
            }
            r.put("replay$k", JSONObject().put("firstEnabledMs", firstEnabled).put("firstVisibleMs", firstVisible).put("firstRiseMs", firstRise)
                .put("maxCoreOpacity", maxOp).put("maxRiseY", maxY).put("maxScale", maxScale).put("maxMainCallMs", maxCall).put("samples", samples))
            Log.i(tag, "RUNE_QA_SEED_PROBE space=$space k=$k firstEnabledMs=$firstEnabled firstVisibleMs=$firstVisible firstRiseMs=$firstRise maxOp=$maxOp maxY=$maxY maxScale=$maxScale maxMainCallMs=$maxCall")
            r.getJSONObject("replay$k").put("latency", main { RuneVfxDiagnostics.lastSeedLatency[space] })
            if (firstVisible < 0) errors.put("$space: probe replay $k never visible by readback")
            SystemClock.sleep(1000)
        }
        // DEV QA pacing: 3x slow motion + 3 s hold at the top (test profile only); captured during the hold.
        main { RuneVfxPreview.toggleSlow(epoch); RuneVfxPreview.toggleHold(epoch) }
        val tl = com.ivory.magicgardenspatial.ui.magictree.RuneSeedMotion.Timeline.of(main { RuneVfxPreview.pacing(RuneVfxPreview.state.value, true, epoch) })
        val v0 = main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 }
        val t0 = SystemClock.uptimeMillis()
        main { com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.preview(epoch) }
        val holdReads = JSONArray()
        while (SystemClock.uptimeMillis() - t0 < tl.duration + 1500) {
            val t = SystemClock.uptimeMillis() - t0
            holdReads.put(main { val rb = rig(space)!!.seedReadback(); JSONObject().put("t", t).put("op", (rb?.first ?: -1f).toDouble()).put("sc", (rb?.second ?: -1f).toDouble())
                .put("y", rig(space)!!.seedPivots.first.transform().position.y.toDouble()) })
            if (t in (tl.riseEnd + 800)..(tl.riseEnd + 1100) && holdReads.length() > 0 && !r.has("holdCaptured")) { r.put("holdCaptured", t); capture(space, "Q1-slow-hold-at-top", settleMs = 0) }
            SystemClock.sleep(200)
        }
        val inHold = (0 until holdReads.length()).map { holdReads.getJSONObject(it) }.filter { it.getLong("t") in (tl.riseEnd + 600)..(tl.fadeStart - 300) }
        r.put("slowHold", JSONObject().put("durationMs", tl.duration).put("riseEndMs", tl.riseEnd).put("fadeStartMs", tl.fadeStart)
            .put("visibleConfirmed", main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 } - v0).put("latency", main { RuneVfxDiagnostics.lastSeedLatency[space] }).put("reads", holdReads))
        if (inHold.isEmpty() || inHold.any { it.getDouble("op") < 0.5 || it.getDouble("sc") < 0.5 }) errors.put("$space: seed not held visible at the top (slow+hold)")
        main { RuneVfxPreview.toggleSlow(epoch); RuneVfxPreview.toggleHold(epoch) }
        // DEV halo tuning from Live switches to Ready; the status line source reports it.
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Live, epoch) }
        SystemClock.sleep(1200)
        val liveReady = main { com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus.ready.value[space] }
        main { RuneVfxPreview.adjustHalo(RuneVfxPreview.HALO_STEP, 0f, epoch) }
        SystemClock.sleep(1200)
        val tunedReady = main { com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus.ready.value[space] }
        val haloRange = main { rig(space)!!.tweenRanges["Halo"]?.toString() }
        r.put("devTuning", JSONObject().put("liveStatusReady", liveReady).put("afterTuneStatusReady", tunedReady).put("haloRange", haloRange)
            .put("mode", main { RuneVfxPreview.state.value.mode.name }))
        if (tunedReady != true || main { RuneVfxPreview.state.value.mode } != RuneVfxPreview.Mode.Ready) errors.put("$space: halo tuning did not switch to Ready")
        main { RuneVfxPreview.adjustHalo(-RuneVfxPreview.HALO_STEP, 0f, epoch) }
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Live, epoch) }
        SystemClock.sleep(800)
        return r
    }

    private fun epoch() = main { (app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.epoch }

    private fun near(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.006f

    private fun haloSeries(space: String, short: Boolean = false): JSONObject {
        val r = JSONObject(); val epoch = epoch()
        fun state(name: String): JSONObject = main {
            val rig = rig(space)!!
            JSONObject().put("frame", RuneVfxDiagnostics.lastFrame?.toString()).put("haloEnabled", rig.entity("Halo")!!.enabled)
                .put("overlayEnabled", rig.entity("Overlay")!!.enabled)
                .put("tweens", JSONObject(rig.tweenRanges.mapValues { "%.2f-%.2f".format(it.value.first, it.value.second) }))
        }.also { r.put(name, it) }
        fun ranges() = main { rig(space)!!.tweenRanges }
        val d = com.ivory.magicgardenspatial.ui.magictree.RuneHaloTuning()
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }
        SystemClock.sleep(2000)
        state("ready-default")
        ranges().let {
            val h = it["Halo"]; val o = it["Overlay"]
            // Final defaults 0.50 ± 0.40 (2026-11-15) -> tween 0.10 <-> 0.90.
            if (h == null || !near(h.first, d.low) || !near(h.second, d.high) || !near(d.low, 0.10f) || !near(d.high, 0.90f)) errors.put("$space: default halo tween $h")
            if (o == null || !near(o.first, 0.36f) || !near(o.second, 0.42f)) errors.put("$space: ready overlay tween $o")
        }
        if (main { !rig(space)!!.entity("Halo")!!.enabled }) errors.put("$space: halo hidden at Ready")
        r.put("hoverDefault", hoverState(space).also { expectHover(space, "ready-default", it) })
        capture(space, "D01-ready-halo-050-hover")
        main { RuneVfxPreview.adjustHalo(-0.20f, -0.30f, epoch) } // 0.30 ± 0.10
        SystemClock.sleep(1200)
        state("ready-tuned")
        ranges()["Halo"].let { if (it == null || !near(it.first, 0.20f) || !near(it.second, 0.40f)) errors.put("$space: tuned halo tween $it") }
        // DEV tuning restarts the halo breath; the hover loops restart with it (still in phase).
        r.put("hoverTuned", hoverState(space).also { if (!it.optBoolean("synced") || it.optString("orb") != "Hover") errors.put("$space: hover lost phase after tuning $it") })
        capture(space, "D02-ready-halo-030-breath010")
        main { RuneVfxPreview.adjustHalo(0f, -0.10f, epoch) } // 0.30 ± 0 -> static
        SystemClock.sleep(600)
        state("ready-static")
        if (ranges()["Halo"] != null) errors.put("$space: halo tween kept with zero breathing")
        main { RuneVfxPreview.adjustHalo(0.20f, 0.40f, epoch) } // Back to the defaults.
        SystemClock.sleep(600)
        if (main { RuneVfxPreview.halo(RuneVfxPreview.state.value, true, epoch) } != d) errors.put("$space: tuning did not return to the defaults")
        if (!short) {
            main { RuneVfxPreview.setPartial(0.35, epoch) }
            // Hover grace (1.5 s) + fade-out (0.45 s) before the orb rests.
            SystemClock.sleep(3000)
            state("partial35")
            if (main { rig(space)!!.entity("Halo")!!.enabled }) errors.put("$space: halo visible at partial")
            if (ranges().isNotEmpty()) errors.put("$space: tweens at partial ${ranges()}")
            r.put("hoverPartial", hoverState(space).also { expectNoHover(space, "partial35", it) })
            capture(space, "D03-partial35-no-halo-no-seed")
        }
        return r
    }

    /** DEV seed replays from Ready; each replay is captured at one moment of the timeline. */
    private fun seedReplays(space: String, short: Boolean = false): JSONObject {
        val r = JSONObject(); val epoch = epoch()
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }
        SystemClock.sleep(1500)
        val moments = if (short) listOf(900L) else listOf(150L, 900L, 1600L)
        for ((i, at) in moments.withIndex()) {
            val c0 = main { RuneVfxDiagnostics.celebrations[space]?.get() ?: 0 }
            val v0 = main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 }
            val before = hoverState(space).also { expectHover(space, "before replay $at", it) }
            main { com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.preview(epoch) }
            val start = SystemClock.elapsedRealtime()
            var seen = false; var maxY = -1f; var maxHalo = 0f
            while (SystemClock.elapsedRealtime() - start < at) {
                main {
                    val f = RuneVfxDiagnostics.lastFrames[space]
                    f?.seed?.let { maxY = maxOf(maxY, it.y) }
                    seen = seen || (rig(space)!!.entity("SeedCore")!!.enabled && "SeedCore" in rig(space)!!.timelineKeys)
                    maxHalo = maxOf(maxHalo, f?.haloOpacity ?: 0f)
                }
                SystemClock.sleep(30)
            }
            val polledMs = SystemClock.elapsedRealtime() - start
            capture(space, "D1${i + 1}-seed-${at}ms", settleMs = 0)
            SystemClock.sleep(3500)
            val end = main { JSONObject().put("seedAfter", RuneVfxDiagnostics.lastFrame?.seed?.toString())
                .put("seedOpacityAfter", (rig(space)!!.seedReadback()?.first ?: -1f).toDouble())
                .put("seedTimelines", rig(space)!!.timelineKeys.toString()).put("tweens", rig(space)!!.tweenRanges.keys.toString())
                .put("latency", RuneVfxDiagnostics.lastSeedLatency[space]) }
            val confirmed = main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 } - v0
            val seedFrames = main { RuneVfxDiagnostics.seedFrames[space]?.get() ?: 0 }
            val started = main { RuneVfxDiagnostics.celebrations[space]?.get() ?: 0 } - c0
            if (started != 1) errors.put("$space: replay $at started $started native celebrations")
            r.put("replay$at", JSONObject().put("seedSeen", seen).put("polledMs", polledMs).put("seedFramesTotal", seedFrames).put("nativeCelebrations", started)
                .put("visibleConfirmed", confirmed).put("maxY", maxY.toDouble()).put("maxHalo", maxHalo.toDouble()).put("end", end))
            if (!seen) errors.put("$space: seed not shown in replay $at")
            if (confirmed != 1) errors.put("$space: replay $at confirmed visible $confirmed times (native readback)")
            val latency = end.optString("latency")
            if (!latency.contains("fromHover=true")) errors.put("$space: replay $at did not start from the hover ($latency)")
            // Still Ready (DEV preview): exactly one new hover, the celebration timelines released.
            val after = hoverState(space)
            r.getJSONObject("replay$at").put("hoverBefore", before).put("hoverAfter", after)
            expectHover(space, "after replay $at", after, readback = false)
            val newHovers = after.optInt("hoverStarts") - before.optInt("hoverStarts")
            if (newHovers != 1) errors.put("$space: replay $at re-entered the hover $newHovers times")
            val timelines = end.getString("seedTimelines")
            if (listOf("SeedEmerge", "SeedRise", "SeedScale", "Halo").any { timelines.contains(it) }) errors.put("$space: celebration timelines not released $timelines")
            if (main { rig(space)!!.tweenRanges["Halo"] == null }) errors.put("$space: halo breathing did not resume after replay")
        }
        if (!short) {
            // Outside Ready (no hover) a DEV replay still plays the original emerge-from-the-hollow path.
            main { RuneVfxPreview.setPartial(0.35, epoch) }
            SystemClock.sleep(3000)
            val v0 = main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 }
            val idle = hoverState(space).also { expectNoHover(space, "partial before replay", it) }
            main { com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.preview(epoch) }
            SystemClock.sleep(4000)
            val after = hoverState(space)
            val latency = main { RuneVfxDiagnostics.lastSeedLatency[space] }.orEmpty()
            r.put("replayOutsideReady", JSONObject().put("before", idle).put("after", after).put("latency", latency)
                .put("visibleConfirmed", main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 } - v0))
            if (!latency.contains("fromHover=false")) errors.put("$space: replay outside Ready used the hover path ($latency)")
            if (main { RuneVfxDiagnostics.seedVisible[space]?.get() ?: 0 } - v0 != 1) errors.put("$space: replay outside Ready not visible")
            expectNoHover(space, "after replay outside Ready", after)
        }
        // A replay outside the allowed epoch never plays.
        main { com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.preview("other-epoch") }
        SystemClock.sleep(600)
        if (main { RuneVfxDiagnostics.lastFrames[space]?.seed != null }) errors.put("$space: foreign-epoch replay played")
        main { RuneVfxPreview.set(RuneVfxPreview.Mode.Live, epoch) }
        SystemClock.sleep(800)
        return r
    }

    /** One real claim in this cache-owned profile: Granted celebrates once; the repeat is AlreadyClaimed. */
    private fun realClaim(space: String): JSONObject = kotlinx.coroutines.runBlocking {
        val r = JSONObject()
        val rewards = main { (app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.rewards }
        var guard = 0
        while (rewards.state.value.bottle?.awaitingRewardClaim != true && rewards.state.value.currentStage != null && guard++ < 12)
            rewards.accept(com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.TaskCompleted("rune-qa-$guard-${SystemClock.uptimeMillis()}"))
        val stage = rewards.state.value.currentStage?.id
        if (stage == null || rewards.state.value.bottle?.awaitingRewardClaim != true) { r.put("skipped", "no claimable stage"); return@runBlocking r }
        SystemClock.sleep(2500)
        r.put("readyFrame", main { RuneVfxDiagnostics.lastFrame?.toString() })
        val hoverBefore = hoverState(space).also { expectHover(space, "real Ready", it) }
        r.put("hoverBefore", hoverBefore)
        capture(space, "D20-real-ready-hover")
        val seq0 = com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.events.value?.sequence ?: 0L
        val controller = com.ivory.magicgardenspatial.ui.magictree.NourishmentController(rewards)
        val result = controller.claim(stage)
        r.put("stage", stage).put("result", result.toString())
        val start = SystemClock.elapsedRealtime(); var seen = false
        while (SystemClock.elapsedRealtime() - start < 900) {
            main { if (rig(space)!!.entity("SeedCore")!!.enabled && "SeedCore" in rig(space)!!.timelineKeys) seen = true }
            SystemClock.sleep(30)
        }
        capture(space, "D21-real-claim-900ms", settleMs = 0)
        SystemClock.sleep(3000)
        val seq1 = com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.events.value?.sequence ?: 0L
        val repeat = controller.claim(stage)
        SystemClock.sleep(800)
        val seq2 = com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations.events.value?.sequence ?: 0L
        r.put("seedSeen", seen).put("eventsAfterGrant", seq1 - seq0).put("repeat", repeat.toString()).put("eventsAfterRepeat", seq2 - seq1)
            .put("afterFrame", main { RuneVfxDiagnostics.lastFrame?.toString() })
        if (result !is com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted) errors.put("real claim not granted: $result")
        if (!seen) errors.put("real claim: seed not shown")
        if (seq1 - seq0 != 1L) errors.put("real claim: ${seq1 - seq0} celebration events")
        if (seq2 != seq1) errors.put("repeat claim emitted a celebration")
        if (main { rig(space)!!.entity("Halo")!!.enabled || (rig(space)!!.seedReadback()?.first ?: 0f) > 0.01f }) errors.put("real claim: halo/seed still visible after")
        val latency = main { RuneVfxDiagnostics.lastSeedLatency[space] }.orEmpty()
        r.put("latency", latency)
        if (!latency.contains("fromHover=true")) errors.put("real claim: celebration did not start from the hover ($latency)")
        val hoverAfter = hoverState(space).also { expectNoHover(space, "after claim", it) }
        r.put("hoverAfter", hoverAfter)
        if (hoverAfter.optInt("hoverStarts") != hoverBefore.optInt("hoverStarts")) errors.put("real claim: hover re-entered after the claim")
        capture(space, "D22-after-claim")
        r
    }

    // ---------------------------------------------------------------- hover (2026-11-15 redesign)
    private fun hoverState(space: String): JSONObject = main {
        val rig = rig(space) ?: return@main JSONObject().put("rig", false)
        val rb = rig.seedReadback()
        JSONObject().put("rig", true).put("orb", rig.orbMode).put("synced", rig.hoverSynced)
            .put("op", (rb?.first ?: -1f).toDouble()).put("sc", (rb?.second ?: -1f).toDouble())
            .put("z", rig.seedPivots.second.transform().position.z.toDouble()).put("bobY", rig.seedBobber.transform().position.y.toDouble())
            .put("hoverStarts", RuneVfxDiagnostics.hoverStarts[space]?.get() ?: 0).put("celebrations", RuneVfxDiagnostics.celebrations[space]?.get() ?: 0)
            .put("tweens", rig.tweenRanges.keys.toString()).put("timelines", rig.timelineKeys.toString())
            .put("status", com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus.ready.value[space])
            .put("seedCoreEntities", countNamed(rig.root, "MagicTreeRune_SeedCore"))
    }

    private fun countNamed(e: Entity, name: String): Int = (if (e.getName() == name) 1 else 0) + e.getChildren().sumOf { countNamed(it, name) }

    /** Readback refreshes about once per second on the emulator, so only the state is required when [readback] is false. */
    private fun expectHover(space: String, label: String, s: JSONObject, readback: Boolean = true) {
        if (s.optString("orb") != "Hover") errors.put("$space $label: orb ${s.optString("orb")}, expected Hover")
        if (!s.optBoolean("synced")) errors.put("$space $label: hover loops not started with the halo breath")
        if (s.optInt("seedCoreEntities", 1) != 1) errors.put("$space $label: ${s.optInt("seedCoreEntities")} seed orbs")
        if (readback && (s.optDouble("op") < 0.5 || kotlin.math.abs(s.optDouble("sc") - 1.0) > 0.05)) errors.put("$space $label: hover not visible by readback $s")
        if (readback && kotlin.math.abs(s.optDouble("z") - com.ivory.magicgardenspatial.ui.magictree.RuneSeedMotion.HOVER_Z_M) > 0.002) errors.put("$space $label: hover not in the hollow $s")
    }

    private fun expectNoHover(space: String, label: String, s: JSONObject) {
        if (s.optBoolean("rig") && s.optString("orb") != "Idle") errors.put("$space $label: orb ${s.optString("orb")}, expected Idle")
        if (s.optBoolean("rig") && s.optDouble("op") > 0.01) errors.put("$space $label: seed still visible by readback $s")
    }

    /** The bob loop: native pivot readback over 4 s (refreshes ~1/s; the bob period is 2.4 s). */
    private fun bobSamples(space: String): JSONObject {
        val ys = mutableListOf<Double>()
        val t0 = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() - t0 < 4000) { ys += main { rig(space)!!.seedBobber.transform().position.y.toDouble() }; SystemClock.sleep(100) }
        val spread = (ys.maxOrNull() ?: 0.0) - (ys.minOrNull() ?: 0.0)
        val limit = com.ivory.magicgardenspatial.ui.magictree.RuneSeedMotion.BOB_M + 0.0005
        if (spread < 0.004) errors.put("$space: hover bob not moving (spread ${"%.4f".format(spread)} m)")
        if (ys.any { kotlin.math.abs(it) > limit }) errors.put("$space: hover bob outside +/-8 mm")
        return JSONObject().put("spreadM", spread).put("minM", ys.minOrNull()).put("maxM", ys.maxOrNull()).put("samples", ys.size)
    }

    private fun fillToReady(): String? {
        val rewards = main { (app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.rewards }
        var guard = 0
        while (rewards.state.value.bottle?.awaitingRewardClaim != true && rewards.state.value.currentStage != null && guard++ < 12)
            rewards.accept(com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.TaskCompleted("rune-hover-$guard-${SystemClock.uptimeMillis()}"))
        return rewards.state.value.currentStage?.id?.takeIf { rewards.state.value.bottle?.awaitingRewardClaim == true }
    }

    /**
     * Hover restore, process 1 ([NewPlayerUiProfileRunner]): no hover before Ready; one hover at Ready in Shared,
     * in Full after a switch (Shared shows none), and exactly one new hover back in Shared. Leaves the new-player
     * cache profile Ready and unclaimed for process 2. Ends with the bounds check (it toggles the rig root).
     */
    @Test fun phaseDHoverRestorePhase1() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-new-")) { "Run only under NewPlayerUiProfileRunner" }
        // 5B revision: a new player's tree starts Ready with the To-Do Tree gift. This probe is about the
        // ledger's Ready hover, so mark the gift as delivered first (guide flag only, isolated profile).
        kotlinx.coroutines.runBlocking {
            (app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.onboarding
                .update { it.copy(todoSeedPlanted = true) }
        }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(2000)
            out.put("sharedBeforeReady", hoverState("Shared").also { expectNoHover("Shared", "before Ready", it) })
            val stage = fillToReady()
            out.put("stage", stage); if (stage == null) errors.put("could not reach Ready")
            SystemClock.sleep(2500)
            val s1 = hoverState("Shared").also { expectHover("Shared", "Ready", it) }
            out.put("sharedReady", s1).put("sharedBob", bobSamples("Shared")).put("idle", idleWrites())
            if (s1.optInt("hoverStarts") != 1) errors.put("Shared: ${s1.optInt("hoverStarts")} hover starts at Ready")
            capture("Shared", "H01-shared-ready-hover")
            click("Enter Garden")
            await("Full rune VFX", 150_000) { main { rig("Full") != null } }
            SystemClock.sleep(2500)
            val f = hoverState("Full").also { expectHover("Full", "Ready after switch", it) }
            out.put("full", f).put("fullInspect", inspect("Full")).put("sharedWhileFull", hoverState("Shared"))
            if (f.optInt("hoverStarts") != 1) errors.put("Full: ${f.optInt("hoverStarts")} hover starts")
            hoverState("Shared").let { if (it.optBoolean("rig") && it.optString("orb") != "Idle") errors.put("Shared hover left running in Full $it") }
            capture("Full", "H02-full-ready-hover")
            click("Back to Workspace")
            await("Back in Shared", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 && rig("Full") == null && rig("Shared") != null } }
            SystemClock.sleep(2500)
            val s2 = hoverState("Shared").also { expectHover("Shared", "Ready after return", it) }
            out.put("sharedAfterReturn", s2).put("sharedInspect", inspect("Shared")).put("counts", counts())
            if (s2.optInt("hoverStarts") != 2) errors.put("Shared: ${s2.optInt("hoverStarts")} hover starts after one return (expected 2)")
            if (s2.optInt("celebrations") != 0 || f.optInt("celebrations") != 0) errors.put("a celebration played without a claim")
            if (main { RuneVfxDiagnostics.live.get() } != 1) errors.put("live rigs ${main { RuneVfxDiagnostics.live.get() }}")
            out.put("sharedBoundsWhileHovering", bounds("Shared"))
        } finally {
            out.put("errors", errors)
            File(app.getExternalFilesDir(null), "rune-vfx-hover-restore-1.json").writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_DONE hover1 errors=${errors.length()}")
        }
        assertTrue("Hover restore phase 1 errors: $errors", errors.length() == 0)
    }

    /**
     * Hover restore, process 2 ([ResumeNewPlayerUiProfileRunner], same cache profile, new process): the hover
     * restores once with no replayed celebration; a real Granted claim plays from the hover once; nothing stays
     * afterwards in either space; the repeat claim plays nothing.
     */
    @Test fun phaseDHoverRestorePhase2() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-new-")) { "Run only under ResumeNewPlayerUiProfileRunner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            SystemClock.sleep(2500)
            val s = hoverState("Shared").also { expectHover("Shared", "restored after restart", it) }
            out.put("restored", s)
            if (s.optInt("hoverStarts") != 1 || s.optInt("celebrations") != 0) errors.put("restart: hoverStarts=${s.optInt("hoverStarts")} celebrations=${s.optInt("celebrations")}")
            capture("Shared", "H03-restart-hover")
            out.put("realClaim", realClaim("Shared"))
            if (main { RuneVfxDiagnostics.celebrations["Shared"]?.get() ?: 0 } != 1) errors.put("restart: celebrations ${main { RuneVfxDiagnostics.celebrations["Shared"]?.get() }}")
            click("Enter Garden")
            await("Full rune VFX", 150_000) { main { rig("Full") != null } }
            SystemClock.sleep(2500)
            val f = hoverState("Full").also { expectNoHover("Full", "after claim", it) }
            out.put("fullAfterClaim", f)
            if (f.optInt("hoverStarts") != 0 || f.optInt("celebrations") != 0) errors.put("Full after claim: hoverStarts=${f.optInt("hoverStarts")} celebrations=${f.optInt("celebrations")}")
            click("Back to Workspace")
            await("Back in Shared", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 && rig("Full") == null && rig("Shared") != null } }
            SystemClock.sleep(2000)
            out.put("sharedAfterReturn", hoverState("Shared").also { expectNoHover("Shared", "after claim and return", it) }).put("counts", counts())
        } finally {
            out.put("errors", errors)
            File(app.getExternalFilesDir(null), "rune-vfx-hover-restore-2.json").writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_DONE hover2 errors=${errors.length()}")
        }
        assertTrue("Hover restore phase 2 errors: $errors", errors.length() == 0)
    }

    /**
     * Read-only occlusion report (no pointer/camera input): HMD pose at Full entry, Stage-local plant
     * bounds and the ring centre, and which plant bounds the eye-to-ring segment crosses.
     */
    @Test fun fullDefaultViewOcclusionReport() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        val r = JSONObject()
        var hmd: com.pico.spatial.tracking.hmd.HMDTrackingProvider? = null
        try {
            await("Shared rune VFX", 120_000) { main { rig("Shared") != null } }
            click("Enter Garden")
            await("Full rune VFX", 150_000) { main { rig("Full") != null } }
            SystemClock.sleep(2000)
            var eye: FloatArray? = null
            val listener = com.pico.spatial.tracking.DataProvider.DataListener<com.pico.spatial.tracking.hmd.HMDTrackingData> { d ->
                val p = d.hmdPose.position; val q = d.hmdPose.rotation
                eye = floatArrayOf(p.x, p.y, p.z, q.x, q.y, q.z, q.w)
            }
            main { hmd = com.pico.spatial.tracking.hmd.HMDTrackingProvider().also { it.addListener(listener); it.start() } }
            await("HMD pose", 10_000) { eye != null }
            main { hmd?.let { runCatching { it.removeListener(listener) }; runCatching { it.stop() } }; hmd = null }
            val e = eye!!
            r.put("hmdPosition", JSONArray(e.take(3).map { it.toDouble() })).put("hmdRotation", JSONArray(e.drop(3).map { it.toDouble() }))
            main {
                val owner = SpaceVisualDiagnostics.roots.values.filter { it.space == VisualSpace.Full }.mapNotNull { it.entity.get() }
                    .firstOrNull { it.getName() == "RoomGardenSessionRoot" } ?: error("Full session root missing")
                val ownerWorld = owner.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO, null)
                r.put("sessionRootWorld", ownerWorld.toString())
                val ring = rig("Full")!!.root.convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO, owner)
                r.put("ringCenterStage", ring.toString())
                val eyeStage = owner.convertPositionFrom(com.pico.spatial.core.math.Vector3(e[0], e[1], e[2]), null)
                r.put("eyeStage", eyeStage.toString())
                val plants = JSONObject()
                fun visit(x: Entity) {
                    val n = x.getName()
                    if (n.startsWith("MagicTree_") || n.startsWith("TomatoClock") || n.startsWith("TodoTree") || n.startsWith("Tomato") || n.startsWith("Todo")) {
                        val b = x.getVisualBounds(owner, true, true)
                        if (b.max.x >= b.min.x) {
                            // Slab test: does the eye->ring segment cross this box?
                            var t0 = 0f; var t1 = 1f
                            val o = floatArrayOf(eyeStage.x, eyeStage.y, eyeStage.z)
                            val d = floatArrayOf(ring.x - eyeStage.x, ring.y - eyeStage.y, ring.z - eyeStage.z)
                            val mn = floatArrayOf(b.min.x, b.min.y, b.min.z); val mx = floatArrayOf(b.max.x, b.max.y, b.max.z)
                            var hit = true
                            for (k in 0..2) {
                                if (kotlin.math.abs(d[k]) < 1e-6f) { if (o[k] < mn[k] || o[k] > mx[k]) hit = false }
                                else { val a = (mn[k] - o[k]) / d[k]; val c = (mx[k] - o[k]) / d[k]; t0 = maxOf(t0, minOf(a, c)); t1 = minOf(t1, maxOf(a, c)) }
                            }
                            val crosses = hit && t0 <= t1
                            plants.put(n, JSONObject().put("bounds", b.toString()).put("eyeToRingCrosses", crosses).put("tEnter", t0.toDouble())
                                .put("eyeInside", b.min.x <= eyeStage.x && eyeStage.x <= b.max.x && b.min.y <= eyeStage.y && eyeStage.y <= b.max.y && b.min.z <= eyeStage.z && eyeStage.z <= b.max.z))
                            return
                        }
                    }
                    x.getChildren().forEach(::visit)
                }
                visit(owner)
                r.put("plants", plants)
            }
            capture("Full", "50-default-view-occlusion")
        } finally {
            main { hmd?.let { runCatching { it.stop() } } }
            out.put("occlusion", r).put("errors", errors)
            val target = File(app.getExternalFilesDir(null), "rune-vfx-occlusion-result.json")
            target.writeText(out.toString(2))
            Log.i(tag, "RUNE_QA_OCCLUSION $r")
        }
    }

    // ---------------------------------------------------------------- checks
    private fun rig(space: String): MagicTreeRuneVfx? = RuneVfxDiagnostics.rigs[space]?.get()?.takeIf { !it.isClosed }

    private fun counts() = main {
        JSONObject().put("live", RuneVfxDiagnostics.live.get()).put("created", RuneVfxDiagnostics.created.get())
            .put("closed", RuneVfxDiagnostics.closed.get()).put("failures", RuneVfxDiagnostics.failures.get())
            .put("templateRefs", RuneVfxTemplates.references).put("templateLoads", RuneVfxTemplates.loads).put("templateCloses", RuneVfxTemplates.closes)
            .put("poolSpare", com.ivory.magicgardenspatial.content.RuneMeshPool.size).put("poolPrewarmed", com.ivory.magicgardenspatial.content.RuneMeshPool.prewarmed)
            .put("poolBorrowed", com.ivory.magicgardenspatial.content.RuneMeshPool.borrowed).put("poolClosedSets", com.ivory.magicgardenspatial.content.RuneMeshPool.closedSets)
    }

    private fun treeRoot(space: String): Entity? = if (space == "Shared") GardenInputDiagnostics.scene?.get()?.plantRoot(SpatialObjectType.MAGIC_TREE)
        else SpaceVisualDiagnostics.roots.values.filter { it.space == VisualSpace.Full }.mapNotNull { it.entity.get() }
            .firstNotNullOfOrNull { val n = "MagicTree_${MagicTreeModel.FullId}"; if (it.getName() == n) it else it.findEntity(n) }

    private fun inspect(space: String): JSONObject = main {
        val r = JSONObject()
        val rig = rig(space) ?: run { errors.put("$space: rig missing"); return@main r }
        val tree = treeRoot(space) ?: run { errors.put("$space: tree missing"); return@main r }
        val anchor = tree.findEntity("MagicTreeAnchor_${MagicTreeRuneVfx.ANCHOR}")
        val vfxRoots = anchor?.getChildren()?.filter { it.getName().startsWith("MagicTreeRuneVfx_") } ?: emptyList()
        r.put("vfxRootsUnderAnchor", vfxRoots.size).put("rootParentIsAnchor", rig.root.getParent() === anchor)
        if (vfxRoots.size != 1) errors.put("$space: ${vfxRoots.size} VFX roots under ring anchor")
        // Exactly one VFX subtree anywhere under this tree.
        var total = 0
        fun walk(e: Entity) { if (e.getName().startsWith("MagicTreeRuneVfx_")) total++; e.getChildren().forEach(::walk) }
        walk(tree)
        r.put("vfxRootsUnderTree", total); if (total != 1) errors.put("$space: $total VFX roots under tree")
        val hits = mutableListOf<String>()
        fun scan(e: Entity) {
            if (e.components[CollisionComponent::class.java] != null || e.components[InteractableComponent::class.java] != null) hits += e.getName()
            e.getChildren().forEach(::scan)
        }
        scan(rig.root)
        r.put("hitTestableVfxEntities", JSONArray(hits)); if (hits.isNotEmpty()) errors.put("$space: hit-testable VFX $hits")
        val layers = JSONObject()
        for (name in rig.layerNames) {
            val e = rig.entity(name)!!
            val model = e.components[com.pico.spatial.core.ecs.ModelComponent::class.java]
            layers.put(name, JSONObject().put("enabled", e.enabled).put("hasModel", model != null))
        }
        r.put("layers", layers).put("rootEnabled", rig.root.enabled).put("treeEnabled", tree.enabled).put("usesPooledMeshes", rig.usesPooledMeshes)
        r.put("resourcesValid", resourcesValid(space))
        r.put("lastFrame", RuneVfxDiagnostics.lastFrame?.toString())
        r
    }

    /** Test-only diagnostic: Resource.isValid() is public bytecode but hidden from Kotlin source. */
    private fun resourcesValid(space: String): JSONObject {
        val r = JSONObject()
        val rig = rig(space) ?: return r
        val f = MagicTreeRuneVfx::class.java.getDeclaredField("layers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val layers = f.get(rig) as Map<String, MagicTreeRuneVfx.Layer>
        var allValid = true
        for ((name, l) in layers) {
            val m = valid(l.material); val mesh = valid(l.mesh)
            r.put(name, JSONObject().put("material", m).put("mesh", mesh))
            if (m != true || mesh != true) allValid = false
        }
        if (!allValid) errors.put("$space: invalid VFX resource $r")
        return r.put("allValid", allValid)
    }

    private fun valid(o: Any?): Boolean? = try { o?.javaClass?.getMethod("isValid")?.invoke(o) as? Boolean } catch (_: Throwable) { null }

    /** Tree bounds with the VFX root enabled vs disabled; the ring must not grow the tree's bounds. */
    private fun bounds(space: String): JSONObject = main {
        val r = JSONObject()
        val rig = rig(space) ?: return@main r
        val tree = treeRoot(space) ?: return@main r
        val was = rig.root.enabled
        rig.root.enabled = true
        val on = tree.getVisualBounds(tree, true, true)
        rig.root.enabled = false
        val off = tree.getVisualBounds(tree, true, true)
        rig.root.enabled = was
        val d = listOf(on.min.x - off.min.x, on.min.y - off.min.y, on.min.z - off.min.z, on.max.x - off.max.x, on.max.y - off.max.y, on.max.z - off.max.z)
            .maxOf { kotlin.math.abs(it) }
        r.put("withVfx", on.toString()).put("withoutVfx", off.toString()).put("maxDeltaM", d.toDouble())
        val anchor = tree.findEntity("MagicTreeAnchor_${MagicTreeRuneVfx.ANCHOR}")!!
        r.put("anchorLocal", anchor.transform().position.toString())
        if (d > 0.0001f) errors.put("$space: tree bounds changed by VFX ($d m)")
        r
    }

    /** Idle: no app ECS writes for 2 s once settled. */
    private fun idleWrites(): JSONObject {
        SystemClock.sleep(800)
        val a = main { RuneVfxDiagnostics.writes.get() }
        SystemClock.sleep(2000)
        val b = main { RuneVfxDiagnostics.writes.get() }
        if (a != b) errors.put("idle writes ${b - a}")
        return JSONObject().put("writesDuring2s", b - a)
    }

    private fun profileHashes(): Map<String, String> = app.applicationContext.filesDir.walkTopDown().filter { it.isFile }.associate {
        it.relativeTo(app.applicationContext.filesDir).path to MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { b -> "%02x".format(b) }
    }

    /** D8 preview: drives visual-only states; the isolated profile's bytes must not change. */
    private fun previewSeries(space: String, short: Boolean = false): JSONObject {
        val r = JSONObject()
        val epoch = main { (app.applicationContext as com.ivory.magicgardenspatial.platform.SpatialApplication).developerProfiles.services.value.epoch }
        val before = profileHashes()
        fun step(name: String, block: () -> Unit, expect: RuneVisualKind?, settleMs: Long = 1200) {
            main { block() }
            SystemClock.sleep(settleMs)
            val frame = main { RuneVfxDiagnostics.lastFrame }
            r.put(name, frame?.toString())
            if (expect == RuneVisualKind.Dormant && frame?.lit != null) errors.put("$space $name: dormant shows lit")
            if (expect == RuneVisualKind.Ready && frame?.shimmer != true) errors.put("$space $name: ready without shimmer")
            capture(space, name)
        }
        val styles = if (short) listOf(RuneDormantStyle.WarmWhite) else RuneDormantStyle.entries
        for ((i, s) in styles.withIndex()) {
            val n = "%02d".format(i + 1)
            step("$n-dormant-${s.name}", { RuneVfxPreview.setDormant(s, epoch); RuneVfxPreview.set(RuneVfxPreview.Mode.Dormant, epoch) }, RuneVisualKind.Dormant)
            step("$n-partial35-${s.name}", { RuneVfxPreview.setPartial(0.35, epoch) }, RuneVisualKind.Partial)
        }
        main { RuneVfxPreview.setDormant(com.ivory.magicgardenspatial.ui.magictree.RuneVfxStyle.DefaultDormant, epoch) }
        // Sun-first milestone and a live sweep animation (+1 segment) with writes counted.
        step("20-sun-first", { RuneVfxPreview.set(RuneVfxPreview.Mode.Dormant, epoch) }, RuneVisualKind.Dormant, 600)
        val w0 = main { RuneVfxDiagnostics.writes.get() }
        main { RuneVfxPreview.stepSegment(epoch) }
        SystemClock.sleep(120)
        capture(space, "21-sun-pulse", settleMs = 0)
        SystemClock.sleep(1200)
        val w1 = main { RuneVfxDiagnostics.writes.get() }
        SystemClock.sleep(1500)
        val w2 = main { RuneVfxDiagnostics.writes.get() }
        r.put("animationWrites", w1 - w0).put("writesAfterSettle", w2 - w1)
        if (w1 - w0 <= 0) errors.put("$space: animation made no writes")
        if (w2 != w1) errors.put("$space: writes continued after settle (${w2 - w1})")
        capture(space, "22-after-one-segment")
        if (!short) {
            step("30-ready", { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }, RuneVisualKind.Ready, 1500)
            step("31-complete", { RuneVfxPreview.set(RuneVfxPreview.Mode.Complete, epoch) }, RuneVisualKind.Complete)
            step("32-unavailable", { RuneVfxPreview.setPartial(0.35, epoch); RuneVfxPreview.set(RuneVfxPreview.Mode.Unavailable, epoch) }, RuneVisualKind.Unavailable)
        } else step("30-ready", { RuneVfxPreview.set(RuneVfxPreview.Mode.Ready, epoch) }, RuneVisualKind.Ready, 1500)
        step("40-live", { RuneVfxPreview.reset() }, null)
        val after = profileHashes()
        val changed = (before.keys + after.keys).filter { before[it] != after[it] }
        r.put("profileFilesChanged", JSONArray(changed)).put("profileFiles", before.size)
        // Progression/task/Ivy bytes are the D8 contract; other changes are reported for review.
        val guarded = changed.filter { it.contains("progression") || it.contains("todo-tasks") || it.contains("ivy-strokes") || it.contains("pomodoro") }
        if (guarded.isNotEmpty()) errors.put("$space: preview changed guarded profile files $guarded")
        return r
    }

    // ---------------------------------------------------------------- host capture handshake
    private fun capture(space: String, name: String, settleMs: Long = 300) {
        if (!captures) return
        SystemClock.sleep(settleMs)
        val id = "$space-$name"
        val dir = File(app.cacheDir, "rune-phase-c").apply { mkdirs() }
        File(dir, "ack.txt").delete()
        File(dir, "request.txt").writeText(id)
        Log.i(tag, "RUNE_QA_CAPTURE id=$id")
        val end = SystemClock.elapsedRealtime() + 300_000
        while (SystemClock.elapsedRealtime() < end) {
            if (File(dir, "ack.txt").let { it.exists() && it.readText().trim() == id }) return
            SystemClock.sleep(150)
        }
        errors.put("capture ack timeout $id")
    }

    // ---------------------------------------------------------------- helpers
    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        inst.runOnMainSync { result = runCatching(block) }
        return result!!.getOrElse { e -> errors.put(e.toString()); Log.e(tag, "RUNE_QA_ERROR", e); throw e }
    }

    private fun await(message: String, timeout: Long, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) { if (condition()) return; SystemClock.sleep(100) }
        errors.put("timeout: $message"); fail(message)
    }

    /** Semantics OnClick on the existing navigation buttons (same route as earlier lifecycle tests). */
    private fun click(label: String) {
        await("Navigation $label", 90_000) {
            var clicked = false
            inst.runOnMainSync {
                fun node(n: SemanticsNode): Boolean {
                    val match = (n.config.getOrElseNullable(SemanticsProperties.Text) { null } ?: emptyList()).any { it.text == label }
                    if (match && n.config.contains(SemanticsActions.OnClick)) return n.config[SemanticsActions.OnClick].action?.invoke() == true
                    return n.children.any(::node)
                }
                fun view(v: View): Boolean {
                    if (v is ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                    return v is ViewGroup && (0 until v.childCount).any { view(v.getChildAt(it)) }
                }
                clicked = WindowInspector.getGlobalWindowViews().any(::view)
            }
            clicked
        }
    }
}
