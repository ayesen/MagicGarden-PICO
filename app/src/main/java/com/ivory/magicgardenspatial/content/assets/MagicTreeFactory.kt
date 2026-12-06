package com.ivory.magicgardenspatial.content.assets

import android.os.SystemClock
import android.util.Log
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.*
import com.pico.spatial.core.ecs.resource.*
import com.pico.spatial.core.math.Vector3
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs

internal class MagicTreeInstance(override val id:String,override val root:Entity,
    override val visual:Entity,val anchors:Map<String,Entity>):SpatialObjectInstance {
    override val type=SpatialObjectType.MAGIC_TREE
    override fun visualBounds(relativeTo:Entity?)=visual.getVisualBounds(relativeTo,true,true)
    override fun dragging(active:Boolean) {Log.i(GARDEN_TAG,"MAGIC_TREE_DRAG id=$id active=$active")}
    override fun destroy() {root.destroy()}
    /** The model's own box in the tree's axes (no panel, no effect). */
    fun bodyBounds()=visual.getVisualBounds(root,true,false)
    /** Attachment canvases may have empty native visual bounds; include their physical rectangle. */
    fun presentationBox(owner:Entity,width:Float):HudBox {
        val body=visual.getVisualBounds(owner,true,false)
        val anchor=checkNotNull(anchors["UI_Anchor"]).convertPositionTo(Vector3.ZERO,root)
        val front=visual.getVisualBounds(root,true,false).max.z+0.025f
        val height=width*280f/440f
        val centerY=visual.getVisualBounds(root,true,false).max.y-0.016f-height/2
        val points=listOf(body.min,body.max)+listOf(-1f,1f).flatMap {x -> listOf(-1f,1f).map {y ->
            root.convertPositionTo(Vector3(anchor.x+x*width/2,centerY+y*height/2,front),owner)
        }}
        return HudBox(PotVector(points.minOf {it.x},points.minOf {it.y},points.minOf {it.z}),
            PotVector(points.maxOf {it.x},points.maxOf {it.y},points.maxOf {it.z}))
    }
    /** Physical panel center follows the authored anchor; a front clearance avoids body intersection. */
    /** v1.1: [offset] is where the player dragged the panel, from its default place (metres, tree axes). */
    /**
     * [toward] (the gardens, 2026-12-04 evening): the level direction from the tree to the player, in the axes of the
     * tree's parent. The panel then stands on that side of the tree, just beyond the TURNED model's box, so no turn of
     * the tree can put a branch through it. Null (the Workspace): in front of the model as it was made, as before.
     */
    /**
     * 1.1.0 last round: the panel is a child of the tree, and the Immersive Garden's tree is scaled. [k] is that scale:
     * the panel's own scale is divided by it, so it has the normal UI size in every garden, and distances that are a
     * size of the panel or a gap in metres are divided by it too. [lean] false and [extra] are for the Workspace, where
     * the panel does not lean to a head and may stand beside the tree ([extra]: half its width).
     */
    fun bindPanel(panel:Entity,scale:Float,visible:Boolean,expanded:Boolean=true,offset:Vector3=Vector3.ZERO,toward:Vector3?=null,lean:Boolean=true,extra:Float=0f) {
        val k=root.transform().scaleVector.x.takeIf {it.isFinite() && it>0.05f} ?: 1f
        val own=scale/k
        val anchor=checkNotNull(anchors["UI_Anchor"])
        if(panel.getParent()!=anchor) anchor.addChild(panel)
        val anchorAtRoot=anchor.convertPositionTo(Vector3.ZERO,root)
        // Headset round: bounds that are empty or not a number never place the panel; it keeps the place it had.
        val body=visual.getVisualBounds(root,true,false)
        if(body.isEmpty() || !body.max.y.isFinite() || !body.max.z.isFinite() || kotlin.math.abs(body.max.y)>10f || kotlin.math.abs(body.max.z)>10f) {
            Log.w("MagicGardenInput","PANEL_BOUNDS_INVALID type=MAGIC_TREE bounds=$body")
            com.ivory.magicgardenspatial.content.PanelDragDiagnostics.invalidBounds.incrementAndGet()
            panel.enabled=visible && root.enabled
            return
        }
        val front=body.max.z+0.025f
        val profile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(expanded)
        // A scaled-up tree (Immersive Garden): the panel's centre at a reading height above the tree's base, not at the crown.
        val centerY=if(k>1.05f) body.min.y+SCALED_TREE_PANEL_CENTRE_M/k else com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.centerY(body.max.y,profile)
        // v1.1 rotate bar: the panel keeps its place and direction when the tree is turned (identity when it was not).
        val counter=root.yawCounter()
        val side=toward?.let {counter.turn(Vector3(it.x,0f,it.z))}?.takeIf {it.x.isFinite() && it.z.isFinite() && kotlin.math.hypot(it.x,it.z)>0.5f}
        if(side!=null) {
            // The player's side in the tree's own axes; the farthest the model's box reaches that way, plus a margin.
            val n=kotlin.math.hypot(side.x,side.z);val dx=side.x/n;val dz=side.z/n
            val reach=listOf(body.min.x,body.max.x).maxOf {it*dx}+listOf(body.min.z,body.max.z).maxOf {it*dz}
            // The panel leans toward the eyes by up to PanelFacing.MAX_PITCH_DEG about its centre: half its height times
            // the sine of that is how far an edge can come back toward the tree.
            val leanBack=if(lean) profile.heightMeters/2*kotlin.math.sin(Math.toRadians(com.ivory.magicgardenspatial.domain.model.PanelFacing.MAX_PITCH_DEG.toDouble())).toFloat() else 0f
            val out=reach+(PANEL_CLEAR_M+leanBack+extra)/k
            panel.transform().setPosition(Vector3(dx*out,centerY,dz*out)+counter.turn(offset)-anchorAtRoot).setQuaternion(counter.quat())
                .setScaleVector(Vector3(own,own,own))
            panel.enabled=visible && root.enabled
            return
        }
        val local=Vector3(offset.x,centerY-anchorAtRoot.y+offset.y,(front-anchorAtRoot.z).coerceAtLeast(0f)+offset.z)
        panel.transform().setPosition(counter.turn(anchorAtRoot+local)-anchorAtRoot).setQuaternion(counter.quat())
            .setScaleVector(Vector3(own,own,own))
        panel.enabled=visible && root.enabled
    }
}

/** How far in front of the turned model's box the Magic Tree's panel stands in the gardens (tree units). */
internal const val PANEL_CLEAR_M = 0.04f
/** The height of the panel's centre above the base of a scaled-up Magic Tree (metres): a little below standing eye level. */
internal const val SCALED_TREE_PANEL_CENTRE_M = 1.25f

internal class MagicTreeFactory(private val loader:AssetModelLoader) {
    suspend fun create(id:String,pose:PotTransform,height:Float,parent:Entity,
        beforeAttach:suspend (Entity)->Unit={},admit:()->Boolean={true}):MagicTreeInstance {
        val started=SystemClock.elapsedRealtime()
        val model=loader.instantiate(MagicTreeModel.asset)
        val root=Entity().apply {setName("MagicTree_$id");enabled=false}
        try {
            root.addChild(model);beforeAttach(root);currentCoroutineContext().ensureActive()
            if(!admit()) throw kotlinx.coroutines.CancellationException("Stale Magic Tree visual owner")
            parent.addChild(root);root.enabled=true
            val native=model.getVisualBounds(root,true,true)
            check(!native.isEmpty() && abs(native.size.y-MagicTreeModel.asset.sourceHeightMeters)<0.002f)
            val uniform=height/native.size.y
            model.transform().setScaleVector(Vector3(uniform,uniform,uniform))
            val scaled=model.getVisualBounds(root,true,true)
            model.transform().setPosition(model.transform().position-scaled.center)
            val bounds=model.getVisualBounds(root,true,true)
            check(abs(bounds.size.y-height)<0.001f && abs(bounds.center.y)<0.001f)
            val imported=mutableMapOf<String,Entity>()
            fun inspect(e:Entity) {imported[e.getName()]=e;e.getChildren().forEach(::inspect)}
            inspect(model)
            // Only app-owned trunk proxies participate in input. Imported decorative nodes stay visual.
            imported.values.forEach {
                if(it.components[CollisionComponent::class.java]!=null) it.components.remove(CollisionComponent::class.java)
                if(it.components[InteractableComponent::class.java]!=null) it.components.remove(InteractableComponent::class.java)
            }
            val anchors=MagicTreeModel.anchors.mapValues { (name,pose) ->
                val p=pose.position
                val expected=model.convertPositionTo(Vector3(p.x,p.y,p.z),root)
                val actual=imported[name]?.convertPositionTo(Vector3.ZERO,root)
                if(actual!=null) check((actual-expected).let {abs(it.x)+abs(it.y)+abs(it.z)}<0.003f) {"Imported anchor mismatch: $name"}
                // Stable equivalents preserve even SDK imports that omit empty glTF nodes.
                Entity().apply {
                    setName("MagicTreeAnchor_$name");root.addChild(this)
                    applyTransform(pose.copy(position=PotVector(expected.x,expected.y,expected.z)))
                }.also {Log.i(GARDEN_TAG,"MAGIC_TREE_ANCHOR name=$name exposed=${actual!=null} root=${root.id} position=$expected rotation=${pose.rotation}")}
            }
            fun point(name:String)=checkNotNull(anchors[name]).transform().position.let {PotVector(it.x,it.y,it.z)}
            val bands=MagicTreeInteractionGeometry.bands(point("Tree_Base_Center"),point("Hollow_Center"),point("Rune_Ring_Center"))
            root.components.set(CollisionComponent(collisionShape=bands.map {band ->
                ShapeResource.createBox(Vector3(band.size.x,band.size.y,band.size.z))
                    .offsetByTranslation(Vector3(band.center.x,band.center.y,band.center.z))
            },physicsMaterial=PhysicsMaterialResource()))
            root.components.set(InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(root)
            Log.i(GARDEN_TAG,"MAGIC_TREE_INTERACTION root=${root.id} bands=$bands importedCollidersRemoved=true canopyInteractive=false")
            root.applyTransform(pose)
            Log.i(GARDEN_TAG,"MAGIC_TREE_READY id=$id root=${root.id} height=$height native=$native normalized=$bounds durationMs=${SystemClock.elapsedRealtime()-started}")
            return MagicTreeInstance(id,root,model,anchors)
        } catch(e:Exception) {root.destroy();throw e}
    }
}
