package com.ivory.magicgardenspatial.content

import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.min

/** Reuses the approved independent attachment-owner pattern. No head tracking or new container. */
internal class DeveloperPanelScene(private val full:Boolean,private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    private var frame:Entity?=null
    private var access:Entity?=null
    private var panel:Entity?=null
    private var content:SpatialViewContent?=null
    private var reported:Pair<Boolean,Boolean>?=null
    /** v1.1: the DEV entry is a button in the system menu; the separate DEV button canvas stays hidden. */
    var accessShown=false
    fun create(content:SpatialViewContent,access:Entity?,panel:Entity?) {
        check(frame==null)
        this.content=content;this.access=access;this.panel=panel
        frame=Entity().apply {setName(if(full) "FullDeveloperOwner" else "SharedDeveloperOwner");modeLease=modeOwner?.register(this);content.addEntity(this)
            access?.let {addChild(it);it.enabled=false};panel?.let {addChild(it);it.enabled=false}}
        android.util.Log.i("MagicGardenDeveloper","DEV_OWNER created full=$full root=${frame?.id} panel=${panel?.id} attached=${panel?.getParent()===frame}")
    }
    fun sync(accessScale:Float,panelScale:Float,visible:Boolean,open:Boolean,
        access:Entity?=this.access,panel:Entity?=this.panel) {
        if(modeLease?.registered==false) return
        val owner=frame ?: return
        fun bind(previous:Entity?,current:Entity?):Entity? {
            if(current==null) return previous
            if(previous!==current && previous?.getParent()===owner) {
                previous.enabled=false;owner.removeChild(previous)
            }
            if(current.getParent()!==owner) owner.addChild(current)
            return current
        }
        this.access=bind(this.access,access);this.panel=bind(this.panel,panel)
        val allowed=visible && modeLease?.visible!=false
        owner.enabled=allowed
        // Entry availability is independent of whether the larger tools panel fits yet.
        this.access?.enabled=allowed && accessShown
        this.panel?.enabled=allowed && open
        var width=if(full) .60f else .52f
        var accessPosition=Vector3(.55f,1.95f,-1.15f)
        var panelPosition=Vector3(0f,1.28f,-1.05f)
        if(!full) {
            val corner=content?.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,owner) ?: return
            val x=abs(corner.x);val y=abs(corner.y);val z=abs(corner.z)
            width=min(width,min(2*x-.032f,(2*y-.10f)*760/900))
            accessPosition=Vector3(0f,y-.026f,z*.88f)
            panelPosition=Vector3(0f,-.025f,z*.86f)
        }
        this.access?.apply {transform().setPosition(accessPosition).setScaleVector(Vector3(accessScale,accessScale,accessScale));enabled=allowed && accessShown}
        if(width<=0 || !width.isFinite()) {this.panel?.enabled=false;return}
        val fitted=panelScale*width/(if(full) .60f else .52f)
        this.panel?.apply {transform().setPosition(panelPosition).setScaleVector(Vector3(fitted,fitted,fitted));enabled=allowed && open}
        if(reported!=(visible to open)) {
            reported=visible to open
            android.util.Log.i("MagicGardenDeveloper","DEV_OWNER full=$full visible=$visible open=$open attached=${panel?.getParent()===owner} inScene=${panel?.scene!=null} enabled=${panel?.enabled} position=$panelPosition scale=$fitted")
        }
    }
    fun destroy() {
        modeOwner?.release(frame,modeLease);modeLease=null
        android.util.Log.i("MagicGardenDeveloper","DEV_OWNER disposed full=$full root=${frame?.id}")
        listOfNotNull(access,panel).forEach {if(it.getParent()===frame) {it.enabled=false;frame?.removeChild(it)}}
        frame?.destroy();frame=null;access=null;panel=null;content=null
    }
    companion object {const val Access="developer-access-220x80";const val Panel="developer-panel-760x900"}
}
