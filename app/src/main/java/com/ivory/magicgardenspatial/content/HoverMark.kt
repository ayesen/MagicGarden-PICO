package com.ivory.magicgardenspatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent

/**
 * Round 8 (2026-12-05): one hover style for everything the player can press or drag in the scene.
 *
 * The SDK reports no "pointed at" event for an entity (a pointer event exists only from the press on), for a
 * controller ray, a hand or the eyes alike. What it has is the system's own hover highlight:
 * [HoverEffectComponent] on an entity that has a collider and is interactable lights that entity and its children
 * while it is targeted. So every target gets the same component: plants, decorations, doors, the rotate bar's
 * handle and ends, the panels' drag bars and the star button. SpatialUI buttons have the system effect already.
 */
internal object HoverMark {
    private var failed = false
    /** Main thread. [entity] is the one with the collider; what is to light up must be it or its children. */
    fun on(entity: Entity?) {
        entity ?: return
        try { entity.components.set(HoverEffectComponent()) }
        catch (e: Throwable) { if (!failed) { failed = true; Log.w("MagicGardenInput", "HOVER_EFFECT_UNAVAILABLE", e) } }
    }
}
