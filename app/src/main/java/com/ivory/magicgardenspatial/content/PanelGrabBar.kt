package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PanelHover
import com.ivory.magicgardenspatial.ui.designsystem.GardenPalette
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/**
 * v1.1 movable panels: a small native bar just under a panel. The player grabs the bar to move the panel.
 *
 * It is its own entity with its own collider, outside the 2D canvas, so a drag never lands on a button and
 * no canvas layout changes. Hosts register it as a panel, so plant gestures skip it, and place it with
 * [place] every time the panel is placed. It never moves anything itself.
 */
internal class PanelGrabBar(private val name: String, full: Boolean,
    /** The [PanelHover] key of the panel this bar moves (the name of its drag: "Full:Magic", "Shared:Popup", ...). */
    val hoverKey: String) {
    /** Visible bar and (larger) ray target, metres. Full Space panels are seen from further away. */
    val width = if (full) 0.12f else 0.07f
    val height = if (full) 0.010f else 0.006f
    private val targetWidth = if (full) 0.18f else 0.10f
    private val targetHeight = if (full) 0.028f else 0.020f
    private var bar: Entity? = null
    private var mark: Entity? = null
    private var material: UnlitMaterial? = null
    private var closed = false
    private var isHeld = false
    /** 0 = the mark is hidden, 1 = fully shown. The collider is there whenever the panel is. */
    private var level = 0f
    private var tickedAt = 0L

    /** Creates the bar on first use (disabled, without a parent). */
    fun entity(): Entity? {
        if (closed) return null
        bar?.let { return it }
        val rest = GardenPalette.Parchment
        val paint = UnlitMaterial.create().apply { setBaseColor(Color4(rest.red, rest.green, rest.blue, 1f)) }
        val created = Entity().apply {
            setName(name); enabled = false
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(Vector3(targetWidth, targetHeight, DEPTH))),
                physicsMaterial = PhysicsMaterialResource()))
        }
        HoverMark.on(created)
        // The mark starts hidden and fades in with the first tick that finds its panel shown.
        val visual = ModelEntity(MeshResource.createBox(Vector3(width, height, 0.003f)), paint).apply { setName(name + "Mark"); enabled = false }
        created.addChild(visual)
        bar = created; mark = visual; material = paint
        live += this
        Log.i(TAG, "PANEL_BAR_CREATED name=$name entity=${created.id}")
        return created
    }

    /** [position] is the bar centre in [parent] coordinates. A null [parent] keeps the current one. */
    fun place(parent: Entity?, position: Vector3, shown: Boolean, rotation: Quat? = null) {
        val entity = entity() ?: return
        if (parent != null && entity.getParent() !== parent) parent.addChild(entity)
        entity.transform().setPosition(position).setQuaternion(rotation ?: Quat.identity())
        if (entity.enabled != shown) { entity.enabled = shown; Log.i(TAG, "PANEL_BAR name=$name shown=$shown position=$position") }
    }
    fun hide() { bar?.let { if (it.enabled) { it.enabled = false; Log.i(TAG, "PANEL_BAR name=$name shown=false") } } }
    /** The bar is there (its panel is shown). Whether its mark is visible is [revealed]. */
    val shown get() = bar?.enabled == true
    /** Test/diagnostic: how far the mark is shown, 0..1. */
    val revealed: Float get() = if (shown && mark?.enabled == true) level else 0f

    /**
     * Fades the mark towards what [PanelHover] asks for: shown while the ray is on the panel, while the bar is
     * held, and always on a device that reports no hover. Called a few times per second by the screens.
     */
    private fun tick(now: Long) {
        val visual = mark ?: return
        val step = if (tickedAt == 0L) 0f else ((now - tickedAt).coerceIn(0L, 1000L)).toFloat() / PanelHover.FADE_MS
        tickedAt = now
        val target = if (shown && PanelHover.barShown(hoverKey, isHeld, now)) 1f else 0f
        // A bar whose panel is gone has no fade: it is hidden at once (its entity is disabled already).
        val next = if (!shown) 0f else if (target > level) minOf(target, level + step) else maxOf(target, level - step)
        val on = next > 0.02f
        if (next == level && visual.enabled == on) return
        level = next
        if (visual.enabled != on) { visual.enabled = on; Log.i(TAG, "PANEL_BAR_MARK name=$name visible=$on hoverProven=${PanelHover.proven}") }
        // The mark opens from its centre: no material change, so nothing can leave it half transparent.
        if (on) visual.transform().setScaleVector(Vector3(level, 1f, 1f))
    }
    val position: Vector3? get() = bar?.transform()?.position
    fun moveBy(delta: Vector3) { bar?.let { it.transform().setPosition(it.transform().position + delta) } }

    fun isHit(hit: Entity?): Boolean {
        val entity = bar ?: return false
        if (!entity.enabled) return false
        var node = hit
        while (node != null) { if (node === entity) return true; node = node.getParent() }
        return false
    }
    /** Sage while it is held, like the menu's rail. */
    fun held(active: Boolean) {
        isHeld = active
        val c = if (active) GardenPalette.SageGreen else GardenPalette.Parchment
        material?.setBaseColor(Color4(c.red, c.green, c.blue, 1f))
    }
    fun close() {
        closed = true; live -= this
        bar?.let { it.getParent()?.removeChild(it); it.destroy() }
        bar = null; mark = null; material = null
    }

    companion object {
        private const val TAG = "MagicGardenInput"
        const val DEPTH = 0.008f
        /** Bar centre below the panel's bottom edge: the bar hugs the edge, so it reads as that panel's handle. */
        const val DROP = 0.009f
        private val live = java.util.concurrent.CopyOnWriteArraySet<PanelGrabBar>()
        /** Main thread. Fades the mark of every live bar; see [tick]. */
        fun tickAll(now: Long = android.os.SystemClock.uptimeMillis()) {
            for (bar in live) try { bar.tick(now) } catch (e: Exception) { Log.w(TAG, "PANEL_BAR_TICK_FAILED name=${bar.name}", e) }
        }
        /** Test/diagnostic: the live bars by name. */
        fun bars(): Map<String, PanelGrabBar> = live.associateBy { it.name }
        /** In front of the canvas plane, so the bar is never behind its panel. */
        const val FRONT = 0.006f
    }
}

/**
 * One draggable panel in the host's drag stream: the bar that starts the drag, how a drag distance (host
 * metres) moves the panel, and what happens on release. Presses, taps and buttons never pass through here.
 */
internal class PanelDrag(val name: String, private val bar: () -> PanelGrabBar?, private val move: (Vector3) -> Unit, private val end: () -> Unit) {
    var dragging = false; private set
    fun isHit(hit: Entity?) = bar()?.isHit(hit) == true
    fun start(hit: Entity?): Boolean {
        if (dragging || !isHit(hit)) return false
        dragging = true; bar()?.held(true); PanelDragDiagnostics.starts.incrementAndGet()
        Log.i("MagicGardenInput", "PANEL_DRAG_START name=$name")
        return true
    }
    fun drag(delta: Vector3?) {
        if (!dragging || delta == null || !listOf(delta.x, delta.y, delta.z).all(Float::isFinite)) return
        move(delta)
    }
    fun release() {
        if (!dragging) return
        dragging = false; bar()?.held(false)
        end(); Log.i("MagicGardenInput", "PANEL_DRAG_END name=$name")
    }
}

/** Test/diagnostic only. */
internal object PanelDragDiagnostics {
    val starts = java.util.concurrent.atomic.AtomicInteger()
    val resetCount = java.util.concurrent.atomic.AtomicInteger()
    /** Headset round: drags pulled back into the player's reach, panels put back at their default place, drag reports dropped as jumps, unusable plant bounds. */
    val clamps = java.util.concurrent.atomic.AtomicInteger()
    val recoveries = java.util.concurrent.atomic.AtomicInteger()
    val jumps = java.util.concurrent.atomic.AtomicInteger()
    val invalidBounds = java.util.concurrent.atomic.AtomicInteger()
    /** The live hosts' drags by name ("Full:Magic", "Shared:Todo", "Full:Toolbar", "Full:Popup", ...). */
    val drags = java.util.concurrent.ConcurrentHashMap<String, PanelDrag>()
    /** The live hosts' "Reset layout" action by space name. */
    val resets = java.util.concurrent.ConcurrentHashMap<String, () -> Unit>()
}
