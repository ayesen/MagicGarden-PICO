package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay

/**
 * Headset QA P0-2: in Plant/Erase mode the detected walls are ray targets. A panel whose default position is
 * behind a real wall (a wall 1.2 m away, a panel 1.65 m away) can then no longer be pointed at. This pure rule
 * pulls a panel towards the player until every checked point of it is in front of the detected walls.
 */
object FullUiReach {
    const val CLEARANCE=0.20f
    const val MIN_DISTANCE=0.45f

    /**
     * @param halfWidth half of the panel width along Stage X (the panel faces +Z and is not rotated).
     * @return [panel] itself when it is already reachable, otherwise the nearest reachable point on the
     * line from [head] to [panel].
     */
    fun reachable(head:SurfacePoint,panel:SurfacePoint,walls:Collection<IvyWall>,halfWidth:Float=0f):SurfacePoint {
        if(!head.finite() || !panel.finite()) return panel
        val centre=panel-head; val length=centre.length()
        if(length<1e-3f) return panel
        var scale=1f
        for(offset in listOf(0f,-halfWidth,halfWidth).distinct()) {
            val target=SurfacePoint(panel.x+offset,panel.y,panel.z)
            val ray=target-head; val distance=ray.length()
            if(distance<1e-3f) continue
            val direction=ray*(1f/distance)
            for(wall in walls) {
                val hit=wall.hit(SurfaceRay(head,direction)) ?: continue
                if(hit.distance<=0f || hit.distance>distance+CLEARANCE) continue
                scale=minOf(scale,(hit.distance-CLEARANCE)/distance)
            }
        }
        if(scale>=1f) return panel
        val kept=maxOf(scale,MIN_DISTANCE/length).coerceAtMost(1f)
        return head+centre*kept
    }
}
