package com.ivory.magicgardenspatial.content

import android.util.Log
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial

/**
 * Round 8 (2026-12-05): the Stylized Nature MegaKit's flowers and bushes are leaf cards: flat pieces whose texture
 * is cut out by its alpha (glTF `alphaMode: MASK`, cutoff 0.5, double sided). No other packaged model is like that.
 * After such a model is imported its materials are read: one that came in opaque, or masked without a threshold
 * (both would show the cards as solid rectangles), is set to masked at 0.5, and seen from both sides. What was
 * found and what was changed is logged once per model, so the import can be judged without seeing the picture.
 */
internal object CutoutMaterials {
    const val THRESHOLD = 0.5f
    private val logged = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** Per model name: materials found, and how many had to be changed. Tests and the handoff read this. */
    val found = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Main thread. @return the number of materials changed. Never throws. */
    fun apply(root: Entity, tag: String): Int {
        var seen = 0; var changed = 0; val kinds = ArrayList<String>()
        fun walk(e: Entity) {
            val model = e.components[ModelComponent::class.java]
            if (model != null) for (i in 0 until model.materials.size) {
                val m = model.materials[i]; seen++
                if (m !is PhysicallyBasedMaterial) { kinds += m.javaClass.simpleName; continue }
                try {
                    val mode = m.getBlendingMode(); val threshold = m.getOpacityThreshold(); val culling = m.getCullingMode()
                    kinds += "$mode@$threshold/$culling"
                    var touched = false
                    if (mode == BlendingMode.OPAQUE || (mode == BlendingMode.MASKED && threshold <= 0f)) {
                        m.setBlendingMode(BlendingMode.MASKED); m.setOpacityThreshold(THRESHOLD); touched = true
                    }
                    if (culling != MaterialCullingMode.NONE) { m.setCullingMode(MaterialCullingMode.NONE); touched = true }
                    if (touched) changed++
                } catch (x: Throwable) { kinds += "unreadable:${x.javaClass.simpleName}" }
            }
            e.getChildren().forEach(::walk)
        }
        try { walk(root) } catch (x: Throwable) { Log.w("MagicGardenAssets", "CUTOUT_MATERIALS_FAILED model=$tag", x) }
        found[tag] = "materials=$seen changed=$changed imported=$kinds"
        if (logged.add(tag)) Log.i("MagicGardenAssets", "CUTOUT_MATERIALS model=$tag ${found[tag]}")
        return changed
    }
}
