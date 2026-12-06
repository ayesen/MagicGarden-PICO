package com.ivory.magicgardenspatial.content

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.roomgarden.FullHead
import com.ivory.magicgardenspatial.content.roomgarden.PanelFacingHold
import com.ivory.magicgardenspatial.content.roomgarden.quat
import com.ivory.magicgardenspatial.domain.model.PanelFacing
import com.ivory.magicgardenspatial.domain.model.PotTransform
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.ui.hud.SystemButtonSpec
import com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics
import com.ivory.magicgardenspatial.ui.hud.SystemMenuSpec
import com.ivory.magicgardenspatial.ui.hud.SystemMenuToggle
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D
import kotlin.math.abs

/**
 * v1.1: the small floating system button of one space and the compact menu it opens. An independent
 * attachment owner (the pattern of the DEV panel owner): its own frame, its own mode lease.
 *
 * A native target in front of the button face takes the controller ray: a tap toggles the menu, a grab moves
 * the button. Only the button's position is saved ([save]); the menu follows the button and is never dragged.
 * It writes nothing else: no task, timer, reward, plant or Ivy data.
 *
 * Direction: never saved. In the garden the button, its target and its menu turn to the player's head when
 * they are shown and whenever the button is moved ([PanelFacing]). The Workspace has no head tracking: there
 * they face the front of the volume.
 */
internal class SystemButtonScene(private val full: Boolean, private val save: (PotTransform) -> Unit,
    private val modeOwner: SpaceEntityOwner? = null, private val changed: (Boolean) -> Unit = {}) {
    private val space = if (full) "Full" else "Shared"
    private var modeLease: com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease? = null
    private var frame: Entity? = null
    private var button: Entity? = null
    private var menu: Entity? = null
    private var target: Entity? = null
    private var content: SpatialViewContent? = null
    @Volatile private var position: PotVector? = null
    // Diagnostics read from other threads: plain values refreshed on the main thread, never an entity read.
    @Volatile private var statShown = false
    @Volatile private var statMenu = false
    @Volatile private var statNative = false
    @Volatile private var statCentre: PotVector? = null
    private var presented = false
    private var allowMenu = true
    private val toggle = SystemMenuToggle()
    private var lastDragEnd = Long.MIN_VALUE / 2
    private var reported: String? = null
    var dragging = false; private set
    val open get() = toggle.open || SystemMenuDiagnostics.pinOpen
    /** Test/diagnostic only: whether the host currently draws the red "new item" dot on the button. */
    var dotShown: () -> Boolean = { false }
    val placed get() = position != null
    /** Where the button is (its frame's metres), or null before it is placed. */
    val place: PotVector? get() = position
    private val facing = PanelFacingHold()
    private var headFallback: PotVector? = null
    /** Garden only: where the player is assumed to be when there is no head sample (owner metres). */
    fun setHeadFallback(head: PotVector?) { headFallback = head }
    /** Test/diagnostic: the button canvas and the turn last applied to it. */
    val buttonEntity get() = button
    val turn: PanelFacing.Turn get() = facing.turn

    /** Puts the button, its target and its menu at [p], all turned the same way; the menu keeps its place relative to the button's face. */
    private fun pose(p: PotVector, shown: Boolean) {
        val at = Vector3(p.x, p.y, p.z)
        val centre = menuCentre()
        if (!full) {
            button?.transform()?.setPosition(at)?.setQuaternion(Quat.identity())
            target?.transform()?.setPosition(Vector3(p.x, p.y, p.z + SystemButtonSpec.FRONT_M))?.setQuaternion(Quat.identity())
            centre?.let { statCentre = it; menu?.transform()?.setPosition(Vector3(it.x, it.y, it.z))?.setQuaternion(Quat.identity()) }
            return
        }
        val towards = facing.update(at, shown, FullHead.inFrameOf(frame, headFallback))
        val q = towards.quat(); val r = towards.rotation
        button?.transform()?.setPosition(at)?.setQuaternion(q)
        target?.transform()?.setPosition(at + r.turn(Vector3(0f, 0f, SystemButtonSpec.FRONT_M)))?.setQuaternion(q)
        centre?.let {
            val m = at + r.turn(Vector3(it.x - p.x, it.y - p.y, it.z - p.z))
            statCentre = PotVector(m.x, m.y, m.z); menu?.transform()?.setPosition(m)?.setQuaternion(q)
        }
    }

    /** [register] excludes an entity from plant gestures (the scene's panel list); it may re-parent the entity. */
    fun create(content: SpatialViewContent, button: Entity?, menu: Entity?, register: (Entity) -> Unit) {
        check(frame == null)
        this.content = content
        val diameter = SystemButtonSpec.diameter(full)
        val hit = Entity().apply {
            setName(space + "SystemButtonTarget"); enabled = false
            components.set(InteractableComponent())
            components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(Vector3(diameter * 0.86f, diameter * 0.86f, SystemButtonSpec.DEPTH_M))),
                physicsMaterial = PhysicsMaterialResource()))
        }
        // Round 8: the target itself has nothing to light up (the star is a UI panel), so it carries a thin rim just
        // behind the star, a little wider than it; the system's hover highlight shows on that rim.
        runCatching {
            val rim = com.pico.spatial.core.ecs.ModelEntity(com.pico.spatial.core.ecs.resource.MeshResource.createCylinder(0.001f, diameter * 0.54f),
                com.pico.spatial.core.ecs.resource.UnlitMaterial.create(com.pico.spatial.core.ecs.resource.BlendingMode.TRANSPARENT).apply {
                    setBaseColor(com.pico.spatial.core.math.Color4(1f, 0.96f, 0.84f, 1f)); setOpacity(0.25f) })
            rim.setName(space + "SystemButtonRim")
            rim.transform().setPosition(Vector3(0f, 0f, -SystemButtonSpec.DEPTH_M)).setQuaternion(com.pico.spatial.core.math.Quat(0.70710677f, 0f, 0f, 0.70710677f))
            hit.addChild(rim)
        }.onFailure { Log.w("MagicGardenInput", "SYSTEM_BUTTON_RIM_FAILED", it) }
        HoverMark.on(hit)
        listOfNotNull(button, menu, hit).forEach(register)
        val owner = Entity().apply { setName(space + "SystemButtonOwner") }
        modeLease = modeOwner?.register(owner)
        content.addEntity(owner)
        listOfNotNull(button, menu, hit).forEach { it.getParent()?.removeChild(it); owner.addChild(it); it.enabled = false }
        button?.setName(space + "SystemButton"); menu?.setName(space + "SystemMenu")
        frame = owner; this.button = button; this.menu = menu; target = hit
        SystemMenuDiagnostics.entries[space] = SystemMenuDiagnostics.Entry(
            shown = { statShown }, position = { position },
            menuShown = { statMenu }, menuCentre = { statCentre },
            open = { open }, dot = { dotShown() }, tap = { tap("diagnostic") },
            dragBy = { d -> moveBy(Vector3(d.x, d.y, d.z)); finishMove() }, native = { statNative })
        Log.i(TAG, "SYSTEM_BUTTON_CREATED space=$space button=${button?.id} menu=${menu?.id} target=${hit.id}")
    }

    private fun half(): PotVector? {
        if (full) return null
        val owner = frame ?: return null
        val corner = content?.convertPosition(Vector3.ZERO, ViewCoordinateSpace.Local, owner) ?: return null
        return PotVector(abs(corner.x), abs(corner.y), abs(corner.z))
    }

    /** Headset round: the garden button's default place; a moved button may be about as far from the head as this, not further. */
    private var defaultPlace: PotVector? = null
    private fun head(): PotVector? = FullHead.inFrameOf(frame, headFallback)
    private fun constrain(p: PotVector): PotVector? =
        // Round 7: in the garden the button may be anywhere round the player (it is brought in front of them wherever
        // they look), within their reach; it was held to the space ahead of the Stage's origin.
        if (full) SystemButtonSpec.constrainRoaming(p)?.let { com.ivory.magicgardenspatial.domain.model.PanelReach.clamp(it, head(), defaultPlace) }
        else half()?.let { SystemButtonSpec.constrainShared(p, it) }

    /** Once per scene: the saved place, else [fallback] (the default). A default is not saved until the player moves it. */
    fun place(saved: PotTransform?, fallback: PotVector?) {
        if (position != null || modeLease?.registered == false) return
        val default = fallback ?: half()?.let(SystemButtonSpec::sharedDefault)
        if (full) defaultPlace = default
        // Headset round: a saved place that is not a number, or that the player cannot reach, is not used.
        val kept = saved?.position?.takeIf { p ->
            val ok = if (full) !com.ivory.magicgardenspatial.domain.model.PanelReach.lost(p, head(), default)
                else com.ivory.magicgardenspatial.domain.model.PanelReach.finite(p)
            if (!ok) { PanelDragDiagnostics.recoveries.incrementAndGet(); Log.w(TAG, "PANEL_RECOVERED space=$space type=SystemButton reason=${if (com.ivory.magicgardenspatial.domain.model.PanelReach.finite(p)) "out_of_reach" else "not_finite"} place=$p head=${head()}") }
            ok
        }
        val wanted = kept ?: default ?: return
        position = constrain(wanted) ?: default?.let { constrain(it) } ?: return
        Log.i(TAG, "SYSTEM_BUTTON_PLACED space=$space source=${if (kept == null) "default" else "saved"} position=$position")
    }

    /** An unsaved, unmoved button follows a better default (the measured eye height in the garden). */
    fun moveDefault(next: PotVector) { if (!dragging) { if (full) defaultPlace = next; constrain(next)?.let { position = it } } }

    /**
     * Round 7: the button (and its menu) is put at [next], in front of the player: on entering the garden and when
     * the player calls it with the thumbstick. Not saved; it is the default place from now on. False when refused.
     */
    fun bring(next: PotVector): Boolean {
        if (!full || modeLease?.registered == false) return false
        release()
        val at = SystemButtonSpec.constrainRoaming(next) ?: return false
        defaultPlace = at; position = at
        pose(at, presented)
        Log.i(TAG, "SYSTEM_BUTTON_BROUGHT space=$space position=$at")
        return true
    }
    /** Round 7: the open menu follows the view: the button is put at [next] (display only, not saved). */
    fun follow(next: PotVector) {
        if (!full || dragging) return
        val at = SystemButtonSpec.constrainRoaming(next) ?: return
        position = at; pose(at, presented)
    }
    /** Round 7: opens the menu (the thumbstick call). Nothing when it is open, not shown or not allowed. */
    fun open(source: String) {
        if (!presented || dragging || !allowMenu || toggle.open || SystemMenuDiagnostics.pinOpen) return
        if (toggle.tap(SystemClock.uptimeMillis())) { Log.i(TAG, "SYSTEM_MENU space=$space open=true source=$source"); changed(true) }
    }

    private fun menuCentre(): PotVector? {
        val p = position ?: return null
        return SystemMenuSpec.centre(p, SystemButtonSpec.diameter(full), SystemMenuSpec.width(full), half())
    }

    /**
     * Applies the current state to the entities (also after the SDK re-created an attachment). [visible] =
     * this space is shown and the button may be used; [menuAllowed] false closes and hides the menu (an Ivy
     * tool or a placing mode is active).
     */
    fun sync(buttonScale: Float, menuScale: Float, visible: Boolean, menuAllowed: Boolean = true,
        button: Entity? = this.button, menu: Entity? = this.menu) {
        if (modeLease?.registered == false) return
        val owner = frame ?: return
        fun bind(previous: Entity?, current: Entity?): Entity? {
            if (current == null) return previous
            if (previous !== current && previous?.getParent() === owner) { previous.enabled = false; owner.removeChild(previous) }
            if (current.getParent() !== owner) { current.getParent()?.removeChild(current); owner.addChild(current) }
            return current
        }
        this.button = bind(this.button, button); this.menu = bind(this.menu, menu)
        allowMenu = menuAllowed
        if (!menuAllowed && toggle.open) { toggle.close(); changed(false) }
        presented = visible && modeLease?.visible != false
        val p = position
        val shown = presented && p != null
        owner.enabled = presented
        if (!presented && dragging) finishMove()
        this.button?.apply {
            if (p != null) transform().setScaleVector(Vector3(buttonScale, buttonScale, buttonScale))
            enabled = shown
        }
        target?.enabled = shown
        val centre = menuCentre()
        this.menu?.apply {
            if (centre != null) transform().setScaleVector(Vector3(menuScale, menuScale, menuScale))
            enabled = shown && open && centre != null
        }
        statCentre = centre
        if (p != null) pose(p, shown)
        if (!full) {
            // The Workspace diagnostics that described the old menu now describe the system button.
            val volume = half()
            com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.native = com.ivory.magicgardenspatial.ui.hud.HudNativeStatus(
                created = true, attached = this.button?.getParent() === owner, inScene = owner.scene != null && this.button?.scene != null,
                enabled = shown && this.button?.enabled == true, insideVolume = p != null && volume != null && SystemButtonSpec.constrainShared(p, volume) == p,
                correctScale = true, forwardFacing = true, synchronized = true, position = p ?: PotVector(), half = volume ?: PotVector(),
                widthMeters = SystemButtonSpec.SHARED_M, heightMeters = SystemButtonSpec.SHARED_M)
        }
        statShown = shown && this.button?.enabled == true; statNative = target?.enabled == true
        statMenu = this.menu?.enabled == true && owner.enabled
        val line = "space=$space shown=$shown open=$open position=$p menu=$centre"
        if (line != reported) { reported = line; Log.i(TAG, "SYSTEM_BUTTON $line") }
    }

    fun isHit(hit: Entity?): Boolean = presented && hit != null && hit == target && target?.enabled == true

    /** A tap on the button (native target, or the face's click). Ignored right after a grab and while one is active. */
    fun tap(source: String) {
        val now = SystemClock.uptimeMillis()
        if (!presented || dragging || now - lastDragEnd < SystemButtonSpec.TAP_DEBOUNCE_MS) return
        if (!allowMenu && !toggle.open) return
        if (SystemMenuDiagnostics.pinOpen) return
        val before = toggle.open
        val after = toggle.tap(now)
        if (after != before) {
            SystemMenuDiagnostics.taps.incrementAndGet()
            Log.i(TAG, "SYSTEM_MENU space=$space open=$after source=$source")
            changed(after)
        }
    }

    fun close(reason: String) {
        if (!toggle.open) return
        toggle.close(); Log.i(TAG, "SYSTEM_MENU space=$space open=false source=$reason"); changed(false)
    }

    fun start(hit: Entity?) { dragging = isHit(hit); if (dragging) Log.i(TAG, "SYSTEM_BUTTON_DRAG_START space=$space") }

    fun drag(amount: Offset3D) {
        if (!dragging) return
        val owner = frame ?: return
        val converter = content ?: return
        val delta = converter.convertPosition(Vector3(amount.x, amount.y, amount.z), ViewCoordinateSpace.Global, owner) -
            converter.convertPosition(Vector3.ZERO, ViewCoordinateSpace.Global, owner)
        moveBy(delta)
    }

    private fun moveBy(delta: Vector3) {
        val p = position ?: return
        val next = constrain(PotVector(p.x + delta.x, p.y + delta.y, p.z + delta.z)) ?: return
        if (next == p) return
        position = next
        SystemMenuDiagnostics.moves.incrementAndGet()
        pose(next, presented) // In the garden the button keeps turning to the head while it is moved.
    }

    private fun finishMove() {
        dragging = false; lastDragEnd = SystemClock.uptimeMillis()
        position?.let { save(PotTransform(it)); Log.i(TAG, "SYSTEM_BUTTON_DRAG_END space=$space position=$it") }
    }

    fun release() { if (dragging) finishMove() }

    /** "Reset layout": back to [fallback] (the default place), saved like a drag. */
    fun reset(fallback: PotVector?) {
        release()
        if (full && fallback != null) defaultPlace = fallback
        val next = constrain(fallback ?: half()?.let(SystemButtonSpec::sharedDefault) ?: return) ?: return
        position = next; save(PotTransform(next))
        pose(next, presented)
        Log.i(TAG, "SYSTEM_BUTTON_RESET space=$space position=$next")
    }

    fun destroy() {
        release()
        SystemMenuDiagnostics.entries.remove(space)
        statShown = false; statMenu = false; statNative = false
        if (!full) com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics.native = com.ivory.magicgardenspatial.ui.hud.HudNativeStatus()
        modeOwner?.release(frame, modeLease); modeLease = null
        // The SDK owns the attachment canvases: detach them before the frame is destroyed.
        listOfNotNull(button, menu).forEach { if (it.getParent() === frame) { it.enabled = false; frame?.removeChild(it) } }
        frame?.destroy(); frame = null; button = null; menu = null; target = null; content = null; position = null; facing.forget()
    }

    private companion object { const val TAG = "MagicGardenInput" }
}
