package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.roomgarden.FullHead
import com.ivory.magicgardenspatial.content.roomgarden.PanelFacingHold
import com.ivory.magicgardenspatial.content.roomgarden.quat
import com.ivory.magicgardenspatial.domain.model.PanelFacing
import com.ivory.magicgardenspatial.domain.model.PanelOffset
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3

/**
 * v1.1 Inventory: independent owner of the Inventory canvas in Full Space (same attachment-owner pattern as
 * the reward popup). Never a plant: the host registers the canvas as a panel so plant gestures skip it.
 * The canvas is disabled whenever the Inventory is closed, so an empty canvas never intercepts a ray.
 * The player can move it by the bar under it; the host keeps that place until the app closes. Nothing is saved.
 *
 * Direction: never kept and never part of the place. Each time the tray is shown or moved it turns to the
 * player's head ([PanelFacing]): toward the head, leaned toward the eyes, no roll.
 */
internal class InventoryPanelScene(private val modeOwner: SpaceEntityOwner? = null) {
    private var modeLease: com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease? = null
    private var frame: Entity? = null
    private var panel: Entity? = null
    private var reported: String? = null
    val bar = PanelGrabBar("FullInventoryBar", true, "Full:Inventory")
    private var dragOffset = Vector3.ZERO
    private var dragKey: Any? = null
    private var last: Last? = null
    private class Last(val dpToMeters: Float, val visible: Boolean, val place: PotVector?, val key: Any?, val head: PotVector?)
    private val facing = PanelFacingHold()
    /** Test/diagnostic: whether the canvas is enabled, the panel centre last applied (owner metres), its turn and its entity. */
    val shown get() = panel?.enabled == true
    var applied: Vector3? = null; private set
    val turn: PanelFacing.Turn get() = facing.turn
    val entity get() = panel

    fun create(content: SpatialViewContent, panel: Entity?) {
        check(frame == null)
        this.panel = panel
        frame = Entity().apply {
            setName("FullInventoryOwner"); modeLease = modeOwner?.register(this); content.addEntity(this)
            panel?.let { addChild(it); it.setName("InventoryPanel"); it.enabled = false }
        }
    }

    /**
     * [dpToMeters] = metres per dp of the canvas at scale 1. [place] is the Stage-local centre, chosen once per
     * opening by the host. [key] identifies the opening: a new key forgets where the last one was dragged.
     * [fallbackHead] is where the player is assumed to be when there is no head sample (owner metres).
     */
    fun sync(dpToMeters: Float, visible: Boolean, panel: Entity? = this.panel, place: PotVector? = null, key: Any? = null, fallbackHead: PotVector? = null) {
        if (modeLease?.registered == false) return
        val owner = frame ?: return
        if (panel != null && this.panel !== panel) {
            this.panel?.let { if (it.getParent() === owner) { it.enabled = false; owner.removeChild(it) } }
            this.panel = panel
        }
        if (key != dragKey) { dragKey = key; dragOffset = Vector3.ZERO; moved = null }
        @Suppress("NAME_SHADOWING") val place = moved ?: place // Round 7: where the tray followed the view to, in this opening.
        last = Last(dpToMeters, visible, place, key, fallbackHead)
        val current = this.panel ?: return
        if (current.getParent() !== owner) owner.addChild(current)
        val allowed = visible && modeLease?.visible != false
        owner.enabled = allowed
        if (place == null || dpToMeters <= 0 || !dpToMeters.isFinite()) { current.enabled = false; bar.hide(); facing.update(Vector3.ZERO, false, null); return }
        val position = Vector3(place.x + dragOffset.x, place.y + dragOffset.y, place.z + dragOffset.z)
        // Turned to the player's head from where the tray is now, and leaned so its face looks up at the eyes.
        val towards = facing.update(position, allowed, FullHead.inFrameOf(owner, fallbackHead))
        val turn = towards.quat()
        val scale = WIDTH / (WIDTH_DP * dpToMeters)
        current.transform().setPosition(position).setQuaternion(turn).setScaleVector(Vector3(scale, scale, scale))
        current.enabled = allowed
        applied = position
        // The bar hugs the tray's lower edge: the edge point in the tray's own frame, leaned and turned like the tray.
        val down = WIDTH * HEIGHT_DP / WIDTH_DP / 2 + PanelGrabBar.DROP
        bar.place(owner, position + towards.rotation.turn(Vector3(0f, -down, PanelGrabBar.FRONT)), allowed, turn)
        val line = "$allowed:$position:$towards"
        if (reported != line) {
            reported = line
            Log.i(GARDEN_TAG, "INVENTORY_PANEL visible=$allowed position=$position yawDeg=${Math.toDegrees(towards.yaw.toDouble())} " +
                "pitchDeg=${Math.toDegrees(towards.pitch.toDouble())} widthMeters=$WIDTH enabled=${current.enabled}")
        }
    }

    /** A drag distance in owner metres. Display only. The tray keeps turning to the head while it moves. */
    fun dragBy(delta: Vector3) {
        val l=PanelOffset.LIMIT
        var next=Vector3((dragOffset.x+delta.x).coerceIn(-l,l),(dragOffset.y+delta.y).coerceIn(-l,l),(dragOffset.z+delta.z).coerceIn(-l,l))
        // Headset round: the panel stays within the player's reach while it is dragged (PanelReach).
        val base=last?.place
        val owner=frame
        if(base!=null && owner!=null) {
            val clamped=com.ivory.magicgardenspatial.domain.model.PanelReach.clamp(PotVector(base.x+next.x,base.y+next.y,base.z+next.z),FullHead.inFrameOf(owner,last?.head),base) ?: return
            next=Vector3(clamped.x-base.x,clamped.y-base.y,clamped.z-base.z)
        }
        if(!(next.x.isFinite() && next.y.isFinite() && next.z.isFinite())) return
        dragOffset=next
        last?.let { sync(it.dpToMeters, it.visible, panel, it.place, it.key, it.head) }
    }

    private var moved: PotVector? = null
    /** Round 7: the open tray follows the view: it is put at [p] (display only). The next opening starts where the host says. */
    fun moveTo(p: PotVector) {
        if (!(p.x.isFinite() && p.y.isFinite() && p.z.isFinite()) || last?.place == null) return
        moved = p; dragOffset = Vector3.ZERO
        last?.let { sync(it.dpToMeters, it.visible, panel, it.place, it.key, it.head) }
    }

    /** Where the tray is now (the opening place plus the drag), for the host to keep for this app run. A place only: no direction. */
    fun currentPlace(): PotVector? = last?.place?.let { PotVector(it.x + dragOffset.x, it.y + dragOffset.y, it.z + dragOffset.z) }

    /** "Reset layout": back to where it opened. */
    fun resetDrag() {
        dragOffset = Vector3.ZERO
        last?.let { sync(it.dpToMeters, it.visible, panel, it.place, it.key, it.head) }
    }

    fun destroy() {
        bar.close()
        modeOwner?.release(frame, modeLease); modeLease = null
        panel?.let { if (it.getParent() === frame) { it.enabled = false; frame?.removeChild(it) } }
        frame?.destroy(); frame = null; panel = null; last = null; moved = null; facing.forget()
    }

    companion object {
        const val ID = "room-inventory-tray-760x400"
        const val WIDTH_DP = 760
        const val HEIGHT_DP = 400
        /** Shown width in metres, distance in front of the sampled head position and drop of the centre below the eyes. */
        const val WIDTH = .60f
        const val DISTANCE = .80f
        const val BELOW_EYE = .45f
    }
}
