package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.PanelBounds
import com.ivory.magicgardenspatial.domain.model.PanelOffset
import com.ivory.magicgardenspatial.content.roomgarden.FullHead
import com.ivory.magicgardenspatial.content.roomgarden.PanelFacingHold
import com.ivory.magicgardenspatial.content.roomgarden.quat
import com.ivory.magicgardenspatial.domain.model.PanelFacing
import com.ivory.magicgardenspatial.domain.model.PopupPlacement
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.min

/**
 * Independent owner of the reward popup canvas (same attachment-owner pattern as the DEV panel).
 * Never a plant: hosts register the canvas as a panel so plant gestures skip it.
 * The canvas is disabled whenever no popup is due, so an empty canvas never intercepts a ray.
 *
 * v1.1: the player can move it by the bar under it ([bar]). The moved place is kept only while this popup
 * is shown; the next popup starts at the default place again. Nothing is saved.
 */
internal class RewardPopupScene(private val full:Boolean,private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    private var frame:Entity?=null
    private var panel:Entity?=null
    private var content:SpatialViewContent?=null
    private var reported:String?=null
    val bar=PanelGrabBar(if(full) "FullRewardPopupBar" else "SharedRewardPopupBar",full,if(full) "Full:Popup" else "Shared:Popup")
    private var dragOffset=Vector3.ZERO
    private var dragKey:Any?=null
    private var last:Last?=null
    private class Last(val dpToMeters:Float,val visible:Boolean,val pose:PopupPlacement.Pose?,val key:Any?,val head:PotVector?)
    private val facing=PanelFacingHold()
    /** Test/diagnostic: the panel centre last applied (owner metres) and its turn about the vertical axis; the entity. */
    var applied:Pair<Vector3,Float>?=null;private set
    val entity get()=panel
    fun create(content:SpatialViewContent,panel:Entity?) {
        check(frame==null)
        this.content=content;this.panel=panel
        frame=Entity().apply {setName(if(full) "FullRewardPopupOwner" else "SharedRewardPopupOwner");modeLease=modeOwner?.register(this);content.addEntity(this)
            panel?.let {addChild(it);it.setName("RewardPopupPanel");it.enabled=false}}
    }
    /**
     * [dpToMeters] = metres per dp of the canvas at scale 1. Shared: front-centre of the volume at the
     * comfortable menu height, facing the front of the volume (the Workspace has no head tracking). Full:
     * [fullPose] (Stage-local centre), chosen once per popup by the host; its direction is worked out here from
     * where the popup is and where the head is ([PanelFacing]), also while it is dragged. [fallbackHead]: the
     * assumed player place when there is no head sample. [key] identifies the popup: a new key forgets the last drag.
     */
    fun sync(dpToMeters:Float,visible:Boolean,panel:Entity?=this.panel,fullPose:PopupPlacement.Pose?=null,key:Any?=null,fallbackHead:PotVector?=null) {
        if(modeLease?.registered==false) return
        val owner=frame ?: return
        if(panel!=null && this.panel!==panel) {
            this.panel?.let {if(it.getParent()===owner) {it.enabled=false;owner.removeChild(it)}}
            this.panel=panel
        }
        if(key!=dragKey) {dragKey=key;dragOffset=Vector3.ZERO}
        last=Last(dpToMeters,visible,fullPose,key,fallbackHead)
        val current=this.panel ?: return
        if(current.getParent()!==owner) owner.addChild(current)
        val allowed=visible && modeLease?.visible!=false
        owner.enabled=allowed
        var width=if(full) FullWidth else SharedWidth
        var half:Vector3?=null
        val base=if(full) fullPose?.let {Vector3(it.x,it.y,it.z)} ?: run {current.enabled=false;bar.hide();return} else {
            val corner=content?.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,owner) ?: run {current.enabled=false;bar.hide();return}
            val x=abs(corner.x);val y=abs(corner.y);val z=abs(corner.z)
            half=Vector3(x,y,z)
            width=min(width,min(2*x-.04f,(2*y-.04f)*WIDTH_DP/HEIGHT_DP))
            Vector3(0f,y*com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.SharedMenuHeightFraction,z*.90f)
        }
        if(width<=0 || !width.isFinite() || dpToMeters<=0) {current.enabled=false;bar.hide();return}
        val height=width*HEIGHT_DP/WIDTH_DP
        var position=Vector3(base.x+dragOffset.x,base.y+dragOffset.y,base.z+dragOffset.z)
        // Workspace: a dragged popup stays inside the volume. An untouched popup keeps its place exactly.
        half?.takeIf {dragged}?.let {h ->
            position=Vector3(position.x+PanelBounds.correction(position.x,width/2,h.x),
                position.y+PanelBounds.correction(position.y-PanelGrabBar.DROP,height/2+PanelGrabBar.DROP,h.y),
                position.z+PanelBounds.correction(position.z,PanelGrabBar.DEPTH,h.z))
            dragOffset=Vector3(position.x-base.x,position.y-base.y,position.z-base.z)
        }
        val towards=if(full) facing.update(position,allowed,FullHead.inFrameOf(owner,fallbackHead)) else PanelFacing.Turn()
        val yaw=towards.yaw
        val turn=towards.quat()
        val scale=width/(WIDTH_DP*dpToMeters)
        current.transform().setPosition(position).setQuaternion(turn).setScaleVector(Vector3(scale,scale,scale))
        current.enabled=allowed
        applied=position to yaw
        // The bar sits under the panel's bottom edge, a little in front of it, turned with it.
        val down=height/2+PanelGrabBar.DROP
        bar.place(owner,position+towards.rotation.turn(Vector3(0f,-down,PanelGrabBar.FRONT)),allowed,turn)
        val key2="$allowed:$position:$width:$yaw"
        if(reported!=key2) {reported=key2;Log.i(GARDEN_TAG,"REWARD_POPUP space=${if(full) "Full" else "Shared"} visible=$allowed position=$position yaw=$yaw widthMeters=$width dragged=$dragged enabled=${current.enabled}")}
    }
    /** A drag distance in owner metres. Display only. */
    fun dragBy(delta:Vector3) {
        val l=PanelOffset.LIMIT
        var next=Vector3((dragOffset.x+delta.x).coerceIn(-l,l),(dragOffset.y+delta.y).coerceIn(-l,l),(dragOffset.z+delta.z).coerceIn(-l,l))
        // Headset round: the panel stays within the player's reach while it is dragged (PanelReach).
        val base=last?.pose?.let {PotVector(it.x,it.y,it.z)}
        val owner=frame
        if(full && base!=null && owner!=null) {
            val clamped=com.ivory.magicgardenspatial.domain.model.PanelReach.clamp(PotVector(base.x+next.x,base.y+next.y,base.z+next.z),FullHead.inFrameOf(owner,last?.head),base) ?: return
            next=Vector3(clamped.x-base.x,clamped.y-base.y,clamped.z-base.z)
        }
        if(!(next.x.isFinite() && next.y.isFinite() && next.z.isFinite())) return
        dragOffset=next
        last?.let {sync(it.dpToMeters,it.visible,panel,it.pose,it.key,it.head)}
    }
    /** "Reset layout": back to the default place. */
    fun resetDrag() {
        dragOffset=Vector3.ZERO
        last?.let {sync(it.dpToMeters,it.visible,panel,it.pose,it.key,it.head)}
    }
    val dragged get()=dragOffset.x!=0f || dragOffset.y!=0f || dragOffset.z!=0f
    fun destroy() {
        bar.close()
        modeOwner?.release(frame,modeLease);modeLease=null
        panel?.let {if(it.getParent()===frame) {it.enabled=false;frame?.removeChild(it)}}
        frame?.destroy();frame=null;panel=null;content=null;last=null
    }
    companion object {
        const val ID="reward-popup-520x440"
        const val WIDTH_DP=520
        const val HEIGHT_DP=440
        const val SharedWidth=.44f
        const val FullWidth=.50f
        /** Full Space: distance in front of the sampled head position and drop of the panel centre below the eyes. */
        const val FullDistance=1.0f
        const val FullBelowEye=.05f
    }
}
