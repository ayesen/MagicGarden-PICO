package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PlantYaw
import com.ivory.magicgardenspatial.ui.designsystem.GardenPalette
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1 edit interaction: the rotate bar at the base of a plant or an item. A short bar with an arrow button at
 * each end and a round handle in the middle: a tap on an end turns the object one step, a pull on the handle
 * turns it one step per notch. It only reports steps; the host turns the object and saves.
 *
 * Native primitives, like the panel drag bar: its own entities, colliders, meshes and materials, outside every
 * canvas. Hosts register [entity] as a panel, so plant gestures skip it, and never accept it while an Ivy tool
 * is active. It holds no canvas, texture or animation.
 */
internal class RotateBar(private val name: String, full: Boolean, private val ring: Boolean = false) {
    val width = if (full) 0.16f else 0.09f
    private val end = if (full) 0.034f else 0.020f
    private val knob = if (full) 0.013f else 0.008f
    /** Handle travel for one step, metres. */
    val notch = if (full) 0.012f else 0.007f
    private var root: Entity? = null
    private var left: Entity? = null
    private var right: Entity? = null
    private var handle: Entity? = null
    private var base: Entity? = null
    private var handlePaint: UnlitMaterial? = null
    private var closed = false
    private var axis = Vector3(1f, 0f, 0f)
    private var offset = 0f
    var dragging = false; private set
    /** Steps reported by the handle since [startHandle]. */
    var handleSteps = 0; private set

    private fun paint(c: androidx.compose.ui.graphics.Color, alpha: Float = 1f) =
        UnlitMaterial.create().apply { setBaseColor(Color4(c.red, c.green, c.blue, alpha)) }

    private fun target(label: String, size: Vector3) = Entity().apply {
        setName(name + label)
        components.set(InteractableComponent())
        components.set(CollisionComponent(collisionShape = listOf(ShapeResource.createBox(size)), physicsMaterial = PhysicsMaterialResource()))
        HoverMark.on(this) // Round 8: the handle and both ends light up while targeted (their marks are children).
    }

    /** An arrow button: a dark round plate and a chevron of two thin bars pointing outwards ([direction] -1 left, +1 right). */
    private fun arrow(label: String, direction: Int): Entity {
        val button = target(label, Vector3(end * 1.35f, end * 1.35f, DEPTH))
        // A flat disc facing the player: a cylinder turned from the vertical to the bar's forward axis.
        button.addChild(ModelEntity(MeshResource.createCylinder(0.002f, end / 2), paint(GardenPalette.ForestInk)).apply {
            setName(name + label + "Plate"); transform().setQuaternion(Quat(sin(QUARTER / 2), 0f, 0f, cos(QUARTER / 2)))
        })
        val length = end * 0.42f; val thick = end * 0.10f
        for (side in listOf(-1, 1)) {
            val tilt = direction * side * CHEVRON
            button.addChild(ModelEntity(MeshResource.createBox(Vector3(length, thick, 0.002f)), paint(GardenPalette.Parchment)).apply {
                setName(name + label + "Stroke" + if (side < 0) "Low" else "High")
                // The two strokes meet at the outer tip.
                transform().setPosition(Vector3(direction * end * 0.02f, side * length * sin(CHEVRON) / 2, 0.003f))
                    .setQuaternion(Quat(0f, 0f, sin(-tilt / 2), cos(-tilt / 2)))
            })
        }
        return button
    }

    /** Creates the bar on first use (disabled, without a parent). */
    fun entity(): Entity? {
        if (closed) return null
        root?.let { return it }
        val created = Entity().apply { setName(name); enabled = false }
        try {
            created.addChild(ModelEntity(MeshResource.createBox(Vector3(width, end * 0.16f, 0.003f)), paint(GardenPalette.Parchment)).apply { setName(name + "Track") })
            val l = arrow("Left", -1).also { it.transform().setPosition(Vector3(-(width / 2 + end * 0.75f), 0f, 0f)) }
            val r = arrow("Right", 1).also { it.transform().setPosition(Vector3(width / 2 + end * 0.75f, 0f, 0f)) }
            val gold = paint(GardenPalette.MagicGold)
            val h = target("Handle", Vector3(knob * 2.6f, knob * 2.6f, DEPTH * 2)).apply {
                addChild(ModelEntity(MeshResource.createSphere(knob), gold).apply { setName(name + "Knob") })
                transform().setPosition(Vector3(0f, 0f, 0.004f))
            }
            created.addChild(l); created.addChild(r); created.addChild(h)
            if (ring) base = ModelEntity(MeshResource.createCylinder(0.002f, RING_RADIUS), paint(GardenPalette.MagicGold)).apply {
                setName(name + "Ring"); created.addChild(this)
            }
            root = created; left = l; right = r; handle = h; handlePaint = gold
            Log.i(TAG, "ROTATE_BAR_CREATED name=$name entity=${created.id}")
            return created
        } catch (e: Exception) { created.destroy(); throw e }
    }

    /**
     * [position] is the bar centre in its parent's coordinates and [yaw] its turn about the vertical axis
     * (0 faces +z). [ringAt] is the centre of the selection ring under the object, in the same coordinates.
     */
    fun place(parent: Entity?, position: Vector3, yaw: Float, shown: Boolean, ringAt: Vector3? = null) {
        val entity = entity() ?: return
        if (parent != null && entity.getParent() !== parent) parent.addChild(entity)
        entity.transform().setPosition(position).setQuaternion(Quat(0f, sin(yaw / 2), 0f, cos(yaw / 2)))
        axis = Vector3(cos(yaw), 0f, -sin(yaw))
        base?.let { disc ->
            disc.enabled = ringAt != null
            // The ring lies flat whatever the bar's turn: its position is undone by the bar's own yaw.
            if (ringAt != null) {
                val d = ringAt - position
                disc.transform().setPosition(Vector3(d.x * cos(yaw) - d.z * sin(yaw), d.y, d.x * sin(yaw) + d.z * cos(yaw)))
            }
        }
        if (entity.enabled != shown) {
            entity.enabled = shown
            if (!shown) releaseHandle()
            Log.i(TAG, "ROTATE_BAR name=$name shown=$shown position=$position yaw=$yaw")
        }
    }
    fun hide() { root?.let { if (it.enabled) { it.enabled = false; releaseHandle(); Log.i(TAG, "ROTATE_BAR name=$name shown=false") } } }
    val shown get() = root?.enabled == true
    val position: Vector3? get() = root?.transform()?.position

    private fun within(hit: Entity?, part: Entity?): Boolean {
        if (part == null || root?.enabled != true) return false
        var node = hit
        while (node != null) { if (node === part) return true; node = node.getParent() }
        return false
    }
    /** Any part of the bar. */
    fun isHit(hit: Entity?) = within(hit, root)
    /** Steps for a tap on [hit]: -1 on the left arrow, +1 on the right arrow, 0 elsewhere. */
    fun endSteps(hit: Entity?): Int = if (within(hit, left)) -1 else if (within(hit, right)) 1 else 0
    fun handleHit(hit: Entity?) = within(hit, handle)

    fun startHandle() {
        if (!shown) return
        dragging = true; offset = 0f; handleSteps = 0
        handlePaint?.setBaseColor(GardenPalette.SageGreen.let { Color4(it.red, it.green, it.blue, 1f) })
        Log.i(TAG, "ROTATE_HANDLE_START name=$name")
    }
    /** A drag distance in the parent's metres. @return the steps reached since the start of this pull. */
    fun dragHandle(delta: Vector3): Int {
        if (!dragging) return handleSteps
        val along = delta.x * axis.x + delta.y * axis.y + delta.z * axis.z
        if (along.isFinite()) offset = (offset + along).coerceIn(-width / 2, width / 2)
        handleSteps = PlantYaw.handleSteps(offset, notch)
        // The knob sits on the notch it reports.
        handle?.transform()?.setPosition(Vector3((handleSteps * notch).coerceIn(-width / 2, width / 2), 0f, 0.004f))
        return handleSteps
    }
    /** The knob springs back to the middle. */
    fun releaseHandle() {
        if (!dragging) return
        dragging = false; offset = 0f
        handle?.transform()?.setPosition(Vector3(0f, 0f, 0.004f))
        handlePaint?.setBaseColor(GardenPalette.MagicGold.let { Color4(it.red, it.green, it.blue, 1f) })
        Log.i(TAG, "ROTATE_HANDLE_END name=$name steps=$handleSteps")
    }

    fun close() {
        closed = true
        root?.let { it.getParent()?.removeChild(it); it.destroy() }
        root = null; left = null; right = null; handle = null; base = null; handlePaint = null
    }

    companion object {
        private const val TAG = "MagicGardenInput"
        const val DEPTH = 0.008f
        const val RING_RADIUS = 0.135f
        private const val QUARTER = (Math.PI / 2).toFloat()
        private const val CHEVRON = (Math.PI * 35 / 180).toFloat()
        /** Two reports of one tap (the tap gesture and a short press) count as one step. */
        const val TAP_DEBOUNCE_MS = 200L
    }
}
