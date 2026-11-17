package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import kotlin.math.*

/** Render tuning in meters/seconds. None of these values change the authored path. */
object IvyStemTuning {
    const val SIDES = 8
    const val DIAMETER_METERS = 0.024f
    const val RADIUS_METERS = DIAMETER_METERS / 2f
    const val RADIUS_VARIATION = 0.20f // 19.2–28.8 mm body diameter; tip taper stays independent.
    const val MAX_RADIUS_METERS = RADIUS_METERS * (1f + RADIUS_VARIATION)
    const val WALL_CLEARANCE_METERS = 0.001f
    const val WALL_OFFSET_METERS = MAX_RADIUS_METERS + WALL_CLEARANCE_METERS
    const val GUIDE_OFFSET_METERS = WALL_OFFSET_METERS + MAX_RADIUS_METERS + 0.0005f
    const val BASE_COLOR_RGB = 0x789A69
    const val BASE_RED = (BASE_COLOR_RGB shr 16 and 0xFF) / 255f
    const val BASE_GREEN = (BASE_COLOR_RGB shr 8 and 0xFF) / 255f
    const val BASE_BLUE = (BASE_COLOR_RGB and 0xFF) / 255f
    // Existing smooth normals/PBR lighting supply a broad, lighter dielectric highlight, not emission.
    const val HIGHLIGHT_ROUGHNESS = 0.68f
    const val TIP_TAPER_METERS = 0.012f
    const val TIP_RADIUS_RATIO = 0.45f
    const val FULL_TAPER_MIN_LENGTH_METERS = DIAMETER_METERS * 2f
    const val MAX_SOURCE_STEP_METERS = 0.03f
    const val GROWTH_METERS_PER_SECOND = 0.6f
    const val MIN_GROWTH_MS = 350L
    const val MAX_GROWTH_MS = 1500L
    const val MAX_UPLOADS_PER_TICK = 2
    const val DETAIL_START_METERS = 1f
    const val DETAIL_ERROR_METERS = 0.0015f
    const val DETAIL_MAX_STEP_METERS = 0.08f
}

enum class IvyGrowthOrigin { PlayerAuthored }

/** Stable link to player authorship for later leaves/branches; no render objects or persistence. */
data class IvyStemSource(val path: IvyPath, val outward: SurfacePoint,
                         val origin: IvyGrowthOrigin = IvyGrowthOrigin.PlayerAuthored)

/** A closed tube, ordered by arc length. Prefix views reuse the generated vertices and topology. */
class IvyStemGeometry private constructor(
    val source: IvyStemSource,
    val positions: List<SurfacePoint>,
    val normals: List<SurfacePoint>,
    val distances: List<Float>,
    val sourceDistances: List<Float>,
    val radialSides: Int,
    private val sides: List<Int>,
    private val caps: List<Int>,
    private val startCap: List<Int>,
) {
    val rings get() = distances.size
    val length get() = distances.last()
    val stride get() = radialSides + 1
    val durationMs get() = (length / IvyStemTuning.GROWTH_METERS_PER_SECOND * 1000).toLong()
        .coerceIn(IvyStemTuning.MIN_GROWTH_MS, IvyStemTuning.MAX_GROWTH_MS)

    fun supportedBy(wall: IvyWall): Boolean = wall.valid && wall.id==source.path.planeId &&
        source.path.points.all(wall::contains) && source.path.points.zipWithNext().all { (a,b) -> wall.covers(a,b) }

    fun visibleRings(progress: Float): Int {
        if(progress <= 0f || !progress.isFinite()) return 0
        if(progress >= 1f) return rings
        val target = length * progress
        val found = distances.binarySearch(target)
        return (if(found >= 0) found + 1 else -found - 1).coerceAtLeast(2).coerceAtMost(rings)
    }

    /** Start cap + side prefix + current tip cap. This view allocates no per-triangle objects. */
    fun indices(visibleRings: Int): List<Int> {
        require(visibleRings in 2..rings)
        val sideCount = (visibleRings - 1) * radialSides * 6
        val capCount = radialSides * 3
        return object : AbstractList<Int>() {
            override val size = sideCount + capCount * 2
            override fun get(index: Int): Int {
                require(index in 0 until size)
                return when {
                    index < capCount -> startCap[index]
                    index < capCount + sideCount -> sides[index - capCount]
                    else -> caps[(visibleRings - 1) * capCount + index - capCount - sideCount]
                }
            }
        }
    }

    companion object {
        /** Reject gaps, changed UUIDs and uncovered segments; never repair/merge independent strokes. */
        fun create(path: IvyPath, wall: IvyWall): IvyStemGeometry? {
            if(!wall.valid || path.planeId != wall.id || path.points.size !in 2..IvyStabilization.MAX_POINTS_PER_STROKE) return null
            val points = path.points
            if(points.any { !it.finite() || !wall.contains(it) }) return null
            if(points.zipWithNext().any { (a,b) -> (b-a).length() > IvyStemTuning.MAX_SOURCE_STEP_METERS || !wall.covers(a,b) }) return null
            // Collapse duplicate samples only in derived data, preserving the canonical player path.
            val canonical = mutableListOf(points.first())
            points.drop(1).forEach { if((it-canonical.last()).length()>0.00001f) canonical.add(it) }
            if(canonical.size < 2) return null
            val n = path.outwardNormal ?: wall.normal
            if(!n.finite() || abs(n.length()-1f)>0.001f || abs(n.dot(wall.normal))<0.999f) return null
            val canonicalDistances=mutableListOf(0f)
            canonical.zipWithNext().forEach { (a,b) -> canonicalDistances.add(canonicalDistances.last()+(b-a).length()) }
            val selected=IvyStemDetail.indices(canonical,wall,canonicalDistances.last())
            val centers=selected.map(canonical::get)
            val sourceDistances=selected.map(canonicalDistances::get)
            val radialSides=when { canonicalDistances.last()>=6f -> 5; canonicalDistances.last()>=2f -> 6; else -> IvyStemTuning.SIDES }
            val lengths = mutableListOf(0f)
            centers.zipWithNext().forEach { (a,b) -> lengths.add(lengths.last()+(b-a).length()) }
            val positions = ArrayList<SurfacePoint>(centers.size*(radialSides+1))
            val normals = ArrayList<SurfacePoint>(positions.size)
            val sides = ArrayList<Int>((centers.size-1)*radialSides*6)
            val caps = ArrayList<Int>(centers.size*radialSides*3)
            val startCap = ArrayList<Int>(radialSides*3)
            val phase = (path.id % 97).toFloat() * 0.37f
            for(i in centers.indices) {
                val incoming = centers[i]-centers[(i-1).coerceAtLeast(0)]
                val outgoing = centers[(i+1).coerceAtMost(centers.lastIndex)]-centers[i]
                fun unit(v: SurfacePoint) = v*(1f/v.length())
                val sum = (if(incoming.length()>0f) unit(incoming) else incoming) +
                    (if(outgoing.length()>0f) unit(outgoing) else outgoing)
                val direction = if(sum.length()>0.001f) sum else if(outgoing.length()>0f) outgoing else incoming
                val tangent = direction-n*direction.dot(n)
                if(tangent.length()<0.00001f) return null
                val t = unit(tangent)
                val side = n.cross(t)
                val center = centers[i]+n*IvyStemTuning.WALL_OFFSET_METERS
                val remaining = lengths.last()-lengths[i]
                // Tiny valid strokes are full-width stubs so their large leaf petiole stays attached.
                val taper = if(lengths.last()<IvyStemTuning.FULL_TAPER_MIN_LENGTH_METERS) 1f else
                    IvyStemTuning.TIP_RADIUS_RATIO+(1f-IvyStemTuning.TIP_RADIUS_RATIO)*
                        (remaining/IvyStemTuning.TIP_TAPER_METERS).coerceIn(0f,1f)
                val radius = IvyStemTuning.RADIUS_METERS*taper*(1f+IvyStemTuning.RADIUS_VARIATION*sin(lengths[i]*35f+phase))
                val base = positions.size
                repeat(radialSides) { j ->
                    val angle = j*2f*PI.toFloat()/radialSides
                    val radial = n*cos(angle)+side*sin(angle)
                    positions.add(center+radial*radius); normals.add(radial)
                }
                positions.add(center); normals.add(if(i==0) t*(-1f) else t)
                repeat(radialSides) { j ->
                    val a=base+j; val b=base+(j+1)%radialSides; val cap=base+radialSides
                    caps.addAll(listOf(cap,b,a))
                    if(i==0) startCap.addAll(listOf(cap,a,b))
                    if(i>0) {
                        val old=a-(radialSides+1); val next=b-(radialSides+1)
                        sides.addAll(listOf(old,a,b,old,b,next))
                    }
                }
            }
            return IvyStemGeometry(IvyStemSource(path,n),positions,normals,lengths,sourceDistances,radialSides,sides,caps,startCap)
        }
    }
}

/** Derived tube detail only: endpoints, tight corners and finite-wall support remain invariant. */
internal object IvyStemDetail {
    fun indices(points: List<SurfacePoint>, wall: IvyWall, length: Float): List<Int> {
        if(length<IvyStemTuning.DETAIL_START_METERS) return points.indices.toList()
        val kept=sortedSetOf(0,points.lastIndex)
        val work=ArrayDeque<Pair<Int,Int>>().apply { add(0 to points.lastIndex) }
        while(work.isNotEmpty()) {
            val (a,b)=work.removeLast()
            if(b-a<2) continue
            val delta=points[b]-points[a];val squared=delta.dot(delta)
            var farthest=(a+b)/2;var error=0f
            for(i in a+1 until b) {
                val t=if(squared>1e-10f) ((points[i]-points[a]).dot(delta)/squared).coerceIn(0f,1f) else 0f
                val e=(points[i]-(points[a]+delta*t)).length()
                if(e>error) { error=e;farthest=i }
            }
            if(error>IvyStemTuning.DETAIL_ERROR_METERS || delta.length()>IvyStemTuning.DETAIL_MAX_STEP_METERS || !wall.covers(points[a],points[b])) {
                // Split straight long spans evenly; preserve maximum-error corners otherwise.
                val split=if(error>IvyStemTuning.DETAIL_ERROR_METERS) farthest else (a+b)/2
                kept.add(split);work.add(a to split);work.add(split to b)
            }
        }
        return kept.toList()
    }
}

/** Scene-owned animation clock. Hidden/untracked time never makes a stem jump to completion. */
class IvyStemGrowth(private val durationMs: Long) {
    private var lastTime: Long? = null
    private var elapsed = 0L
    private var wasVisible = false
    var closed = false; private set
    val progress get() = (elapsed.toFloat()/durationMs.coerceAtLeast(1)).coerceIn(0f,1f)
    fun advance(timeMs: Long, visible: Boolean): Float {
        if(closed) return progress
        val old = lastTime
        if(old!=null && timeMs>old && visible && wasVisible) elapsed=(elapsed+timeMs-old).coerceAtMost(durationMs)
        if(old==null || timeMs>old) lastTime=timeMs
        wasVisible=visible
        return progress
    }
    fun close() { closed=true; lastTime=null; wasVisible=false }
}
