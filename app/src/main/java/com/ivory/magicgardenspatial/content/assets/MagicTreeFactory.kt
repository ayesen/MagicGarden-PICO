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
    private val visual:Entity,val anchors:Map<String,Entity>):SpatialObjectInstance {
    override val type=SpatialObjectType.MAGIC_TREE
    override fun visualBounds(relativeTo:Entity?)=visual.getVisualBounds(relativeTo,true,true)
    override fun dragging(active:Boolean) {Log.i(GARDEN_TAG,"MAGIC_TREE_DRAG id=$id active=$active")}
    override fun destroy() {root.destroy()}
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
    fun bindPanel(panel:Entity,scale:Float,visible:Boolean,expanded:Boolean=true) {
        val anchor=checkNotNull(anchors["UI_Anchor"])
        if(panel.getParent()!=anchor) anchor.addChild(panel)
        val anchorAtRoot=anchor.convertPositionTo(Vector3.ZERO,root)
        val front=visual.getVisualBounds(root,true,false).max.z+0.025f
        val profile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(expanded)
        val centerY=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.centerY(visual.getVisualBounds(root,true,false).max.y,profile)
        panel.transform().setPosition(Vector3(0f,centerY-anchorAtRoot.y,(front-anchorAtRoot.z).coerceAtLeast(0f)))
            .setScaleVector(Vector3(scale,scale,scale))
        panel.enabled=visible && root.enabled
    }
}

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
            root.components.set(InteractableComponent())
            Log.i(GARDEN_TAG,"MAGIC_TREE_INTERACTION root=${root.id} bands=$bands importedCollidersRemoved=true canopyInteractive=false")
            root.applyTransform(pose)
            Log.i(GARDEN_TAG,"MAGIC_TREE_READY id=$id root=${root.id} height=$height native=$native normalized=$bounds durationMs=${SystemClock.elapsedRealtime()-started}")
            return MagicTreeInstance(id,root,model,anchors)
        } catch(e:Exception) {root.destroy();throw e}
    }
}
