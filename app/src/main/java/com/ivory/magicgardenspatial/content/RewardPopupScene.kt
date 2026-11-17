package com.ivory.magicgardenspatial.content

import android.util.Log
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlin.math.min

/**
 * Independent owner of the reward popup canvas (same attachment-owner pattern as the DEV panel).
 * Not movable and never a plant: hosts register the canvas as a panel so plant gestures skip it.
 * The canvas is disabled whenever no popup is due, so an empty canvas never intercepts a ray.
 */
internal class RewardPopupScene(private val full:Boolean,private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    private var frame:Entity?=null
    private var panel:Entity?=null
    private var content:SpatialViewContent?=null
    private var reported:String?=null
    fun create(content:SpatialViewContent,panel:Entity?) {
        check(frame==null)
        this.content=content;this.panel=panel
        frame=Entity().apply {setName(if(full) "FullRewardPopupOwner" else "SharedRewardPopupOwner");modeLease=modeOwner?.register(this);content.addEntity(this)
            panel?.let {addChild(it);it.setName("RewardPopupPanel");it.enabled=false}}
    }
    /**
     * [dpToMeters] = metres per dp of the canvas at scale 1. Shared: front-centre of the volume at the
     * comfortable menu height. Full: [fullPosition] (Stage-local centre), chosen once per popup by the host.
     */
    fun sync(dpToMeters:Float,visible:Boolean,panel:Entity?=this.panel,fullPosition:Vector3?=null) {
        if(modeLease?.registered==false) return
        val owner=frame ?: return
        if(panel!=null && this.panel!==panel) {
            this.panel?.let {if(it.getParent()===owner) {it.enabled=false;owner.removeChild(it)}}
            this.panel=panel
        }
        val current=this.panel ?: return
        if(current.getParent()!==owner) owner.addChild(current)
        val allowed=visible && modeLease?.visible!=false
        owner.enabled=allowed
        var width=if(full) FullWidth else SharedWidth
        val position=if(full) fullPosition ?: run {current.enabled=false;return} else {
            val corner=content?.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,owner) ?: run {current.enabled=false;return}
            val x=abs(corner.x);val y=abs(corner.y);val z=abs(corner.z)
            width=min(width,min(2*x-.04f,(2*y-.04f)*WIDTH_DP/HEIGHT_DP))
            Vector3(0f,y*com.ivory.magicgardenspatial.domain.model.UiComfortDefaults.SharedMenuHeightFraction,z*.90f)
        }
        if(width<=0 || !width.isFinite() || dpToMeters<=0) {current.enabled=false;return}
        val scale=width/(WIDTH_DP*dpToMeters)
        current.transform().setPosition(position).setScaleVector(Vector3(scale,scale,scale))
        current.enabled=allowed
        val key="$allowed:$position:$width"
        if(reported!=key) {reported=key;Log.i(GARDEN_TAG,"REWARD_POPUP space=${if(full) "Full" else "Shared"} visible=$allowed position=$position widthMeters=$width enabled=${current.enabled}")}
    }
    fun destroy() {
        modeOwner?.release(frame,modeLease);modeLease=null
        panel?.let {if(it.getParent()===frame) {it.enabled=false;frame?.removeChild(it)}}
        frame?.destroy();frame=null;panel=null;content=null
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
