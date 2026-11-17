package com.ivory.magicgardenspatial.domain.ivy

/** Gameplay ownership, independent of native meshes, instances and animation handles. */
object IvyStrokeTuning { const val MAX_IVY_STROKES = 10 }

class IvyStrokeLifecycle(capacity: Int = IvyStrokeTuning.MAX_IVY_STROKES) {
    var capacity: Int = capacity
        private set
    init { require(capacity in 1..IvyStrokeTuning.MAX_IVY_STROKES) }
    private val retained = linkedSetOf<Long>()
    val ids: List<Long> get() = retained.toList()
    val evictionCandidate: Long? get() = if(retained.size>=capacity) retained.firstOrNull() else null
    val excessCandidate: Long? get() = if(retained.size>capacity) retained.firstOrNull() else null
    /** Late localization never implicitly evicts or deletes an already active source. */
    fun canRestore(id:Long)=id !in retained && retained.size<capacity
    /** Ownership is only released through the renderer's acknowledged whole-stroke retraction path. */
    fun updateCapacity(value: Int) {
        require(value in 1..IvyStrokeTuning.MAX_IVY_STROKES)
        capacity=value
    }
    data class Admission(val accepted: Boolean, val evicted: Long? = null)

    /** Called only after completion, finite-wall validation and render-plan preparation succeed. */
    fun accept(id: Long,restored:Boolean=false): Admission {
        if (id in retained) return Admission(false)
        // A reduced budget must drain through native retraction before any new admission.
        if (retained.size > capacity) return Admission(false)
        val oldest = if (retained.size == capacity) retained.first().also { retained.remove(it) } else null
        retained.add(id)
        // Restored parked strokes can join after a capacity upgrade; FIFO remains creation order.
        if(restored) {val ordered=retained.sorted();retained.clear();retained.addAll(ordered)}
        return Admission(true, oldest)
    }
    fun clear() = retained.clear()
    fun release(id: Long) = retained.remove(id)
}

/** Geometric quality never controls authored leaf count or stroke lifetime. */
object IvyFoliageQuality {
    const val MEDIUM_LEAF_COUNT = 128
    const val DENSE_LEAF_COUNT = 384
    const val MEDIUM_DISTANCE_METERS = 2.0f
    const val FAR_DISTANCE_METERS = 4.0f
    const val RECHECK_MS = 500L
    const val DISTANCE_HYSTERESIS_METERS = 0.25f
    fun lod(totalLeaves: Int, distance: Float?, previous: Int = -1): Int {
        val density = when {
            totalLeaves >= DENSE_LEAF_COUNT -> 2
            totalLeaves >= MEDIUM_LEAF_COUNT -> 1
            else -> 0
        }
        if (distance == null || !distance.isFinite()) return density
        val far = FAR_DISTANCE_METERS + if (previous == 2) -DISTANCE_HYSTERESIS_METERS else DISTANCE_HYSTERESIS_METERS
        val medium = MEDIUM_DISTANCE_METERS + if (previous >= 1) -DISTANCE_HYSTERESIS_METERS else DISTANCE_HYSTERESIS_METERS
        return maxOf(density, when { distance >= far -> 2; distance >= medium -> 1; else -> 0 })
    }
}
