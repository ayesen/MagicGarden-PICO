package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.domain.surface.DetectedSurface

/**
 * Which wall frame a completed stem is shown on, and whether it may be shown (MVP B5). Pure state; the
 * renderer owns the native objects and runs the support check on a worker.
 *
 * A stroke is admitted only on a finite wall that supports it ([admitted] is that wall mesh). After its
 * source is saved, the session binds it like a restored stroke: to the wall snapshot frozen at commit time
 * (and the world anchor once it exists). From then on live plane refinements and local-axis swaps of the
 * detected plane no longer touch it. Until that moment the stem follows the live wall, and a changed mesh
 * is rechecked without hiding the stem in between; an unsupported result still hides it.
 */
class IvyStemSupport(private val planeId:String,private val admitted:DetectedSurface) {
    /** Key into the wall map: the live plane ID, or the frozen frame ID after [rebind]. */
    var wallId:String=planeId; private set
    var checked:DetectedSurface=admitted; private set
    var valid=true; private set
    val frozen get()=wallId!=planeId

    /**
     * Moves the stem to a frozen frame. Accepted only when the frame is the mesh the stroke was admitted on
     * (IDs aside), so no support is assumed that was not validated at commit.
     */
    fun rebind(frame:IvyWall):Boolean {
        if(frame.id==wallId) return true
        if(!frame.valid || frame.local.copy(id=admitted.id)!=admitted) return false
        wallId=frame.id;checked=frame.local;valid=true
        return true
    }
    /** @return the mesh to recheck when the wall geometry changed, else null. Visibility is kept meanwhile. */
    fun changed(wall:IvyWall?):DetectedSurface? {
        if(wall==null || checked==wall.local) return null
        checked=wall.local
        return wall.local
    }
    /** Result of the recheck for [mesh]; ignored when a newer mesh or a rebind has replaced it. */
    fun resolved(mesh:DetectedSurface,supported:Boolean) { if(checked==mesh) valid=supported }
    fun visible(tracking:Boolean,wall:IvyWall?)=tracking && wall?.valid==true && valid
}
