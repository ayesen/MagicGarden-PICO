package com.ivory.magicgardenspatial.domain.ivy

/**
 * Wall frames of the strokes committed in this Stage session (headset QA 2026-11-21, P0-3).
 *
 * A stroke is admitted only on a wall that supports it; [commit] freezes that wall as its frame. The strict
 * binding of its saved record is re-evaluated on every live plane update and can fail for a while (plane
 * refinement, anchor relocation). A failed re-evaluation must not hide a stroke the player has just drawn:
 * the last good frame is held and the binding is retried. A newer strictly bound frame replaces the held
 * one. Strokes restored from an earlier session are not kept here; their binding stays strict.
 */
class IvySessionFrames {
    private val frames=LinkedHashMap<Long,IvyWall>()
    /** Changes whenever a frame is added, so the session recomputes its wall map. */
    var revision=0;private set
    val ids:Set<Long> get()=frames.keys
    fun all():Map<Long,IvyWall> =frames

    /** The frame a strict current-Stage binding of this stroke would give: the commit-time wall snapshot. */
    fun commit(path:IvyPath,wall:IvyWall) {
        val id=frameId(path.id)
        frames[path.id]=wall.copy(id=id,local=wall.local.copy(id=id));revision++
    }
    /** Strict results win over held frames. Only strokes committed in this session are tracked. */
    fun bound(results:Collection<IvySpatialBinding.Bound>) { results.forEach { if(it.path.id in frames) frames[it.path.id]=it.wall } }
    /** Frames kept although the strict binding is currently unresolved. */
    fun held(boundIds:Set<Long>):Map<Long,IvyWall> =frames.filterKeys { it !in boundIds }
    /** Forget strokes the renderer no longer owns (retraction finished). */
    fun retain(owned:Set<Long>) { frames.keys.retainAll(owned) }
    fun clear() { frames.clear();revision++ }
    companion object { fun frameId(id:Long)="ivy-restored-$id" }
}
