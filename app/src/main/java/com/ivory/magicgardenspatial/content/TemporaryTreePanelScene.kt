package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs

/** Independent temporary host. A future UI_Anchor can own this panel without changing its binding. */
internal class TemporaryTreePanelScene(private val save:(com.ivory.magicgardenspatial.domain.model.PotTransform)->Unit = {},private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    private var grab:Entity?=null
    private var draggingNow=false
    private var visibleNow=false
    private var half=PotVector()
    val dragging get()=draggingNow
    fun beginPress() {}
    private var frame:Entity?=null
    private var root:Entity?=null
    private var panel:Entity?=null
    private var content:SpatialViewContent?=null
    private var placed=false
    fun create(content:SpatialViewContent,attachment:Entity?) {
        val fixed=Entity().apply {setName("MagicTreeUIPresentationFrame")}
        val owner=Entity().apply {setName("MagicTreeUIRoot")}
        this.content=content;frame=fixed;root=owner
        modeLease=modeOwner?.register(fixed)
        content.addEntity(fixed);fixed.addChild(owner)
        attachment?.let {owner.addChild(it);it.enabled=false;panel=it}
        val target=Entity().apply {setName("MagicTreeTitleGrabRegion");enabled=false}
        owner.addChild(target);grab=target
        target.transform().setPosition(Vector3(0f,HEIGHT/2-0.023f,0.008f))
        target.components.set(InteractableComponent())
        target.components.set(CollisionComponent(collisionShape=listOf(
            com.pico.spatial.core.ecs.resource.ShapeResource.createBox(Vector3(WIDTH-0.026f,0.025f,0.008f))),
            physicsMaterial=com.pico.spatial.core.ecs.resource.PhysicsMaterialResource()))
        TreePanelDiagnostics.sharedRoot=owner.id.toString()
        TreePanelDiagnostics.scene=java.lang.ref.WeakReference(this)
        TreePanelDiagnostics.titleHit=false
        Log.i(GARDEN_TAG,"TREE_UI_CREATED root=${owner.id} frame=${fixed.id} panel=${attachment?.id} grab=${target.id}")
    }
    private var plantBound=false
    fun bindToPlant() {
        plantBound=true;visibleNow=false;grab?.enabled=false
    }
    fun sync(attachment:Entity?,scale:Float,visible:Boolean,placement:com.ivory.magicgardenspatial.ui.hud.MainHudPlacementState) {
        if(plantBound) return
        if(modeLease?.registered==false) return
        val fixed=frame ?: return;val owner=root ?: return;val host=attachment ?: return
        val allowed=visible && modeLease?.visible!=false
        if(allowed) {fixed.enabled=true;owner.enabled=true}
        if(host.getParent()!=owner) owner.addChild(host)
        panel=host
        host.transform().setPosition(Vector3.ZERO).setQuaternion(Quat.identity()).setScaleVector(Vector3(scale,scale,scale))
        if(!allowed) {visibleNow=false;host.enabled=false;grab?.enabled=false;TreePanelDiagnostics.sharedVisible=false;return}
        val corner=content?.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,fixed) ?: return
        half=PotVector(abs(corner.x),abs(corner.y),abs(corner.z))
        if(!placement.loaded) return
        val position=com.ivory.magicgardenspatial.ui.magictree.TreePanelPlacement.fit(
            if(placed) owner.transform().position.let {PotVector(it.x,it.y,it.z)} else placement.transform?.position,half)
        if(position!=null) {
            owner.transform().setPosition(Vector3(position.x,position.y,position.z))
            if(!placed) Log.i(GARDEN_TAG,"TREE_UI_PLACED independent=true position=$position half=$half")
            placed=true;TreePanelDiagnostics.sharedPosition=position
        }
        visibleNow=allowed && placed
        host.enabled=visibleNow;grab?.enabled=visibleNow
        TreePanelDiagnostics.sharedVisible=host.enabled
    }
    fun isHit(hit:Entity?):Boolean {
        if(!visibleNow || modeLease?.visible==false) return false
        var node=hit
        while(node!=null) {if(node==grab) return true;node=node.getParent()}
        return false
    }
    fun grabTarget():Entity?=grab
    fun start(hit:Entity?) {draggingNow=isHit(hit);Log.i(GARDEN_TAG,"TREE_UI_DRAG_START accepted=$draggingNow target=${hit?.id}")}
    fun drag(amount:com.pico.spatial.ui.geometry.Offset3D) {
        if(!draggingNow) return
        val converter=content ?: return;val fixed=frame ?: return;val owner=root ?: return
        val delta=converter.convertPosition(Vector3(amount.x,amount.y,amount.z),ViewCoordinateSpace.Global,fixed)-
            converter.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Global,fixed)
        val p=owner.transform().position
        val next=com.ivory.magicgardenspatial.ui.magictree.TreePanelPlacement.fit(PotVector(p.x+delta.x,p.y+delta.y,p.z+delta.z),half) ?: return
        owner.transform().setPosition(Vector3(next.x,next.y,next.z));TreePanelDiagnostics.sharedPosition=next
        // Refresh attachment transform after a direct ECS move, as on the production panels.
        panel?.transform()?.setPosition(Vector3.ZERO)
        Log.i(GARDEN_TAG,"TREE_UI_DRAG_DELTA delta=$delta position=$next")
    }
    fun release() {
        if(!draggingNow) return
        draggingNow=false
        val p=root?.transform()?.position ?: return
        save(com.ivory.magicgardenspatial.domain.model.PotTransform(PotVector(p.x,p.y,p.z)))
        Log.i(GARDEN_TAG,"TREE_UI_DRAG_END position=$p")
    }
    fun diagnose() {
        val owner=root ?: return;val physics=owner.scene ?: return
        val hits=physics.rayCast(Vector3(0f,HEIGHT/2-0.023f,0.06f),Vector3(0f,0f,-1f),0.12f,
            com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
            com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
        TreePanelDiagnostics.titleHit=hits.any {isHit(it.entity)}
        Log.i(GARDEN_TAG,"TREE_UI_NATIVE root=${owner.id} attached=${panel?.getParent()==owner} enabled=${panel?.enabled} grabHit=${TreePanelDiagnostics.titleHit}")
    }
    fun destroy() {
        release()
        modeOwner?.release(frame,modeLease);modeLease=null
        if(TreePanelDiagnostics.scene?.get()===this) {TreePanelDiagnostics.scene=null;TreePanelDiagnostics.sharedVisible=false}
        Log.i(GARDEN_TAG,"TREE_UI_OWNER_DISPOSE root=${root?.id} panel=${panel?.id}")
        panel?.let {host -> if(host.getParent()==root) root?.removeChild(host)}
        frame?.destroy();frame=null;root=null;panel=null;content=null;grab=null;placed=false;visibleNow=false
    }
    companion object {
        const val ID="shared-magic-tree-440x280"
        const val WIDTH=0.28f
        const val HEIGHT=WIDTH*280f/440f
    }
}

internal object TreePanelDiagnostics {
    @Volatile var scene:java.lang.ref.WeakReference<TemporaryTreePanelScene>?=null
    @Volatile var titleHit=false
    @Volatile var sharedRoot=""
    @Volatile var fullRoot=""
    @Volatile var sharedMenuRoot=""
    @Volatile var fullMenuRoot=""
    @Volatile var sharedPosition=PotVector()
    @Volatile var sharedVisible=false
}
