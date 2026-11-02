package com.ivory.magicgardenspatial.domain.model

import kotlin.math.min
import kotlin.math.abs

data class PanelPoint(val x: Float, val y: Float, val z: Float) {
    operator fun plus(other: PanelPoint) = PanelPoint(x+other.x,y+other.y,z+other.z)
    operator fun minus(other: PanelPoint) = PanelPoint(x-other.x,y-other.y,z-other.z)
    operator fun times(scale: Float) = PanelPoint(x*scale,y*scale,z*scale)
    fun axis(index: Int) = when(index) { 0 -> x; 1 -> y; else -> z }
    fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
}
data class PanelFit(val anchor: PanelPoint, val scale: Float, val corners: List<PanelPoint>)

/** Oriented rectangle fitting. Keep vertical anchor above the model, only shift X/Z and shrink uniformly. */
object PanelPlacement {
    fun fit(anchor: PanelPoint, right: PanelPoint, up: PanelPoint, width: Float, height: Float,
        halfExtent: PanelPoint, margin: Float = 0.008f): PanelFit? {
        require(listOf(anchor,right,up,halfExtent).all { it.finite() })
        require(width.isFinite() && height.isFinite() && width>0f && height>0f && margin.isFinite() && margin>=0f)
        val low=PanelPoint(-halfExtent.x+margin,-halfExtent.y+margin,-halfExtent.z+margin)
        val high=PanelPoint(halfExtent.x-margin,halfExtent.y-margin,halfExtent.z-margin)
        if ((0..2).any { low.axis(it)>=high.axis(it) } || anchor.y !in low.y..high.y) return null
        val deltas=listOf(right*(-width/2),right*(width/2),right*(-width/2)+up*height,right*(width/2)+up*height)
        var scale=1f
        for (axis in 0..2) {
            val span=deltas.maxOf { it.axis(axis) }-deltas.minOf { it.axis(axis) }
            if (span>0f) scale=min(scale,(high.axis(axis)-low.axis(axis))/span)
        }
        // Horizontal shifts preserve local "above" only for an upright root. Tilted roots fit in place.
        val shiftable=abs(up.x)<0.0001f && abs(up.z)<0.0001f
        for (axis in if(shiftable) listOf(1) else listOf(0,1,2)) {
            if(anchor.axis(axis) !in low.axis(axis)..high.axis(axis)) return null
            deltas.forEach { delta ->
                val d=delta.axis(axis)
                if(d>0f) scale=min(scale,(high.axis(axis)-anchor.axis(axis))/d)
                if(d<0f) scale=min(scale,(low.axis(axis)-anchor.axis(axis))/d)
            }
        }
        if (!scale.isFinite() || scale<=0.001f) return null
        fun clamp(axis: Int): Float {
            val minimum=low.axis(axis)-deltas.minOf { it.axis(axis) }*scale
            val maximum=high.axis(axis)-deltas.maxOf { it.axis(axis) }*scale
            return anchor.axis(axis).coerceIn(minimum,maximum.coerceAtLeast(minimum))
        }
        val moved=if(shiftable) PanelPoint(clamp(0),anchor.y,clamp(2)) else anchor
        val corners=deltas.map { moved+it*scale }
        check(corners.all { p -> (0..2).all { p.axis(it)>=low.axis(it)-0.0001f && p.axis(it)<=high.axis(it)+0.0001f } })
        return PanelFit(moved,scale,corners)
    }
}
