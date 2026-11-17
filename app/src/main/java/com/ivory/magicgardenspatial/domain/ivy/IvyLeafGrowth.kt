package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.model.PotRotation
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import kotlin.math.*

object IvyLeafTuning {
    const val MIN_SPACING_METERS = 0.18f
    const val MAX_SPACING_METERS = 0.24f
    const val FIRST_DISTANCE_METERS = 0.07f
    const val TIP_MARGIN_METERS = 0.035f
    const val MIN_HEIGHT_METERS = 0.14f
    const val MAX_HEIGHT_METERS = 0.18f
    const val SOURCE_HEIGHT_METERS = 0.08f
    const val GROWTH_MS = 600L
    const val INITIAL_SCALE_RATIO = 0.08f
    const val VARIEGATED_PROBABILITY = 0.15f
    const val OUTWARD_TILT_DEGREES = 30f
    const val WALL_CLEARANCE_METERS = 0.002f
    const val MAX_INSTANCE_ADDS_PER_TICK = 16
    const val MAX_INSTANCE_UPDATES_PER_TICK = 48
    const val FRAME_CPU_BUDGET_NANOS = 6_000_000L
    // Measured over every prepared GLB vertex after the fixed 30-degree tilt, conservatively rounded.
    const val LONG_MIN_NORMAL_METERS = -0.009767f
    const val ROUND_MIN_NORMAL_METERS = -0.000913f
}

data class IvyLeafPlacement(val distance: Float, val point: SurfacePoint, val rotation: PotRotation,
                            val height: Float, val assetIndex: Int, val side: Int) {
    val scale get() = height / IvyLeafTuning.SOURCE_HEIGHT_METERS
}

/** Pure wall-local plan. Original samples/authorship remain in the stem source, never modified. */
object IvyLeafPlan {
    fun create(source: IvyStemSource): List<IvyLeafPlacement> {
        val path=source.path
        if(path.points.size<2 || path.points.any { !it.finite() }) return emptyList()
        val n=source.outward.let { if(!it.finite() || it.length()<0.99f) return emptyList() else it*(1f/it.length()) }
        // Stable hash + own integer PRNG, independent of platform Random and native Entity IDs.
        var seed=path.id xor 0x5DEECE66DL
        path.variationKey.forEach { seed=seed*31+it.code }
        fun next():Float { seed=seed*6364136223846793005L+1442695040888963407L; return ((seed ushr 40) and 0xFFFFFF).toFloat()/16777216f }
        val lengths=path.points.zipWithNext().map { (a,b)->(b-a).length() }
        if(lengths.any { !it.isFinite() || it>IvyStemTuning.MAX_SOURCE_STEP_METERS+0.0001f }) return emptyList()
        val total=lengths.sum()
        val result=mutableListOf<IvyLeafPlacement>()
        // A valid tiny stroke still owns one leaf; ordinary strokes retain the configured margins.
        var distance=min(IvyLeafTuning.FIRST_DISTANCE_METERS,total*0.5f)
        val tipMargin=min(IvyLeafTuning.TIP_MARGIN_METERS,total*0.25f)
        var segment=0; var before=0f
        while(distance<=total-tipMargin) {
            while(segment<lengths.lastIndex && before+lengths[segment]<distance) { before+=lengths[segment];segment++ }
            val length=lengths[segment]
            if(length<1e-6f) break
            val a=path.points[segment];val delta=path.points[segment+1]-a
            val tangent=delta-n*delta.dot(n)
            if(tangent.length()<1e-6f) return emptyList()
            val t=tangent*(1f/tangent.length());val side=if(result.size%2==0) 1 else -1
            val angle=(40f+next()*16f)*side*PI.toFloat()/180f
            val y=t*cos(angle)+t.cross(n)*sin(angle)
            val x=y.cross(n)
            val tilt=IvyLeafTuning.OUTWARD_TILT_DEGREES*PI.toFloat()/180f
            val yy=y*cos(tilt)+n*sin(tilt);val z=x.cross(yy)
            val height=IvyLeafTuning.MIN_HEIGHT_METERS+next()*(IvyLeafTuning.MAX_HEIGHT_METERS-IvyLeafTuning.MIN_HEIGHT_METERS)
            val shape=if(next()<0.5f) 0 else 2
            val asset=shape+if(next()<IvyLeafTuning.VARIEGATED_PROBABILITY) 1 else 0
            val minNormal=if(shape==0) IvyLeafTuning.LONG_MIN_NORMAL_METERS else IvyLeafTuning.ROUND_MIN_NORMAL_METERS
            val offset=max(IvyStemTuning.WALL_OFFSET_METERS,IvyLeafTuning.WALL_CLEARANCE_METERS-minNormal*height/IvyLeafTuning.SOURCE_HEIGHT_METERS)
            result.add(IvyLeafPlacement(distance,a+delta*((distance-before)/length)+n*offset,rotation(x,yy,z),height,asset,side))
            distance+=IvyLeafTuning.MIN_SPACING_METERS+next()*(IvyLeafTuning.MAX_SPACING_METERS-IvyLeafTuning.MIN_SPACING_METERS)
        }
        return result
    }
    /** Quaternion from right-handed orthonormal basis columns. */
    private fun rotation(x:SurfacePoint,y:SurfacePoint,z:SurfacePoint):PotRotation {
        val trace=x.x+y.y+z.z
        return if(trace>0f) { val s=sqrt(trace+1f)*2;PotRotation((y.z-z.y)/s,(z.x-x.z)/s,(x.y-y.x)/s,s/4) }
        else if(x.x>y.y && x.x>z.z) { val s=sqrt(1f+x.x-y.y-z.z)*2;PotRotation(s/4,(y.x+x.y)/s,(z.x+x.z)/s,(y.z-z.y)/s) }
        else if(y.y>z.z) { val s=sqrt(1f+y.y-x.x-z.z)*2;PotRotation((y.x+x.y)/s,s/4,(z.y+y.z)/s,(z.x-x.z)/s) }
        else { val s=sqrt(1f+z.z-x.x-y.y)*2;PotRotation((z.x+x.z)/s,(z.y+y.z)/s,s/4,(x.y-y.x)/s) }
    }
}

/** Visibility-paused leaf clock starts when the uploaded stem first reaches its attachment. */
class IvyLeafGrowth {
    private val clock=IvyStemGrowth(IvyLeafTuning.GROWTH_MS)
    var started=false; private set
    fun advance(now:Long,visible:Boolean,revealed:Boolean):Float {
        if(!started && (!visible || !revealed)) return 0f
        started=true
        val p=clock.advance(now,visible)
        val eased=p*p*(3f-2f*p)
        return IvyLeafTuning.INITIAL_SCALE_RATIO+(1f-IvyLeafTuning.INITIAL_SCALE_RATIO)*eased
    }
    fun close()=clock.close()
}
