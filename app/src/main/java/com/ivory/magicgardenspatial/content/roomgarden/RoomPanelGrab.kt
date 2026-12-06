package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.content.transform
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.ui.hud.MainHudPlacementState
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D

/** Title-only native target. Owns its collider, never the SDK attachment or another plant. */
internal class RoomPanelGrab(private val name:String,private val width:Float,private val titleY:Float,
    private val titleHeight:Float,private val save:(PotTransform)->Unit,
    /** v1.1: the target's centre, left (-) or right (+) of the panel centre, so it leaves room for a button in the title line. */
    private val titleX:Float=0f) {
    private var target:Entity?=null
    private var panel:Entity?=null
    private var scene:RoomGardenScene?=null
    private var placed=false
    var dragging=false;private set
    fun sync(scene:RoomGardenScene,panel:Entity?,placement:MainHudPlacementState) {
        if(!scene.presented()) return
        panel ?: return
        this.scene=scene;this.panel=panel
        if(target==null) {
            target=Entity().apply {
                setName(name);components.set(InteractableComponent())
                components.set(CollisionComponent(collisionShape=listOf(ShapeResource.createBox(Vector3(width,titleHeight,.008f))),
                    physicsMaterial=PhysicsMaterialResource()))
                scene.registerPanel(this)
            }
            Log.i("MagicGardenInput","ROOM_UI_GRAB_CREATED name=$name target=${target?.id} panel=${panel.id}")
        }
        if(!placed && placement.loaded) {
            placement.transform?.position?.takeIf {listOf(it.x,it.y,it.z).all(Float::isFinite)}?.let {
                panel.transform().setPosition(Vector3(it.x.coerceIn(-3f,3f),it.y.coerceIn(.3f,2.6f),it.z.coerceIn(-4f,-.4f)))
            }
            placed=true
        }
        follow();target?.enabled=placed && panel.enabled
    }
    private fun follow() {
        val p=panel?.transform()?.position ?: return
        target?.transform()?.setPosition(p+Vector3(titleX,titleY,.008f))
    }
    fun isHit(hit:Entity?)=scene?.presented()==true && hit!=null && hit==target && target?.enabled==true
    fun start(hit:Entity?) {dragging=isHit(hit);Log.i("MagicGardenInput","ROOM_UI_DRAG_START name=$name accepted=$dragging")}
    fun drag(amount:Offset3D) {
        if(!dragging) return
        val delta=scene?.parentDelta(Vector3(amount.x,amount.y,amount.z)) ?: return
        val host=panel ?: return;val p=host.transform().position+delta
        if(!listOf(p.x,p.y,p.z).all(Float::isFinite)) return
        host.transform().setPosition(Vector3(p.x.coerceIn(-3f,3f),p.y.coerceIn(.3f,2.6f),p.z.coerceIn(-4f,-.4f)))
        follow();Log.i("MagicGardenInput","ROOM_UI_DRAG_DELTA name=$name position=${host.transform().position}")
    }
    fun release() {
        if(!dragging) return
        dragging=false
        panel?.transform()?.position?.let {save(PotTransform(PotVector(it.x,it.y,it.z)))}
        Log.i("MagicGardenInput","ROOM_UI_DRAG_END name=$name")
    }
    /** v1.1 "Reset layout": back to [position] (the default place), saved like a drag. */
    fun reset(position:Vector3) {
        release()
        val host=panel ?: return
        host.transform().setPosition(position);follow()
        save(PotTransform(PotVector(position.x,position.y,position.z)))
        Log.i("MagicGardenInput","ROOM_UI_RESET name=$name position=$position")
    }
    fun close() {release();target?.destroy();target=null;panel=null;scene=null;placed=false}
}
