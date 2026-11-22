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
import kotlinx.coroutines.ensureActive

/** Future room-only features attach beneath this identity root and release subscriptions in close.
 * A feature instance belongs to exactly one Stage session. No sensing or generation is started in 4A.
 */
internal interface RoomGardenFeature {
    fun attach(root: Entity)
    fun close()
}

/** Full Space scene owner. Never reads or changes the bounded GardenScene or saved layouts. */
internal class RoomGardenScene(private val features: List<RoomGardenFeature> = emptyList(),
    private var pomodoroAvailable:Boolean = true,private val modeOwner:SpaceEntityOwner?=null):PlantInteractionScene {
    private var modeLease:com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation.Lease?=null
    fun presented()=modeLease?.visible!=false
    fun setPomodoroAvailable(available:Boolean) {
        if(modeLease?.registered==false) return
        pomodoroAvailable=available
        PomodoroUnlockGate.apply(plant(SpatialObjectType.TOMATO_CLOCK)?.root,available,"Full")
    }
    /** 5B revision: visibility only, like the Pomodoro gate; saved poses and data are untouched. */
    private var todoAvailable=true
    fun setTodoAvailable(available:Boolean) {
        if(modeLease?.registered==false) return
        todoAvailable=available
        plant(SpatialObjectType.TODO_TREE)?.root?.let {
            if(it.enabled!=available) {it.enabled=available;Log.i("MagicGardenRoom","TODO_TREE_GATE space=Full available=$available enabled=${it.enabled}")}
        }
        com.ivory.magicgardenspatial.content.TodoTreeGateProbe.report("Full",plant(SpatialObjectType.TODO_TREE)?.root)
    }
    private var root: Entity?=null
    private var content:SpatialViewContent?=null
    private val plants=linkedMapOf<String,SpatialObjectInstance>()
    private val panels=mutableSetOf<Entity>()
    private val attachedFeatures=mutableListOf<RoomGardenFeature>()

    fun create(content: SpatialViewContent, controls: Entity, controlsScale: Float) {
        check(root==null) { "Room scene already created" }
        val owner=Entity().apply { setName("RoomGardenSessionRoot") }
        root=owner; this.content=content; current=this
        modeLease=modeOwner?.register(owner)
        liveRoots.incrementAndGet()
        try {
            content.addEntity(owner)
            registerPanel(controls)
            controls.setName("RoomGardenMainMenu")
            // Polish: default (unsaved) menu height from the comfort defaults; a saved pose still wins.
            controls.transform().setPosition(Vector3(0f,UiComfortDefaults.fullMenuBottom(null),-1.65f))
                .setScaleVector(Vector3(controlsScale,controlsScale,controlsScale))
            controls.enabled=true
            for(feature in features) { attachedFeatures.add(feature); feature.attach(owner) }
            Log.i("MagicGardenRoom","ROOM_SCENE_CREATED root=${owner.id} live=${liveRoots.get()} plants=0")
        } catch(e: Exception) { close(); throw e }
    }

    /** World (tracking) position expressed in this Stage session root. Read-only. */
    fun stageLocal(world:Vector3):Vector3?=root?.convertPositionFrom(world,null)
    suspend fun loadPlants(loader:AssetModelLoader,layout:RoomGardenLayout) {
        val owner=root ?: return
        modeOwner?.observe()
        val ticket=modeLease?.ticket()
        if(modeOwner!=null && ticket==null) throw CancellationException("Full mode inactive")
        suspend fun load(id:String,factory:suspend ()->SpatialObjectInstance) {
            if(plants.containsKey(id)) return
            val started=android.os.SystemClock.elapsedRealtime()
            val instance=factory()
            modeOwner?.observe()
            if(root!==owner || (modeOwner!=null && modeLease?.accepts(ticket)!=true)) { instance.destroy(); throw CancellationException("Stale Full import") }
            plants[id]=instance; livePlants.incrementAndGet()
            SpaceEntityOwner.trace("IMPORT_ATTACH","space=Full type=${instance.type} entity=${instance.root.id} uuid=${instance.root.getUUID()} owner=${owner.id} lease=${ticket?.owner} generation=${ticket?.generation}")
            Log.i("MagicGardenRoom","ROOM_PLANT_READY type=${instance.type} id=$id durationMs=${android.os.SystemClock.elapsedRealtime()-started} count=${plants.size} pose=${instance.snapshotObject().transform}")
        }
        fun admit():Boolean {modeOwner?.observe();return root===owner && (modeOwner==null || modeLease?.accepts(ticket)==true)}
        load(layout.clock.id) { TomatoClockFactory(loader).create(layout.clock,owner,admit=::admit) }
        setPomodoroAvailable(pomodoroAvailable)
        load(layout.tree.id) { TodoTreeFactory(loader).create(layout.tree,owner,admit=::admit) }
        setTodoAvailable(todoAvailable)
    }

    suspend fun loadMagicTree(loader:AssetModelLoader,pose:PotTransform) {
        if(plants.containsKey(MagicTreeModel.FullId)) return
        val owner=root ?: return
        modeOwner?.observe();val ticket=modeLease?.ticket()
        if(modeOwner!=null && ticket==null) throw CancellationException("Full mode inactive")
        val instance=MagicTreeFactory(loader).create(MagicTreeModel.FullId,pose,MagicTreeModel.FullHeight,owner,
            admit={modeOwner?.observe();root===owner && (modeOwner==null || modeLease?.accepts(ticket)==true)})
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            modeOwner?.observe()
            if(root!==owner || (modeOwner!=null && modeLease?.accepts(ticket)!=true)) throw CancellationException("Stale Full Magic Tree")
            plants[instance.id]=instance;livePlants.incrementAndGet()
            SpaceEntityOwner.trace("IMPORT_ATTACH","space=Full type=MAGIC_TREE entity=${instance.root.id} owner=${owner.id} generation=${ticket?.generation}")
        } catch(e:Exception) {instance.destroy();throw e}
    }
    private var activeMagicPanel:Entity?=null
    /** Rune VFX rig under the tree's ring anchor; closed before the scene root is destroyed. */
    private var runeVfx:com.ivory.magicgardenspatial.content.MagicTreeRuneVfx?=null
    fun magicTree()=plant(SpatialObjectType.MAGIC_TREE) as? MagicTreeInstance
    fun ownsMagicTree(tree:MagicTreeInstance)=root!=null && plants[tree.id]===tree && modeLease?.registered!=false
    fun runeVfxAttached(rig:com.ivory.magicgardenspatial.content.MagicTreeRuneVfx) {if(runeVfx!==rig) runeVfx?.close();runeVfx=rig}
    fun bindMagicPanel(panel:Entity?,visible:Boolean,scale:Float,expanded:Boolean=true) {
        panel ?: return
        if(activeMagicPanel!==panel) activeMagicPanel?.enabled=false
        activeMagicPanel=panel;registerPanel(panel)
        val plant=plant(SpatialObjectType.MAGIC_TREE) as? MagicTreeInstance ?: run {panel.enabled=false;return}
        plant.bindPanel(panel,scale,visible && presented(),expanded)
    }
    fun registerPanel(panel:Entity?) {
        if(modeLease?.registered==false) return
        panel ?: return
        if(panels.add(panel)) { root?.addChild(panel); panel.enabled=false }
    }
    fun bindPanel(type:SpatialObjectType,panel:Entity?,visible:Boolean,scale:Float) {
        if(modeLease?.registered==false) return
        panel ?: return
        registerPanel(panel)
        val plant=plants.values.singleOrNull { it.type==type } ?: run { panel.enabled=false; return }
        if(panel.getParent()!=plant.root) plant.root.addChild(panel)
        panel.transform().setPosition(Vector3(0f,plant.visualBounds(plant.root).max.y+GardenProjection.PlantGapMeters,0f))
            .setScaleVector(Vector3(scale,scale,scale))
        panel.enabled=visible && plant.root.enabled
    }
    /**
     * Headset QA round 2 (P0-A): in Plant/Erase mode the controller ray may only meet walls and UI. The core
     * plants keep their models but stop being ray targets until the mode ends: the interactable is removed
     * and the collider moves to an empty collision group. The collider component itself stays, because the
     * SDK closes its shapes when the component is removed (seen on the emulator).
     * Poses, panels' own state and saved data are untouched. Idempotent; called from the scene update.
     */
    private val parkedTargets=mutableMapOf<String,com.pico.spatial.core.ecs.simulation.CollisionFilter>()
    fun setPainting(active:Boolean) {
        if(modeLease?.registered==false) return
        for(plant in plants.values) runCatching {
            val parked=parkedTargets[plant.id]
            if(active && parked==null) {
                val collision=plant.root.components[com.pico.spatial.core.ecs.CollisionComponent::class.java] ?: return@runCatching
                val filter=collision.collisionFilter
                val none=com.pico.spatial.core.ecs.simulation.CollisionGroup(0u)
                collision.collisionFilter=com.pico.spatial.core.ecs.simulation.CollisionFilter(none,none)
                parkedTargets[plant.id]=filter
                plant.root.components.remove(com.pico.spatial.core.ecs.InteractableComponent::class.java)
                Log.i("MagicGardenRoom","PLANT_RAY_TARGET type=${plant.type} enabled=false reason=ivy_painting")
            } else if(!active && parked!=null) {
                plant.root.components[com.pico.spatial.core.ecs.CollisionComponent::class.java]?.collisionFilter=parked
                plant.root.components.set(com.pico.spatial.core.ecs.InteractableComponent())
                parkedTargets.remove(plant.id)
                Log.i("MagicGardenRoom","PLANT_RAY_TARGET type=${plant.type} enabled=true")
            }
        }.onFailure { Log.e("MagicGardenRoom","PLANT_RAY_TARGET_FAILED type=${plant.type} painting=$active",it) }
    }
    /**
     * Test/diagnostic: per plant, whether a physics ray through it meets its own collider right now
     * (first value) and whether it is interactable (second value).
     */
    internal fun plantRayTargets():Map<SpatialObjectType,Pair<Boolean,Boolean>> {
        val owner=root ?: return emptyMap()
        val physics=owner.scene ?: return emptyMap()
        return plants.values.associate { plant ->
            val b=plant.visualBounds(owner)
            val target=(plant as? MagicTreeInstance)?.anchors?.get("Hollow_Center")?.convertPositionTo(Vector3.ZERO,owner) ?: b.center
            val hits=physics.rayCast(Vector3(target.x,target.y,target.z+1.5f),Vector3(0f,0f,-1f),3f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
            plant.type to (hits.any { hit -> var node:Entity?=hit.entity;var found=false
                while(node!=null) { if(node==plant.root) { found=true;break };node=node.getParent() };found } to
                (plant.root.components[com.pico.spatial.core.ecs.InteractableComponent::class.java]!=null))
        }
    }
    /** Test/diagnostic: plants whose ray targets are currently parked. */
    internal fun parkedPlantTargets()=parkedTargets.keys.toSet()
    private fun panelHit(hit:Entity?):Boolean {
        var node=hit
        while(node!=null) { if(node in panels) return true; node=node.getParent() }
        return false
    }
    override fun resolve(hit:Entity?):SpatialObjectInstance? {
        if(!presented()) return null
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
    override fun refreshTimerPanel() {
        (plant(SpatialObjectType.MAGIC_TREE) as? MagicTreeInstance)?.anchors?.get("UI_Anchor")?.getChildren()?.forEach {
            it.transform().setPosition(it.transform().position)
        }
    }

    fun diagnoseRays() {
        val owner=root ?: return
        val physics=owner.scene ?: return
        for(plant in plants.values) {
            val b=plant.visualBounds(owner)
            val target=(plant as? MagicTreeInstance)?.anchors?.get("Hollow_Center")?.convertPositionTo(Vector3.ZERO,owner) ?: b.center
            val hits=physics.rayCast(Vector3(target.x,target.y,0f),Vector3(0f,0f,-1f),5f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),owner).results
            Log.i("MagicGardenRoom","ROOM_PLANT_RAY type=${plant.type} modelHit=${hits.any { resolve(it.entity)?.id==plant.id }} panelHits=${hits.count { panelHit(it.entity) }} bounds=$b")
        }
    }

    fun close() {
        val owner=root ?: return
        modeOwner?.release(owner,modeLease);modeLease=null
        root=null; content=null
        attachedFeatures.asReversed().forEach { feature ->
            try { feature.close() } catch(e: Exception) { Log.e("MagicGardenRoom","ROOM_FEATURE_CLOSE_FAILED",e) }
        }
        attachedFeatures.clear()
        runeVfx?.close();runeVfx=null
        val rootId=owner.id
        val count=plants.size
        panels.forEach {panel ->
            var ancestor=panel.getParent()
            while(ancestor!=null && ancestor!==owner) ancestor=ancestor.getParent()
            if(ancestor!=null) panel.getParent()?.removeChild(panel)
        }
        plants.clear(); panels.clear();activeMagicPanel=null;parkedTargets.clear()
        if(current===this) current=null
        try { owner.destroy() }
        finally {
            livePlants.addAndGet(-count)
            Log.i("MagicGardenRoom","ROOM_SCENE_DISPOSED root=$rootId live=${liveRoots.decrementAndGet()} plants=${livePlants.get()}")
        }
    }

    companion object {
        /** Test/diagnostic only: the scene of the current Stage session. */
        internal var current:RoomGardenScene?=null; private set
        internal val liveRoots=AtomicInteger()
        internal val livePlants=AtomicInteger()
    }
}
