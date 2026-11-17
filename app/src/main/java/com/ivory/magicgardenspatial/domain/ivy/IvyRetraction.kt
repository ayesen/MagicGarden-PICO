package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay

enum class IvyStrokePhase { GROWING, MATURE, RETRACTING, REMOVED }

object IvyRetractionTuning {
    const val DURATION_MS = 1200L
    const val MAX_RETRACTING = 2
    const val LEAF_SHRINK_PHASE = 0.15f
    const val PICK_RADIUS_METERS = 0.065f
    const val PICK_TIE_METERS = 0.001f
    const val SMOOTH_EASING = true
    fun ease(t: Float): Float = t.coerceIn(0f,1f).let { if(SMOOTH_EASING) it*it*(3f-2f*it) else it }
}

/** One scene-owned clock. Retraction starts at the actually uploaded prefix, not a future growth frame. */
class IvyStrokeAnimation(durationMs: Long, private val reverseMs: Long = IvyRetractionTuning.DURATION_MS) {
    private val growth = IvyStemGrowth(durationMs)
    private var reverse: IvyStemGrowth? = null
    private var startProgress = 0f
    var phase = IvyStrokePhase.GROWING; private set
    var reverseProgress = 0f; private set
    var progress = 0f; private set
    private var restoredMature=false
    /** Reconstructed completed sources have no growth timeline to replay. New drawing never calls this. */
    fun restoreMature() {
        check(phase==IvyStrokePhase.GROWING)
        growth.close();restoredMature=true;progress=1f;phase=IvyStrokePhase.MATURE
    }
    fun advance(now: Long, visible: Boolean, foliageMature: Boolean=true): Float {
        when(phase) {
            IvyStrokePhase.GROWING, IvyStrokePhase.MATURE -> {
                if(!restoredMature) {
                    progress=growth.advance(now,visible)
                    if(progress>=1f && foliageMature) phase=IvyStrokePhase.MATURE
                }
            }
            IvyStrokePhase.RETRACTING -> {
                reverseProgress=IvyRetractionTuning.ease(checkNotNull(reverse).advance(now,visible))
                val stemPhase=((reverseProgress-IvyRetractionTuning.LEAF_SHRINK_PHASE)/
                    (1f-IvyRetractionTuning.LEAF_SHRINK_PHASE)).coerceIn(0f,1f)
                progress=startProgress*(1f-stemPhase)
            }
            IvyStrokePhase.REMOVED -> Unit
        }
        return progress
    }
    fun retract(displayedProgress: Float, now: Long, visible: Boolean): Boolean {
        if(phase==IvyStrokePhase.RETRACTING || phase==IvyStrokePhase.REMOVED) return false
        startProgress=displayedProgress.coerceIn(0f,1f);progress=startProgress
        growth.close();reverse=IvyStemGrowth(reverseMs).also { it.advance(now,visible) }
        phase=IvyStrokePhase.RETRACTING
        return true
    }
    val finished get()=phase==IvyStrokePhase.RETRACTING && reverseProgress>=1f
    fun close() { growth.close();reverse?.close();phase=IvyStrokePhase.REMOVED;progress=0f }
    companion object {
        /** Source arc, not simplified chord length. Ceil keeps the cap beyond a shrinking attachment. */
        fun visibleRetractionRings(sourceDistances: List<Float>, progress: Float): Int {
            if(progress<=0f || !progress.isFinite() || sourceDistances.size<2) return 0
            if(progress>=1f) return sourceDistances.size
            val found=sourceDistances.binarySearch(sourceDistances.last()*progress)
            return (if(found>=0) found+1 else -found).coerceIn(2,sourceDistances.size)
        }
        /** The tip leaf shrinks first. Each leaf reaches zero before the stem front passes its attachment. */
        fun leafFactor(distance: Float, startDistance: Float, reverseProgress: Float): Float {
            if(reverseProgress<=0f) return 1f
            if(startDistance<=0f) return 0f
            val delay=(1f-distance/startDistance).coerceIn(0f,1f)*(1f-IvyRetractionTuning.LEAF_SHRINK_PHASE)
            return 1f-IvyRetractionTuning.ease((reverseProgress-delay)/IvyRetractionTuning.LEAF_SHRINK_PHASE)
        }
    }
}

data class IvyEraseCandidate(val path: IvyPath, val revealedDistance: Float)
data class IvyEraseHit(val id: Long, val wallId: String, val point: SurfacePoint, val separation: Float, val outward: SurfacePoint)

/** Exact finite-wall ray first, then nearest visible path prefix. Ties choose the newest overlapping stroke. */
object IvyErasePicker {
    fun pick(ray: SurfaceRay, walls: Map<String,IvyWall>, candidates: List<IvyEraseCandidate>): IvyEraseHit? {
        val wallHit=walls.values.mapNotNull { w -> w.hit(ray)?.let { w to it } }.minByOrNull { it.second.distance } ?: return null
        val (wall,hit)=wallHit
        val hits=mutableListOf<IvyEraseHit>()
        for(candidate in candidates) {
            if(candidate.path.planeId!=wall.id || candidate.revealedDistance<=0f) continue
            var arc=0f
            var bestPoint:SurfacePoint?=null
            var bestDistance=Float.POSITIVE_INFINITY
            for(index in 0 until candidate.path.points.lastIndex) {
                val a=candidate.path.points[index];val b=candidate.path.points[index+1]
                val delta=b-a;val length=delta.length()
                if(arc>=candidate.revealedDistance) break
                if(length<=1e-6f) continue
                val end=a+delta*((candidate.revealedDistance-arc)/length).coerceIn(0f,1f)
                val d=end-a;val squared=d.dot(d)
                val t=if(squared>1e-12f) ((hit.point-a).dot(d)/squared).coerceIn(0f,1f) else 0f
                val p=a+d*t;val separation=(hit.point-p).length()
                if(separation<bestDistance) { bestPoint=p;bestDistance=separation }
                arc+=length
            }
            bestPoint?.takeIf { bestDistance<=IvyRetractionTuning.PICK_RADIUS_METERS }?.let {
                hits.add(IvyEraseHit(candidate.path.id,wall.id,it,bestDistance,candidate.path.outwardNormal ?: wall.normal))
            }
        }
        val nearest=hits.minOfOrNull { it.separation } ?: return null
        return hits.filter { it.separation<=nearest+IvyRetractionTuning.PICK_TIE_METERS }.maxByOrNull { it.id }
    }
}

/** Erase is one fresh DOWN per hold; duplicate DOWN, foreign UP and unpressed snapshots cannot repeat it. */
class IvyErasePress {
    private var enteredAt=Long.MAX_VALUE
    private var owner: Long?=null
    private val times=linkedMapOf<Long,Long>()
    fun enter(now: Long) { enteredAt=now;owner=null;times.clear() }
    fun exit() { enteredAt=Long.MAX_VALUE;owner=null;times.clear() }
    fun press(id: Long, pressed: Boolean, down: Boolean, up: Boolean, event: Long, now: Long): Boolean {
        if(event<enteredAt || event>now || now-event>IvyStabilization.MAX_NATIVE_EVENT_AGE_MS ||
            event<(times[id] ?: Long.MIN_VALUE) || (owner!=null && owner!=id)) return false
        if(event==(times[id] ?: Long.MIN_VALUE) && !up) return false
        times[id]=event
        if(times.size>16) times.remove(times.keys.first())
        if(up) { owner=null;return false }
        if(!pressed || !down || owner!=null) return false
        owner=id
        return true
    }
}
