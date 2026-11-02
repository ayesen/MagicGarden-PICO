package com.ivory.magicgardenspatial.content.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.content.assets.*
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException

/** Future room-only features attach beneath this identity root and release subscriptions in close.
 * A feature instance belongs to exactly one Stage session. No sensing or generation is started in 4A.
 */
internal interface RoomGardenFeature {
    fun attach(root: Entity)
    fun close()
}

/** Full Space scene owner. Never reads or changes the bounded GardenScene or saved layouts. */
internal class RoomGardenScene(private val features: List<RoomGardenFeature> = emptyList()):PlantInteractionScene {
    private var root: Entity?=null
    private var content:SpatialViewContent?=null
    private val plants=linkedMapOf<String,SpatialObjectInstance>()
    private val panels=mutableSetOf<Entity>()
    private val attachedFeatures=mutableListOf<RoomGardenFeature>()

    fun create(content: SpatialViewContent, controls: Entity, controlsScale: Float) {
        check(root==null) { "Room scene already created" }
        val owner=Entity().apply { setName("RoomGardenSessionRoot") }
        root=owner; this.content=content
        liveRoots.incrementAndGet()
        try {
            content.addEntity(owner)
            registerPanel(controls)
            controls.setName("RoomGardenReturnControls")
            controls.transform().setPosition(Vector3(0f,1.85f,-1.65f))
                .setScaleVector(Vector3(controlsScale,controlsScale,controlsScale))
            controls.enabled=true
            for(feature in features) { attachedFeatures.add(feature); feature.attach(owner) }
            Log.i("MagicGardenRoom","ROOM_SCENE_CREATED root=${owner.id} live=${liveRoots.get()} plants=0")
        } catch(e: Exception) { close(); throw e }
    }

    suspend fun loadPlants(loader:AssetModelLoader,layout:RoomGardenLayout) {
        val owner=root ?: return
        suspend fun load(id:String,factory:suspend ()->SpatialObjectInstance) {
            if(plants.containsKey(id)) return
            val started=android.os.SystemClock.elapsedRealtime()
            val instance=factory()
            if(root!==owner) { instance.destroy(); throw CancellationException("Room scene disposed") }
            plants[id]=instance; livePlants.incrementAndGet()
            Log.i("MagicGardenRoom","ROOM_PLANT_READY type=${instance.type} id=$id durationMs=${android.os.SystemClock.elapsedRealtime()-started} count=${plants.size} pose=${instance.snapshotObject().transform}")
        }
        load(layout.clock.id) { TomatoClockFactory(loader).create(layout.clock,owner) }
        load(layout.tree.id) { TodoTreeFactory(loader).create(layout.tree,owner) }
    }

    fun registerPanel(panel:Entity?) {
        panel ?: return
        if(panels.add(panel)) { root?.addChild(panel); panel.enabled=false }
    }
    fun bindPanel(type:SpatialObjectType,panel:Entity?,visible:Boolean,scale:Float) {
        panel ?: return
        registerPanel(panel)
        val plant=plants.values.singleOrNull { it.type==type } ?: run { panel.enabled=false; return }
        if(panel.getParent()!=plant.root) plant.root.addChild(panel)
        panel.transform().setPosition(Vector3(0f,plant.visualBounds(plant.root).max.y+GardenProjection.PlantGapMeters,0f))
            .setScaleVector(Vector3(scale,scale,scale))
        panel.enabled=visible
    }
    private fun panelHit(hit:Entity?):Boolean {
        var node=hit
        while(node!=null) { if(node in panels) return true; node=node.getParent() }
        return false
    }
    override fun resolve(hit:Entity?):SpatialObjectInstance? {
        if(panelHit(hit)) return null
        var node=hit
        while(node!=null) {
            plants.values.firstOrNull { it.root==node && it.root.enabled }?.let { return it }
            node=node.getParent()
        }
        return null
    }
    override fun get(id:String)=plants[id]
    fun plant(type:SpatialObjectType)=plants.values.singleOrNull { it.type==type }
    fun footprint(id:String):PlantFootprint? {
        val plant=plants[id] ?: return null
        val bounds=plant.visualBounds(plant.root)
        val s=plant.root.transform().scaleVector
        return PlantFootprint(SurfacePoint(bounds.min.x*s.x,bounds.min.y*s.y,bounds.min.z*s.z),
            SurfacePoint(bounds.max.x*s.x,bounds.max.y*s.y,bounds.max.z*s.z))
    }
    fun place(snapshot:SpatialObjectSnapshot) { plants[snapshot.id]?.root?.applyTransform(snapshot.transform) }
    fun tapPoint(pixels:com.pico.spatial.ui.geometry.Offset3D):SurfacePoint? {
        val owner=root ?: return null
        val point=content?.convertPosition(Vector3(pixels.x,pixels.y,pixels.z),ViewCoordinateSpace.Local,owner) ?: return null
        return SurfacePoint(point.x,point.y,point.z)
    }
    override fun parentDelta(pixels:Vector3):Vector3? {
        val owner=root ?: return null
        val converter=content ?: return null
        return converter.convertPosition(pixels,ViewCoordinateSpace.Global,owner)-
            converter.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Global,owner)
    }
    override fun constrain(instance:SpatialObjectInstance,delta:Vector3):Vector3? {
        val owner=root ?: return null
        val bounds=instance.visualBounds(owner)
        if(bounds.isEmpty()) return null
        // Domain save range, not a sensed room boundary. Floor and outlying surfaces must remain draggable.
        val low=Vector3(-9f,-1f,-9f)-bounds.min
        val high=Vector3(9f,8f,9f)-bounds.max
        if(low.x>high.x || low.y>high.y || low.z>high.z) return null
        return Vector3(delta.x.coerceIn(low.x,high.x),delta.y.coerceIn(low.y,high.y),delta.z.coerceIn(low.z,high.z))
    }
    // Panels are plant children and follow live movement without a bounded-window fit.
    override fun refreshTimerPanel() = Unit

    fun diagnoseRays() {
        val owner=root ?: return
        val physics=owner.scene ?: return
        for(plant in plants.values) {
            val b=plant.visualBounds(owner)
            val hits=physics.rayCast(Vector3(b.center.x,b.center.y,0f),Vector3(0f,0f,-1f),5f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
            Log.i("MagicGardenRoom","ROOM_PLANT_RAY type=${plant.type} modelHit=${hits.any { resolve(it.entity)?.id==plant.id }} panelHits=${hits.count { panelHit(it.entity) }} bounds=$b")
        }
    }

    fun close() {
        val owner=root ?: return
        root=null; content=null
        attachedFeatures.asReversed().forEach { feature ->
            try { feature.close() } catch(e: Exception) { Log.e("MagicGardenRoom","ROOM_FEATURE_CLOSE_FAILED",e) }
        }
        attachedFeatures.clear()
        val rootId=owner.id
        val count=plants.size
        plants.clear(); panels.clear()
        try { owner.destroy() }
        finally {
            livePlants.addAndGet(-count)
            Log.i("MagicGardenRoom","ROOM_SCENE_DISPOSED root=$rootId live=${liveRoots.decrementAndGet()} plants=${livePlants.get()}")
        }
    }

    companion object {
        internal val liveRoots=AtomicInteger()
        internal val livePlants=AtomicInteger()
    }
}
