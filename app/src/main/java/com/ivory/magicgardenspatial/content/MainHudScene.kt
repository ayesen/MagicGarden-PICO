package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import com.pico.spatial.ui.geometry.Offset3D
import kotlin.math.abs
import com.ivory.magicgardenspatial.ui.hud.MainHudDiagnostics
import com.ivory.magicgardenspatial.ui.hud.HudNativeStatus
import com.ivory.magicgardenspatial.ui.hud.MainHudGrab
import com.ivory.magicgardenspatial.ui.hud.MainHudDragPolicy
import com.ivory.magicgardenspatial.ui.designsystem.GardenPalette
import com.pico.spatial.core.math.Color4

/** Independent attachment owner. Uses the same RayBasedPinch drag stream as production plants. */
internal class MainHudScene(private val save: (PotTransform) -> Unit,private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    private var root: Entity? = null
    private var placementOwner: Entity? = null
    private var panel: Entity? = null
    private var content: SpatialViewContent? = null
    private var placed = false
    private var lastDiagnostic: String? = null
    private var expectedScale = 1f
    private var attachmentSynchronized = false
    private var presented=true
    private val input = MainHudDragPolicy()
    private var grabRegion: Entity? = null
    private var grabMaterial: UnlitMaterial? = null
    val dragging get() = input.dragging
    val suppressEnter get() = input.suppressEnter

    fun create(content: SpatialViewContent, attachment: Entity?, scale: Float) {
        check(root == null)
        MainHudDiagnostics.scene=java.lang.ref.WeakReference(this)
        MainHudDiagnostics.painted=false;MainHudDiagnostics.canvasWidth=0;MainHudDiagnostics.canvasHeight=0
        MainHudDiagnostics.titleRayHit=false; MainHudDiagnostics.buttonRayBlocked=false
        if(attachment==null) Log.e(GARDEN_TAG,"HUD_NOT_ATTACHED attachment missing at creation")
        val host = checkNotNull(attachment)
        require(scale.isFinite() && scale>0f)
        expectedScale=scale
        host.enabled = false
        // Register an active owner, like GardenScene. Gate the panel, not its registration ancestor.
        val owner = Entity().apply { setName("MagicGardenMainHud") }
        TreePanelDiagnostics.sharedMenuRoot=owner.id.toString()
        val frame = Entity().apply { setName("MainHudPlacementOwner") }
        placementOwner=frame
        this.content = content; root = owner; panel = host
        modeLease=modeOwner?.register(frame)
        content.addEntity(frame); frame.addChild(owner)
        owner.addChild(host)
        host.setName("MagicGardenMainHudPanel")
        host.transform().setScaleVector(Vector3(scale,scale,scale))
        // A title-only native target sits IN FRONT of the 2D canvas. The button has no overlaid collider.
        val grab=Entity().apply { setName("MainHudTitleGrabRegion"); enabled=false }
        owner.addChild(grab); grabRegion=grab
        grab.transform().setPosition(Vector3(0f,MainHudGrab.centerY,MainHudGrab.FrontZ))
        grab.components.set(InteractableComponent())
        grab.components.set(CollisionComponent(
            collisionShape=listOf(ShapeResource.createBox(Vector3(MainHudGrab.widthMeters,MainHudGrab.heightMeters,MainHudGrab.Depth))),
            physicsMaterial=PhysicsMaterialResource()))
        val gold=GardenPalette.MagicGold
        val material=UnlitMaterial.create().apply { setBaseColor(Color4(gold.red,gold.green,gold.blue,1f)) }
        grabMaterial=material
        grab.addChild(ModelEntity(MeshResource.createBox(Vector3(0.0025f,MainHudGrab.heightMeters*0.65f,0.002f)),material).apply {
            setName("MainHudGrabRail")
            transform().setPosition(Vector3(-MainHudGrab.widthMeters/2+0.004f,0f,MainHudGrab.Depth/2))
        })
        Log.i(GARDEN_TAG,"HUD_GRAB_READY entity=${grab.id} centerY=${MainHudGrab.centerY} frontZ=${MainHudGrab.FrontZ} size=${MainHudGrab.widthMeters}x${MainHudGrab.heightMeters} buttonTop=${MainHudGrab.buttonTopY}")
        diagnose("created")
    }

    fun diagnose(reason: String, currentAttachment: Entity? = panel) {
        val owner = root
        val host = panel
        val frame=placementOwner
        val half=halfExtent()
        // ECS visualBounds excludes this 2D attachment. Convert its declared physical corners instead.
        val corners=if(host!=null && frame!=null) listOf(-1f,1f).flatMap { x -> listOf(-1f,1f).map { y ->
            host.convertPositionTo(Vector3(x*MainHudPlacement.WIDTH/(2*expectedScale),
                y*MainHudPlacement.HEIGHT/(2*expectedScale),0f),frame)
        } } else emptyList()
        val width=if(corners.isEmpty()) 0f else corners.maxOf { it.x }-corners.minOf { it.x }
        val height=if(corners.isEmpty()) 0f else corners.maxOf { it.y }-corners.minOf { it.y }
        val inside=half!=null && corners.isNotEmpty() && corners.all {
            it.x.isFinite() && it.y.isFinite() && it.z.isFinite() &&
                abs(it.x)<=half.x+0.0001f && abs(it.y)<=half.y+0.0001f && abs(it.z)<=half.z+0.0001f
        }
        val forward=if(host!=null && frame!=null)
            (host.convertPositionTo(Vector3(0f,0f,1f),frame)-host.convertPositionTo(Vector3.ZERO,frame)).z>0f else false
        val p=owner?.transform()?.position
        val status=HudNativeStatus(created=owner!=null,attached=host?.getParent()==owner && owner!=null,
            inScene=owner?.scene!=null && host?.scene!=null,enabled=frame?.enabled==true && owner?.enabled==true && host?.enabled==true,
            insideVolume=inside,correctScale=abs(width-MainHudPlacement.WIDTH)<0.001f && abs(height-MainHudPlacement.HEIGHT)<0.001f,
            forwardFacing=forward,synchronized=attachmentSynchronized,
            position=p?.let { PotVector(it.x,it.y,it.z) } ?: PotVector(),half=half ?: PotVector(),widthMeters=width,heightMeters=height)
        MainHudDiagnostics.native=status
        val issues=buildList {
            if(!status.created) add("NOT_CREATED")
            if(!status.attached || !status.inScene) add("NOT_ATTACHED")
            if(!status.enabled) add("HIDDEN")
            if(!inside) add("OUTSIDE_VOLUME")
            if(!status.correctScale) add("WRONG_SCALE")
            if(!forward) add("FACING_AWAY")
            if(!MainHudDiagnostics.painted || MainHudDiagnostics.canvasWidth<=0 || MainHudDiagnostics.canvasHeight<=0) add("CANVAS_NOT_PAINTED")
        }
        val line = "HUD_NATIVE reason=$reason created=${owner!=null} placed=$placed " +
            "root=${owner?.id} rootScene=${owner?.scene!=null} rootEnabled=${owner?.enabled} rootPose=${owner?.transform()?.position} " +
            "panel=${host?.id} current=${currentAttachment?.id} parent=${host?.getParent()?.id} attached=${host?.getParent()==owner && owner!=null} " +
            "panelScene=${host?.scene!=null} panelEnabled=${host?.enabled} local=${host?.transform()?.position} " +
            "rotation=${host?.transform()?.quaternion} scale=${host?.transform()?.scaleVector} volume=$half " +
            "physical=${width}x$height insideVolume=$inside forwardFacing=$forward synchronized=$attachmentSynchronized " +
            "canvas=${MainHudDiagnostics.canvasWidth}x${MainHudDiagnostics.canvasHeight} painted=${MainHudDiagnostics.painted} issues=$issues"
        if(line!=lastDiagnostic) { Log.i(GARDEN_TAG,line); lastDiagnostic=line }
    }

    fun syncAttachment(attachment: Entity?, scale: Float, visible:Boolean=true) {
        if(modeLease?.registered==false) return
        presented=visible && modeLease?.visible!=false
        val owner = root ?: return
        val host = attachment ?: return
        require(scale.isFinite() && scale>0f)
        expectedScale=scale
        if(presented) {placementOwner?.enabled=true;owner.enabled=true}
        if(panel !== host || host.getParent()!=owner) {
            panel?.takeIf { it !== host }?.enabled = false
            owner.addChild(host); panel = host
        }
        host.transform().setPosition(Vector3.ZERO).setQuaternion(Quat.identity())
            .setScaleVector(Vector3(scale,scale,scale))
        host.enabled = placed && presented
        grabRegion?.enabled = placed && presented
        attachmentSynchronized=true
        diagnose("synced",host)
    }

    private fun halfExtent(): PotVector? {
        val frame = placementOwner ?: return null
        val corner = content?.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,frame) ?: return null
        return PotVector(abs(corner.x),abs(corner.y),abs(corner.z))
    }

    fun place(saved: PotTransform?, initialReference: PotVector, obstacles: () -> List<HudBox>) {
        if(modeLease?.registered==false) return
        if (placed) return
        val owner = root ?: return
        val half = halfExtent() ?: return
        val position = saved?.let {MainHudPlacement.constrain(it.position,half)}
            ?: MainHudPlacement.initial(initialReference,half,obstacles())
        if (position == null) { Log.w(GARDEN_TAG,"HUD_NO_FIT half=$half"); return }
        Log.i(GARDEN_TAG,"HUD_RESTORE source=${if(saved==null) "default" else "saved"} saved=${saved?.position} applied=$position clamped=${saved!=null && saved.position!=position}")
        // This milestone supports translation only, like the production plant drag gesture.
        owner.applyTransform(PotTransform(position))
        owner.enabled = true; panel?.enabled = true; grabRegion?.enabled=true; placed = true
        // Recover invalid/out-of-volume placement in memory; retain the source until a manual move.
        if (saved == null) save(PotTransform(position))
        Log.i(GARDEN_TAG,"HUD_PLACED restored=${saved!=null} position=$position half=$half")
        diagnose("placed")
    }

    /** v1.1 "Reset layout": the menu returns to the default place for the Workspace as it is now, saved like a drag. */
    fun resetPlacement(initialReference: PotVector, obstacles: () -> List<HudBox>): Boolean {
        if(modeLease?.registered==false || !placed) return false
        val owner = root ?: return false
        val half = halfExtent() ?: return false
        release()
        // The menu itself is not an obstacle for its own default place.
        val host=panel; val shown=host?.enabled==true
        host?.enabled=false; grabRegion?.enabled=false
        val position=try { MainHudPlacement.initial(initialReference,half,obstacles()) } finally { host?.enabled=shown; grabRegion?.enabled=shown }
        if(position==null) { Log.w(GARDEN_TAG,"HUD_RESET_NO_FIT half=$half"); return false }
        owner.applyTransform(PotTransform(position)); save(PotTransform(position))
        syncAttachment(panel,expectedScale)
        Log.i(GARDEN_TAG,"HUD_RESET position=$position")
        return true
    }

    fun isHit(hit: Entity?): Boolean {
        if (!placed || !presented || modeLease?.visible==false) return false
        var node = hit
        while (node != null) { if (node == grabRegion) return true; node = node.getParent() }
        return false
    }

    fun diagnoseDragTarget(hit: Entity?): Boolean {
        val accepted=isHit(hit)
        if(accepted || hit==panel || hit==root) Log.i(GARDEN_TAG,
            "HUD_INPUT_TARGET target=${hit?.id} name=${hit?.getName()} accepted=$accepted route=${if(accepted) "native_title" else "panel_ui"}")
        return accepted
    }
    fun diagnoseGrabRegion() {
        val owner=root ?: return
        val physics=owner.scene ?: return
        if(!placed) return
        fun hits(y: Float)=physics.rayCast(Vector3(0f,y,0.06f),Vector3(0f,0f,-1f),0.12f,
            com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
            com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
        val title=hits(MainHudGrab.centerY)
        val button=hits(MainHudGrab.buttonCenterY)
        MainHudDiagnostics.titleRayHit=title.any { isHit(it.entity) }
        MainHudDiagnostics.buttonRayBlocked=button.any { isHit(it.entity) }
        Log.i(GARDEN_TAG,"HUD_GRAB_RAYS titleHit=${MainHudDiagnostics.titleRayHit} buttonBlocked=${MainHudDiagnostics.buttonRayBlocked} titleHits=${title.map { it.entity.getName()+":"+it.distance }} buttonHits=${button.map { it.entity.getName()+":"+it.distance }}")
    }
    fun beginPress(source: String = "scene") {
        input.beginPress()
        Log.i(GARDEN_TAG,"HUD_INPUT_PRESS source=$source active=$dragging")
    }
    fun grabTarget():Entity?=grabRegion
    fun start(hit: Entity?) {
        if (!input.start(isHit(hit))) { Log.i(GARDEN_TAG,"HUD_DRAG_REJECT target=${hit?.id} active=$dragging"); return }
        val green=GardenPalette.SageGreen
        grabMaterial?.setBaseColor(Color4(green.red,green.green,green.blue,1f))
        MainHudDiagnostics.dragStarts++
        Log.i(GARDEN_TAG,"HUD_DRAG_START target=${hit?.id} name=${hit?.getName()}")
    }
    fun drag(amount: Offset3D) {
        if (!dragging) return
        val owner = root ?: run { Log.w(GARDEN_TAG,"HUD_DRAG_UNAVAILABLE reason=owner"); return }
        val converter = content ?: run { Log.w(GARDEN_TAG,"HUD_DRAG_UNAVAILABLE reason=converter"); return }
        val frame = placementOwner ?: run { Log.w(GARDEN_TAG,"HUD_DRAG_UNAVAILABLE reason=frame"); return }
        val half = halfExtent() ?: run { Log.w(GARDEN_TAG,"HUD_DRAG_UNAVAILABLE reason=volume"); return }
        val delta = converter.convertPosition(Vector3(amount.x,amount.y,amount.z),ViewCoordinateSpace.Global,frame) -
            converter.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Global,frame)
        val p = owner.transform().position
        val next = input.move(PotVector(p.x,p.y,p.z),PotVector(delta.x,delta.y,delta.z),half)
        if(next==null) { Log.w(GARDEN_TAG,"HUD_DRAG_INVALID pixels=$amount delta=$delta"); return }
        MainHudDiagnostics.dragUpdates++
        if(next!=PotVector(p.x,p.y,p.z)) MainHudDiagnostics.transformMoves++
        owner.transform().setPosition(Vector3(next.x,next.y,next.z))
        Log.i(GARDEN_TAG,"HUD_DRAG_DELTA pixels=$amount meters=$delta before=$p after=$next moved=${next!=PotVector(p.x,p.y,p.z)}")
        // Match the plant drag path: refresh the native 2D attachment after each ECS root move.
        syncAttachment(panel,expectedScale)
    }
    fun release() {
        if (!input.release()) return
        val gold=GardenPalette.MagicGold
        grabMaterial?.setBaseColor(Color4(gold.red,gold.green,gold.blue,1f))
        val p = root?.transform()?.position ?: return
        save(PotTransform(PotVector(p.x,p.y,p.z)))
        Log.i(GARDEN_TAG,"HUD_DRAG_END position=$p")
    }
    fun destroy() {
        release()
        modeOwner?.release(placementOwner,modeLease);modeLease=null
        if(MainHudDiagnostics.scene?.get()===this) {
            MainHudDiagnostics.scene=null;MainHudDiagnostics.native=HudNativeStatus()
        }
        Log.i(GARDEN_TAG,"HUD_OWNER_DISPOSE root=${root?.id} panel=${panel?.id}")
        panel?.let {host -> if(host.getParent()==root) root?.removeChild(host)}
        placementOwner?.destroy();placementOwner=null;root=null;panel=null;grabRegion=null;grabMaterial=null;content=null;placed=false
    }

    companion object {
        const val ATTACHMENT = "main-hud-440x260"
        const val WIDTH_DP = 440
        const val HEIGHT_DP = 260
    }
}
