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
    private var pomodoroAvailable:Boolean = true,private val modeOwner:SpaceEntityOwner?=null,
    /** v1.1 arrival: called in the Main slice that admitted a plant, after its visibility gate, before a frame shows it. */
    private val admitted:(SpatialObjectInstance)->Unit={},
    /** v1.1 Immersive Garden: plants stay on the ground inside the panels. False = the real-room garden, unchanged. */
    private val immersive:Boolean=false):PlantInteractionScene {
    private val announced=mutableSetOf<String>()
    private fun announce(plant:SpatialObjectInstance) {
        if(announced.add(plant.id)) try { admitted(plant) } catch(e:Exception) { Log.e("MagicGardenRoom","PLANT_ADMITTED_HOOK_FAILED type=${plant.type}",e) }
    }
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
    /**
     * v1.1 decorative items (Mushroom Cluster, Grass Patch). Kept apart from [plants]: they have no panel, no arrival growth
     * and no singleton rule. They share the plants' drag, release snap and "not a ray target while painting".
     */
    private val decor=linkedMapOf<String,SpatialObjectInstance>()
    /**
     * v1.1 Grass Patch: the loaded ground texture reference and tufts template. This scene owns it from
     * [setGrassKit] on and releases it in [close], after the patches (children of the session root) are destroyed.
     */
    private var grassKit:GrassPatchKit?=null
    val grassReady get()=grassKit!=null
    /** @return false for a closed or replaced scene; the kit is then released here. */
    fun setGrassKit(kit:GrassPatchKit):Boolean {
        if(root==null || modeLease?.registered==false || grassKit!=null) { kit.release();return false }
        grassKit=kit;return true
    }
    internal fun objects()=plants.values+decor.values
    /** Tests only: the features attached to this scene (the Immersive Garden's surroundings, the planes, the Ivy). */
    internal fun features():List<RoomGardenFeature> =attachedFeatures.toList()
    /** v1.1 asset hooks: supplied final models for decorations; null or a missing type = the placeholder. Process-level templates, not owned here. */
    var decorModels:com.ivory.magicgardenspatial.content.DecorModels?=null
    /**
     * v1.1 wall items: the frozen wall an item slides along while it is dragged ([WallFace] is a copy, so live
     * wall updates do not move the item). Without one a wall item does not move at all.
     */
    /** Round 7: the frozen walls of one wall-item drag, the one the item is on and the drag's free point (WallMount.glide). */
    private class WallDrag(val id:String,val faces:List<com.ivory.magicgardenspatial.domain.decor.WallFace>,
        var face:com.ivory.magicgardenspatial.domain.decor.WallFace,var hand:SurfacePoint?)
    private var wallDrag:WallDrag?=null
    /** [face] is the wall the item hangs on; [faces] are all the walls it may be taken to (frozen copies, facing the player). */
    fun beginWallDrag(id:String,face:com.ivory.magicgardenspatial.domain.decor.WallFace,faces:List<com.ivory.magicgardenspatial.domain.decor.WallFace> =listOf(face)) { wallDrag=WallDrag(id,faces,face,null) }
    /** The wall the item is on when the drag ends. */
    fun endWallDrag():com.ivory.magicgardenspatial.domain.decor.WallFace?=wallDrag?.face.also { wallDrag=null }
    /** Tests: the wall the dragged item is on now. */
    internal fun wallDragFace():String?=wallDrag?.face?.id
    /** Where the wall items hang (their back-centres), in Stage metres. */
    fun wallItems(except:String?=null):List<SurfacePoint> {
        // Round 7 (headset crash): an entity is read on the main thread only. The headset's runtime refuses anything
        // else ("You should call this method in Android Main Thread"); the emulator's does not, so it is checked here.
        check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper()) { "wallItems() reads entities: main thread only" }
        return decor.values.filter { it.type.wallMounted && it.id!=except && it.root.enabled }
        .map { it.root.transform().position.let { p -> SurfacePoint(p.x,p.y,p.z) } }
    }
    fun decorIds():Set<String> =decor.keys.toSet()
    /** Tests only: the session root and the core plants' IDs. */
    internal fun sessionRoot():Entity?=root
    internal fun plantIds():Set<String> =plants.keys.toSet()
    fun addDecor(snapshot:SpatialObjectSnapshot):Boolean {
        val owner=root ?: return false
        if(modeLease?.registered==false || snapshot.id in decor || snapshot.id in plants) return false
        // A type with a final model waits for the models to be loaded (like the Grass Patch's art): the record
        // stays saved and the next sync adds the item, so it is never shown as its placeholder first.
        val models=decorModels
        if(models==null && snapshot.type in com.ivory.magicgardenspatial.content.DecorModels.entries()) return false
        return try {
            fun make(model:Entity?)=when(snapshot.type) {
                SpatialObjectType.MUSHROOM_CLUSTER -> MushroomClusterPlaceholder.create(snapshot.id,snapshot.transform,model)
                SpatialObjectType.MOONBELL_LANTERN -> com.ivory.magicgardenspatial.content.MoonbellLantern.create(snapshot.id,snapshot.transform,model)
                // The door fits its model itself, from the model's measured bounds, or falls back to its arch.
                SpatialObjectType.MAGIC_DOOR -> com.ivory.magicgardenspatial.content.MagicDoor.create(snapshot.id,snapshot.transform,model)
                else -> null
            }
            var instance=when(snapshot.type) {
                // Not ready yet: the record stays saved and the next sync adds the patch.
                SpatialObjectType.GRASS_PATCH -> (grassKit ?: return false).create(snapshot.id,snapshot.transform)
                // The "Meadow" item of one test build (2026-12-04) is gone: the Magic Meadow grows round the Magic Tree
                // again. A record of it in a save is left as it is and shows nothing.
                SpatialObjectType.MEADOW -> return false
                else -> make(models?.copy(snapshot.type)) ?: return false
            }
            owner.addChild(instance.root)
            // Bounds check of the import: a model that is not the expected size is replaced by the placeholder.
            if(models!=null && !models.boundsOk(instance)) {
                instance.destroy()
                instance=make(null) ?: return false
                owner.addChild(instance.root)
            }
            decor[snapshot.id]=instance
            Log.i("MagicGardenRoom","DECOR_ADDED type=${snapshot.type} id=${snapshot.id} position=${snapshot.transform.position} count=${decor.size}")
            true
        } catch(e:Exception) { Log.e("MagicGardenRoom","DECOR_ADD_FAILED id=${snapshot.id}",e);false }
    }
    fun removeDecor(id:String) {
        val instance=decor.remove(id) ?: return
        parkedTargets.remove(id)
        com.ivory.magicgardenspatial.content.MagicDoorLight.close(id)
        try { instance.destroy() } catch(e:Exception) { Log.e("MagicGardenRoom","DECOR_REMOVE_FAILED id=$id",e) }
        Log.i("MagicGardenRoom","DECOR_REMOVED id=$id count=${decor.size}")
    }
    /** Shows exactly [shown] plus the unsaved items in [keep]. An item already standing is never moved here. */
    fun syncDecor(shown:List<SpatialObjectSnapshot>,keep:Set<String>) {
        val ids=shown.map { it.id }.toSet()
        for(id in decor.keys.toList()) if(id !in ids && id !in keep) removeDecor(id)
        for(snapshot in shown) if(snapshot.id !in decor) addDecor(snapshot)
    }
    /** Root positions and footprints of everything standing in the garden, for choosing a free spot. */
    /**
     * v1.1 Immersive Garden contact shadows: every shown plant and standing decoration (not wall items, not grass,
     * which is ground) as centre x, underside height, centre z, width, depth, in the scene root's metres.
     */
    fun shadowSpots(except:String?=null):List<FloatArray> {
        val owner=root ?: return emptyList()
        if(!presented()) return emptyList()
        return objects().filter { it.root.enabled && it.id!=except && !it.type.wallMounted && it.type!=SpatialObjectType.GRASS_PATCH && it.type!=SpatialObjectType.MEADOW }.mapNotNull { o ->
            val b=runCatching { o.visualBounds(owner) }.getOrNull() ?: return@mapNotNull null
            val w=b.max.x-b.min.x;val d=b.max.z-b.min.z
            if(!(w>0.01f && d>0.01f && w<6f && d<6f)) null
            // A tree's crown is wider than what stands on the ground: the blob is kept to a sensible foot.
            // 2026-12-05: under the thing's base, which is at its root (x, z); the bounds' middle is where its leaves reach.
            // (Should a model's root lie outside its own bounds, the bounds' middle is used as before.)
            else o.root.convertPositionTo(Vector3.ZERO,owner).let { p ->
                val inside=p.x in b.min.x..b.max.x && p.z in b.min.z..b.max.z
                floatArrayOf(if(inside) p.x else (b.min.x+b.max.x)/2,b.min.y,if(inside) p.z else (b.min.z+b.max.z)/2,minOf(w,1.3f)*0.8f,minOf(d,1.3f)*0.8f) }
        }
    }
    fun occupied():List<Pair<SurfacePoint,PlantFootprint>> =objects().filter { it.root.enabled && !it.type.wallMounted }.mapNotNull { o ->
        val p=o.root.transform().position
        footprint(o.id)?.takeIf { it.valid() }?.let { SurfacePoint(p.x,p.y,p.z) to it }
    }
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

    /** v1.1: a display-only effect (no collider) directly under the session root. Its owner closes it before [close]. */
    fun attachEffect(entity:Entity):Boolean {
        val owner=root ?: return false
        if(modeLease?.registered==false) return false
        owner.addChild(entity);return true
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
        plants[layout.clock.id]?.let(::announce)
        load(layout.tree.id) { TodoTreeFactory(loader).create(layout.tree,owner,admit=::admit) }
        setTodoAvailable(todoAvailable)
        plants[layout.tree.id]?.let(::announce)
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
            announce(instance)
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
        guarded(SpatialObjectType.MAGIC_TREE,panel) {placeMagicPanel(panel,visible,scale,expanded)}
    }
    private fun placeMagicPanel(panel:Entity,visible:Boolean,scale:Float,expanded:Boolean) {
        if(activeMagicPanel!==panel) activeMagicPanel?.enabled=false
        activeMagicPanel=panel;registerPanel(panel);magicExpandedNow=expanded
        val plant=plant(SpatialObjectType.MAGIC_TREE) as? MagicTreeInstance ?: run {panel.enabled=false;return}
        rebinds[panel]={bindMagicPanel(panel,visible,scale,expanded)}
        fault(SpatialObjectType.MAGIC_TREE)
        val was=panel.enabled
        // Evening round: on the player's side of the tree, beyond the turned model's box. The side is worked out when
        // the panel appears and when the tree is moved, then held (as the rotate bar's side is).
        val at=plant.root.transform().position
        val yaw=magicSide.update(at,visible && presented(),head()).yaw
        plant.bindPanel(panel,scale,visible && presented(),expanded,panelOffsets[SpatialObjectType.MAGIC_TREE] ?: Vector3.ZERO,
            Vector3(kotlin.math.sin(yaw),0f,kotlin.math.cos(yaw)))
        if(panel.enabled && !was) reachPending+=SpatialObjectType.MAGIC_TREE
        if(settlePanel(SpatialObjectType.MAGIC_TREE,panel,plant.root.yawCounter())) {placeMagicPanel(panel,visible,scale,expanded);return}
        val p=panel.transform().position
        val towards=facing(panel,p,panel.enabled)
        panel.transform().setQuaternion(PlantYaw.compose(plant.root.yawCounter(),towards.rotation).quat())
        syncPanelBar(SpatialObjectType.MAGIC_TREE,panel,p,
            com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(expanded).heightMeters/2,towards)
    }
    /**
     * v1.1 panel facing. A plant panel's direction is not saved and not fixed: when the panel is shown and whenever
     * its place in the garden changes (its bar is dragged, its plant is moved, a saved offset is applied, Reset
     * layout) it turns to the player's head. A turn of the plant does not move the panel, so it keeps its direction.
     */
    private val facings=mutableMapOf<Entity,PanelFacingHold>()
    private val magicSide=PanelFacingHold()
    private var magicExpandedNow=false
    /**
     * Test/diagnostic: how far the shown panel of [type] is from its plant's model (metres; negative: they meet).
     * The model is its own box turned with the plant. The panel is clear of it when the whole box is on one side of
     * the panel's plane, or wholly below the panel's lowest edge (the panels that float above a plant).
     */
    internal fun panelClearance(type:SpatialObjectType):Float? {
        val owner=root ?: return null;val panel=shownPanel(type) ?: (activeMagicPanel?.takeIf {type==SpatialObjectType.MAGIC_TREE && it.enabled}) ?: return null
        val plant=plant(type) ?: return null
        val b=(plant as? MagicTreeInstance)?.bodyBounds() ?: plant.visualBounds(plant.root)
        if(b.isEmpty()) return null
        val corners=listOf(b.min.x,b.max.x).flatMap {x -> listOf(b.min.y,b.max.y).flatMap {y -> listOf(b.min.z,b.max.z).map {z -> plant.root.convertPositionTo(Vector3(x,y,z),owner)}}}
        val c=panel.convertPositionTo(Vector3.ZERO,owner);val n=(panel.convertPositionTo(Vector3(0f,0f,1f),owner)-c).let {it*(1f/it.length())}
        if(type==SpatialObjectType.MAGIC_TREE) {
            // The tree's panel stands in front of the crown: its own rectangle (49 points of it) against the model's box.
            val profile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(magicExpandedNow);val k=plant.root.transform().scaleVector.x
            fun unit(v:Vector3)=v*(1f/v.length())
            val r=unit(panel.convertPositionTo(Vector3(1f,0f,0f),owner)-c);val u=unit(panel.convertPositionTo(Vector3(0f,1f,0f),owner)-c)
            var worst=Float.MAX_VALUE
            for(i in -3..3) for(j in -3..3) {
                val l=owner.convertPositionTo(c+r*(i/3f*profile.widthMeters/2)+u*(j/3f*profile.heightMeters/2),plant.root)
                worst=minOf(worst,k*maxOf(maxOf(b.min.x-l.x,l.x-b.max.x),maxOf(b.min.y-l.y,l.y-b.max.y),maxOf(b.min.z-l.z,l.z-b.max.z)))
            }
            return worst
        }
        val along=corners.map {(it.x-c.x)*n.x+(it.y-c.y)*n.y+(it.z-c.z)*n.z}
        return maxOf(-along.max(),along.min(),c.y-corners.maxOf {it.y})
    }
    private var headFallback:PotVector?=null
    /** Where the player is assumed to be when there is no head sample (session root coordinates). */
    fun setHeadFallback(head:PotVector) {headFallback=head}
    /** [pivot] is the panel's own position in its parent's coordinates. The turn is in the garden's axes. */
    private fun facing(panel:Entity,pivot:Vector3,visible:Boolean):PanelFacing.Turn {
        val owner=root ?: return PanelFacing.Turn()
        val at=panel.getParent()?.convertPositionTo(pivot,owner) ?: return PanelFacing.Turn()
        return facings.getOrPut(panel) {PanelFacingHold()}.update(at,visible,FullHead.inFrameOf(owner,headFallback))
    }
    /** Test/diagnostic: the turn last applied to a plant panel. */
    internal fun panelTurn(panel:Entity)=facings[panel]?.turn
    /**
     * v1.1 movable plant panels. A panel stays a child of its plant; the player's drag is kept as an offset from
     * the panel's default place, so the panel follows the plant. Plant poses, colliders and saves are untouched.
     */
    private val panelOffsets=mutableMapOf<SpatialObjectType,Vector3>()
    /**
     * v1.1.0 (2026-12-06, owner): false. In the garden a plant panel has no drag bar and no offset: it is placed next to
     * its plant each time (the tree's panel on the player's side beyond the turned model's box, the small plants'
     * panels above the model), turned to the player, again when the plant is moved or turned. The offset code below
     * stays for the record and is never reached while this is false.
     */
    private val PLANT_PANELS_MOVABLE=false
    private val panelBars=mutableMapOf<SpatialObjectType,PanelGrabBar>()
    private val barOwners=mutableMapOf<SpatialObjectType,Entity>()
    private val typePanels=mutableMapOf<SpatialObjectType,MutableSet<Entity>>()
    /** How each panel was last bound, to place it again at once when its plant is turned. */
    private val rebinds=mutableMapOf<Entity,()->Unit>()
    /**
     * v1.1 rotate bar: turns a plant or an item to [base] plus [steps] steps about the vertical axis. Position,
     * scale and collider are untouched; the plant's panels keep their place and direction. Display only: the
     * host saves the returned pose. Null when the object is not there.
     */
    fun turn(id:String,base:PotRotation,steps:Int):SpatialObjectSnapshot? {
        if(modeLease?.registered==false) return null
        val instance=get(id) ?: return null
        if(instance.type.wallMounted) return null // A wall item always faces out of its wall: no path turns it.
        val q=PlantYaw.turned(base,steps)
        instance.root.transform().setQuaternion(com.pico.spatial.core.math.Quat(q.x,q.y,q.z,q.w))
        typePanels[instance.type]?.filter {it.enabled}?.forEach {rebinds[it]?.invoke()}
        Log.i("MagicGardenRoom","OBJECT_TURNED type=${instance.type} id=$id steps=$steps yawDeg=${Math.toDegrees(PlantYaw.yaw(q).toDouble()).toInt()}")
        return instance.snapshotObject()
    }
    /**
     * Where the rotate bar of an object sits (session root coordinates) and how it is turned: at the front edge of
     * the object's footprint on the side that faces the player, plus a margin, so it is never inside the model.
     * The side is worked out when the bar appears and when the object is moved, then held (like a panel's
     * direction), so the bar does not walk around the plant while the player only moves their head.
     */
    private val barSides=mutableMapOf<String,PanelFacingHold>()
    fun rotateBarAt(id:String):RotateBarPlace.Place? {
        val o=get(id)?.takeIf {it.root.enabled} ?: run {barSides.remove(id);return null}
        val p=o.root.transform().position
        val yaw=barSides.getOrPut(id) {PanelFacingHold()}.update(p,true,head()).yaw
        return o.rotateBarPlace(PotVector(p.x+kotlin.math.sin(yaw),p.y,p.z+kotlin.math.cos(yaw)),0.02f,RotateBarPlace.FULL_MARGIN_M)
    }
    /** The bar of [id] is not shown: its side is worked out again the next time it appears. */
    fun rotateBarHidden(id:String) {barSides.remove(id)}
    /** The top centre of an object (session root coordinates); the edit HUD floats above it. */
    fun topOf(id:String):Vector3? {
        val instance=get(id) ?: return null
        val b=instance.visualBounds(root)
        return if(b.isEmpty()) null else Vector3(b.center.x,b.max.y,b.center.z)
    }
    /** A display-only native control directly under the session root (rotate bars); excluded from plant gestures. */
    fun attachControl(entity:Entity?) {registerPanel(entity)}
    fun panelBar(type:SpatialObjectType)=panelBars[type]
    fun panelOffset(type:SpatialObjectType)=(panelOffsets[type] ?: Vector3.ZERO).let {PanelOffset(it.x,it.y,it.z)}
    /** Saved offsets, applied by the next bind. [skip] is the panel in the player's hand. */
    fun setPanelOffsets(offsets:(PanelKey)->PanelOffset,skip:SpatialObjectType?=null) {
        // v1.1.0 (2026-12-06): a plant panel in the garden is not movable. A saved offset is ignored (and never deleted).
        if(!PLANT_PANELS_MOVABLE) return
        for(type in SpatialObjectType.entries) {
            val key=PanelKey.of(type) ?: continue
            if(type==skip) continue
            val o=PanelOffset.limited(offsets(key))
            val next=if(o.zero) null else Vector3(o.x,o.y,o.z)
            if(next!=panelOffsets[type] && next!=null) reachPending+=type // A saved or restored place is checked when it is applied.
            if(next==null) panelOffsets.remove(type) else panelOffsets[type]=next
        }
    }
    /** A drag distance in scene metres: moves this plant's panels and bar now. Display only; the host saves on release. */
    fun dragPanel(type:SpatialObjectType,delta:Vector3) {
        if(!PLANT_PANELS_MOVABLE || modeLease?.registered==false) return
        val before=panelOffsets[type] ?: Vector3.ZERO
        draggingPanels+=type
        var o=PanelOffset.limited(PanelOffset(before.x+delta.x,before.y+delta.y,before.z+delta.z))
        // Headset round: the panel stays within the player's reach while it is dragged (PanelReach).
        o=reachable(type,before,o)
        val applied=Vector3(o.x-before.x,o.y-before.y,o.z-before.z)
        panelOffsets[type]=Vector3(o.x,o.y,o.z)
        // The offset is kept in the garden's axes; a turned plant's panel is moved in the plant's own axes.
        val local=plant(type)?.root?.yawCounter()?.turn(applied) ?: applied
        typePanels[type]?.forEach {it.transform().setPosition(it.transform().position+local)}
        panelBars[type]?.moveBy(local)
        // The panel in the player's hand keeps turning to the head: the shown panel is bound again at its new place.
        typePanels[type]?.filter {it.enabled}?.forEach {rebinds[it]?.invoke()}
    }
    // ---- Headset round (2026-12-03): a plant panel is never left out of reach or at a place that is not a number.
    private val draggingPanels=mutableSetOf<SpatialObjectType>()
    /** Plants whose moved panel is checked against the player's reach at the next bind: shown, offset applied, drag ended. */
    private val reachPending=mutableSetOf<SpatialObjectType>()
    private val lastGood=mutableMapOf<Entity,Vector3>()
    private val lastTop=mutableMapOf<SpatialObjectType,Float>()
    /** A moved panel was put back at its default place on its plant; the host saves that. Never called during a drag. */
    var onPanelRecovered:(SpatialObjectType,String)->Unit={_,_->}
    private fun pot(v:Vector3)=PotVector(v.x,v.y,v.z)
    private fun head():PotVector?=root?.let {FullHead.inFrameOf(it,headFallback)}
    /** Where the player's head is now (session root coordinates); the assumed place without a head sample. */
    fun headPlace():PotVector?=head()
    private fun finite(v:Vector3)=v.x.isFinite() && v.y.isFinite() && v.z.isFinite()
    /** The offset [wanted] for a dragged panel, pulled back into the player's reach. [before] is the offset the shown panel has now. */
    private fun reachable(type:SpatialObjectType,before:Vector3,wanted:PanelOffset):PanelOffset {
        val owner=root ?: return wanted
        val plant=plant(type) ?: return wanted
        val panel=shownPanel(type) ?: return wanted
        val parent=panel.getParent() ?: return wanted
        return try {
            val counter=plant.root.yawCounter()
            val base=panel.transform().position-counter.turn(before)
            if(!finite(base)) return PanelOffset.Zero
            val default=parent.convertPositionTo(base,owner)
            val place=parent.convertPositionTo(base+counter.turn(Vector3(wanted.x,wanted.y,wanted.z)),owner)
            val reach=PanelReach.clamp(pot(place),head(),pot(default)) ?: return PanelOffset(before.x,before.y,before.z)
            // Round 8: and within PanelTether.LIMIT_M of its plant.
            val clamped=pot(tethered(type,Vector3(reach.x,reach.y,reach.z)))
            if(clamped==pot(place)) return wanted
            // Back from the garden's place to an offset in the garden's axes (the plant's turn applied again).
            val local=owner.convertPositionTo(Vector3(clamped.x,clamped.y,clamped.z),parent)-base
            val o=PlantYaw.counter(counter).turn(local)
            PanelDragDiagnostics.clamps.incrementAndGet()
            PanelOffset.limited(PanelOffset(o.x,o.y,o.z))
        } catch(e:Exception) {Log.w("MagicGardenInput","PANEL_REACH_CLAMP_FAILED type=$type",e);wanted}
    }
    /** Round 8: [place] (session root coordinates) pulled to within [PanelTether.LIMIT_M] of the plant's own box. */
    private fun tethered(type:SpatialObjectType,place:Vector3):Vector3 {
        val owner=root ?: return place;val plant=plant(type) ?: return place
        return try {
            val b=(plant as? MagicTreeInstance)?.bodyBounds() ?: plant.visualBounds(plant.root)
            val k=plant.root.transform().scaleVector.x
            if(b.isEmpty() || !k.isFinite() || k<1e-4f) return place
            val l=pot(owner.convertPositionTo(place,plant.root))
            val c=PanelTether.clamp(l,pot(b.min),pot(b.max),PanelTether.LIMIT_M/k)
            if(c==l) place else plant.root.convertPositionTo(Vector3(c.x,c.y,c.z),owner).takeIf(::finite) ?: place
        } catch(e:Exception) {Log.w("MagicGardenInput","PANEL_TETHER_FAILED type=$type",e);place}
    }
    /** Test/diagnostic: how far the shown panel of [type] is from its plant's own box (metres). */
    internal fun panelTether(type:SpatialObjectType):Float? {
        val owner=root ?: return null;val plant=plant(type) ?: return null;val panel=shownPanel(type) ?: return null
        val b=(plant as? MagicTreeInstance)?.bodyBounds() ?: plant.visualBounds(plant.root)
        if(b.isEmpty()) return null
        return PanelTether.distance(pot(panel.convertPositionTo(Vector3.ZERO,plant.root)),pot(b.min),pot(b.max))*plant.root.transform().scaleVector.x
    }
    /** A moved panel was further from its plant than allowed and was brought back to the limit; the host saves the new offset. */
    var onPanelPulledBack:(SpatialObjectType,PanelOffset)->Unit={_,_->}
    /**
     * After a plant panel was placed. A place that is not a number is replaced at once (the last good place, and a
     * moved panel loses its offset). A moved panel that is shown is checked against the player's reach when it
     * appears, when an offset is applied and when a drag ends; outside it, the panel goes back to its plant.
     * @return true when the offset was dropped: the caller places the panel again.
     */
    private fun settlePanel(type:SpatialObjectType,panel:Entity,counter:PotRotation):Boolean {
        val owner=root ?: return false
        val offset=panelOffsets[type]
        val p=panel.transform().position
        if(!finite(p)) {
            PanelDragDiagnostics.recoveries.incrementAndGet()
            Log.w("MagicGardenInput","PANEL_RECOVERED space=Full type=$type reason=not_finite position=$p offset=$offset")
            if(offset!=null && type !in draggingPanels) {panelOffsets.remove(type);reachPending.remove(type);onPanelRecovered(type,"not_finite");return true}
            panel.transform().setPosition(lastGood[panel] ?: Vector3.ZERO)
            return false
        }
        lastGood[panel]=p
        if(offset==null) {reachPending.remove(type);return false}
        if(!panel.enabled || type in draggingPanels || type !in reachPending) return false
        reachPending.remove(type)
        val parent=panel.getParent() ?: return false
        val place=parent.convertPositionTo(p,owner);val default=parent.convertPositionTo(p-counter.turn(offset),owner)
        // Round 8: a panel restored (or left by a moved plant) further than the limit from its plant is brought back to it.
        val held=tethered(type,place)
        if(PanelReach.distance(pot(held),pot(place))>0.005f) {
            val o=PlantYaw.counter(counter).turn(owner.convertPositionTo(held,parent)-(p-counter.turn(offset)))
            val next=PanelOffset.limited(PanelOffset(o.x,o.y,o.z))
            Log.w("MagicGardenInput","PANEL_PULLED_BACK space=Full type=$type place=$place to=$held offset=$offset next=$next limit=${PanelTether.LIMIT_M}")
            PanelDragDiagnostics.clamps.incrementAndGet()
            panelOffsets[type]=Vector3(next.x,next.y,next.z);reachPending+=type;onPanelPulledBack(type,next)
            return true
        }
        val at=head()
        if(!PanelReach.lost(pot(place),at,pot(default))) return false
        PanelDragDiagnostics.recoveries.incrementAndGet()
        Log.w("MagicGardenInput","PANEL_RECOVERED space=Full type=$type reason=out_of_reach place=$place default=$default head=$at offset=$offset")
        panelOffsets.remove(type);onPanelRecovered(type,"out_of_reach")
        return true
    }
    /** The player let go of a plant panel's bar: its place is checked once more before the host saves it. */
    fun panelDragEnded(type:SpatialObjectType) {
        draggingPanels.remove(type);reachPending+=type
        typePanels[type]?.filter {it.enabled}?.forEach {rebinds[it]?.invoke()}
    }
    /** "Reset layout": every plant panel back at its default place on its plant, whatever was dragged or saved. */
    fun resetPanels() {
        if(modeLease?.registered==false) return
        draggingPanels.clear();reachPending.clear();panelOffsets.clear()
        facings.values.forEach {it.forget()}
        rebinds.values.toList().forEach {it()}
    }
    /** Test only: puts a plant's panels at an offset as it is, without the range of a drag or of the save file. */
    internal fun forcePanelOffset(type:SpatialObjectType,offset:Vector3) {
        if(!PLANT_PANELS_MOVABLE) return
        panelOffsets[type]=offset;reachPending+=type
        typePanels[type]?.forEach {rebinds[it]?.invoke()}
    }
    /**
     * [pivot] is the panel's own position in its parent's coordinates, [down] the distance from it to the panel's
     * bottom edge, [towards] the panel's turn in the garden's axes. The bar sits under the bottom edge, turned with it.
     */
    private fun syncPanelBar(type:SpatialObjectType,panel:Entity,pivot:Vector3,down:Float,towards:PanelFacing.Turn) {
        typePanels.getOrPut(type) {mutableSetOf()}.add(panel)
        // v1.1.0: no drag bar. The panel is always at its automatic place: outside its plant's box as the plant is turned.
        if(!PLANT_PANELS_MOVABLE) return
        val bar=panelBars.getOrPut(type) {PanelGrabBar("Room${type.name}PanelBar",true,"Full:${PanelKey.of(type)?.name}").also {registerPanel(it.entity())}}
        if(panel.enabled) {
            barOwners[type]=panel
            val local=PlantYaw.compose(plant(type)?.root?.yawCounter() ?: PotRotation(),towards.rotation)
            bar.place(panel.getParent(),pivot+local.turn(Vector3(0f,-down-PanelGrabBar.DROP,PanelGrabBar.FRONT)),true,local.quat())
        } else if(barOwners[type]?.enabled!=true) bar.hide()
    }
    /** Test/diagnostic: the enabled panel of a plant, if any. */
    internal fun shownPanel(type:SpatialObjectType)=typePanels[type]?.firstOrNull {it.enabled}
    fun unregisterPanel(panel:Entity?) {panel?.let(panels::remove)}
    fun registerPanel(panel:Entity?) {
        if(modeLease?.registered==false) return
        panel ?: return
        if(panels.add(panel)) { root?.addChild(panel); panel.enabled=false }
    }
    fun bindPanel(type:SpatialObjectType,panel:Entity?,visible:Boolean,scale:Float) {
        if(modeLease?.registered==false) return
        panel ?: return
        guarded(type,panel) {placePanel(type,panel,visible,scale)}
    }
    /**
     * Headset round: the SDK's vector refuses a value that is not a number (it throws). A panel placement that
     * meets one is not left half done: a moved panel loses its offset and is placed again at its default place;
     * otherwise it keeps the last good place. The scene update goes on.
     */
    private fun guarded(type:SpatialObjectType,panel:Entity,place:()->Unit) {
        try {place()} catch(e:IllegalArgumentException) {
            PanelDragDiagnostics.recoveries.incrementAndGet()
            val offset=panelOffsets.remove(type)
            Log.w("MagicGardenInput","PANEL_RECOVERED space=Full type=$type reason=not_finite offset=$offset",e)
            draggingPanels.remove(type);reachPending.remove(type);facings[panel]?.forget()
            if(offset!=null) onPanelRecovered(type,"not_finite")
            try {if(offset!=null) place() else lastGood[panel]?.let {panel.transform().setPosition(it)}}
            catch(again:IllegalArgumentException) {Log.e("MagicGardenInput","PANEL_PLACE_FAILED space=Full type=$type",again);lastGood[panel]?.let {runCatching {panel.transform().setPosition(it)}}}
        }
    }
    /** Test only: the next placement of this plant's panel meets a value that is not a number. */
    internal var faultOnce:SpatialObjectType?=null
    private fun fault(type:SpatialObjectType) {if(faultOnce==type) {faultOnce=null;Vector3(Float.NaN,0f,0f)}}
    private fun placePanel(type:SpatialObjectType,panel:Entity,visible:Boolean,scale:Float) {
        registerPanel(panel)
        val plant=plants.values.singleOrNull { it.type==type } ?: run { panel.enabled=false; return }
        if(panel.getParent()!=plant.root) plant.root.addChild(panel)
        val offset=panelOffsets[type] ?: Vector3.ZERO
        rebinds[panel]={bindPanel(type,panel,visible,scale)}
        fault(type)
        // v1.1 rotate bar: the panel keeps its place and direction when the plant is turned (identity when it was not).
        val counter=plant.root.yawCounter()
        // Headset round: bounds that are empty or not a number never place the panel (it would be sent out of sight).
        val bounds=plant.visualBounds(plant.root)
        val top=bounds.max.y.takeIf {!bounds.isEmpty() && it.isFinite() && kotlin.math.abs(it)<10f}?.also {lastTop[type]=it} ?: run {
            Log.w("MagicGardenInput","PANEL_BOUNDS_INVALID space=Full type=$type bounds=$bounds kept=${lastTop[type]}")
            PanelDragDiagnostics.invalidBounds.incrementAndGet()
            lastTop[type] ?: 0.30f
        }
        val bottom=counter.turn(Vector3(offset.x,top+GardenProjection.PlantGapMeters+offset.y,offset.z))
        val was=panel.enabled
        panel.enabled=visible && plant.root.enabled
        if(panel.enabled && !was) reachPending+=type
        // v1.1 panel facing: toward the head from where the panel is; undone plant turn first (the panel is the plant's child).
        val towards=facing(panel,bottom,panel.enabled)
        panel.transform().setPosition(bottom).setQuaternion(PlantYaw.compose(counter,towards.rotation).quat()).setScaleVector(Vector3(scale,scale,scale))
        if(settlePanel(type,panel,counter)) {placePanel(type,panel,visible,scale);return}
        syncPanelBar(type,panel,bottom,0f,towards)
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
        for(plant in objects()) runCatching {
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
                plant.root.components.set(com.pico.spatial.core.ecs.InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(plant.root)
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
            objects().firstOrNull { it.root==node && it.root.enabled }?.let { return it }
            node=node.getParent()
        }
        return null
    }
    override fun get(id:String)=plants[id] ?: decor[id]
    fun plant(type:SpatialObjectType)=plants.values.singleOrNull { it.type==type }
    fun footprint(id:String):PlantFootprint? {
        val plant=get(id) ?: return null
        val bounds=plant.visualBounds(plant.root)
        val s=plant.root.transform().scaleVector
        return PlantFootprint(SurfacePoint(bounds.min.x*s.x,bounds.min.y*s.y,bounds.min.z*s.z),
            SurfacePoint(bounds.max.x*s.x,bounds.max.y*s.y,bounds.max.z*s.z))
    }
    fun place(snapshot:SpatialObjectSnapshot) { get(snapshot.id)?.root?.applyTransform(snapshot.transform) }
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
        if(instance.type.wallMounted) {
            // On a frozen wall always: never off the walls, never onto a floor or table. Round 7: onto whichever
            // wall the drag has reached (WallMount.glide); the item turns to face out of the wall it comes onto.
            val held=wallDrag?.takeIf { it.id==instance.id } ?: return null
            val p=instance.root.transform().position
            val at=SurfacePoint(p.x,p.y,p.z)
            val glide=com.ivory.magicgardenspatial.domain.decor.WallMount.glide(held.faces,held.face,at,(held.hand ?: at)+SurfacePoint(delta.x,delta.y,delta.z))
            held.hand=glide.hand
            if(glide.face!==held.face) {
                held.face=glide.face
                com.ivory.magicgardenspatial.domain.decor.WallMount.rotation(glide.face.normal).let { q -> instance.root.transform().setQuaternion(com.pico.spatial.core.math.Quat(q.x,q.y,q.z,q.w)) }
                Log.i("MagicGardenDecor","WALL_DRAG_WALL id=${instance.id} wall=${glide.face.id}")
            }
            val next=glide.point
            return Vector3(next.x-p.x,next.y-p.y,next.z-p.z)
        }
        val bounds=instance.visualBounds(owner)
        if(bounds.isEmpty()) return null
        // Domain save range, not a sensed room boundary. Floor and outlying surfaces must remain draggable.
        // v1.1 Immersive Garden: plants stay inside the walls and the fence, within reach of the standing spot.
        val area=com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
        val low=(if(immersive) Vector3(area.AREA_MIN_X,0f,area.AREA_MIN_Z) else Vector3(-9f,-1f,-9f))-bounds.min
        val high=(if(immersive) Vector3(area.AREA_MAX_X,area.AREA_MAX_Y,area.AREA_MAX_Z) else Vector3(9f,8f,9f))-bounds.max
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
        panelBars.values.forEach {bar -> bar.entity()?.let(panels::remove);bar.close()}
        panelBars.clear();barOwners.clear();typePanels.clear();panelOffsets.clear();rebinds.clear()
        draggingPanels.clear();reachPending.clear();lastGood.clear();lastTop.clear();barSides.clear()
        val rootId=owner.id
        val count=plants.size
        panels.forEach {panel ->
            var ancestor=panel.getParent()
            while(ancestor!=null && ancestor!==owner) ancestor=ancestor.getParent()
            if(ancestor!=null) panel.getParent()?.removeChild(panel)
        }
        decor.clear() // Children of the session root: destroyed with it.
        plants.clear(); panels.clear();facings.clear();activeMagicPanel=null;parkedTargets.clear();announced.clear()
        if(current===this) current=null
        try { owner.destroy() }
        finally {
            // The patches and their materials went with the root; only now may the shared ground texture go.
            grassKit?.release();grassKit=null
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
