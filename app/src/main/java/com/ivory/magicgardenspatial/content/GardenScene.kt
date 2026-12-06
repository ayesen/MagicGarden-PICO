package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.content.assets.AssetModelLoader
import com.ivory.magicgardenspatial.content.assets.TomatoClockFactory
import com.ivory.magicgardenspatial.content.assets.TomatoClockInstance
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.ivory.magicgardenspatial.ui.roomgarden.SpacePresentation
import com.ivory.magicgardenspatial.content.assets.TodoTreeFactory
import com.ivory.magicgardenspatial.content.assets.TodoTreeInstance
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import java.util.UUID
import kotlin.math.abs
import com.ivory.magicgardenspatial.ui.todo.TodoProjectionProfile
import com.ivory.magicgardenspatial.ui.designsystem.GardenProjection
import com.ivory.magicgardenspatial.ui.designsystem.ProjectionProfile

internal class GardenScene(private var pomodoroAvailable:Boolean = true,private val modeOwner:SpaceEntityOwner?=null) {
    private var modeLease:SpacePresentation.Lease?=null
    private var presented=modeOwner==null
    private var treePlacementVisible=true
    private fun applyVisibility() {
        magic?.root?.enabled=presented && magicPlaced
        tree?.root?.enabled=presented && treePlacementVisible && todoAvailable
        TodoTreeGateProbe.report("Shared",tree?.root)
        setPomodoroAvailable(pomodoroAvailable)
        if(!presented) panelRoots.forEach {it.enabled=false}
        announce()
    }
    /**
     * v1.1 Workspace grow-in: called for every core plant that is visible, each time that may have changed
     * (the receiver ignores a plant it has seen). Display only.
     */
    internal var onAdmitted:((SpatialObjectInstance)->Unit)?=null
    /** A plant whose first place is still being chosen is announced after it has been placed. */
    internal var arrivalHold:(SpatialObjectType)->Boolean={false}
    fun announce() {
        val hook=onAdmitted ?: return
        if(!presented) return
        for(plant in listOfNotNull<SpatialObjectInstance>(magic,tree,clock)) if(plant.root.enabled && !arrivalHold(plant.type)) hook(plant)
    }
    private var magic:com.ivory.magicgardenspatial.content.assets.MagicTreeInstance?=null
    private var magicPlaced=false
    private var magicPanel:Entity?=null
    /** Rune VFX rig under the tree's ring anchor; closed before the tree root is destroyed. */
    private var runeVfx:MagicTreeRuneVfx?=null
    fun magicTree()=magic
    /** True only while [tree] is still this scene's admitted Shared Magic Tree and the mode lease accepts. */
    fun ownsMagicTree(tree:com.ivory.magicgardenspatial.content.assets.MagicTreeInstance)=owner!=null && magic===tree && (modeOwner==null || modeLease?.registered!=false)
    fun runeVfxAttached(rig:MagicTreeRuneVfx) {if(runeVfx!==rig) runeVfx?.close();runeVfx=rig}
    suspend fun loadMagicTree(loader:AssetModelLoader,pose:PotTransform?) {
        if(magic!=null) return
        val parent=owner ?: return
        modeOwner?.observe();val ticket=modeLease?.ticket()
        if(modeOwner!=null && ticket==null) throw CancellationException("Shared mode inactive")
        val instance=com.ivory.magicgardenspatial.content.assets.MagicTreeFactory(loader).create(
            MagicTreeModel.SharedId,pose ?: PotTransform(),MagicTreeModel.SharedHeight,parent,
            beforeAttach={if(modeOwner?.qaHooksAllowed==true) SpaceVisualDiagnostics.beforeSharedAdmission?.invoke("MAGIC_TREE",it)},
            admit={modeOwner?.observe();owner===parent && (modeOwner==null || modeLease?.accepts(ticket)==true)})
        try {
            currentCoroutineContext().ensureActive();modeOwner?.observe()
            if(owner!==parent || (modeOwner!=null && modeLease?.accepts(ticket)!=true)) throw CancellationException("Stale Shared Magic Tree")
            magic=instance;magicPlaced=pose!=null;applyVisibility()
            SpaceEntityOwner.trace("IMPORT_ATTACH","space=Shared type=MAGIC_TREE entity=${instance.root.id} owner=${parent.id} generation=${ticket?.generation}")
        } catch(e:Exception) {instance.destroy();throw e}
    }
    /**
     * v1.1 movable plant panels. A panel stays a child of its plant; the player's drag is kept as an offset from
     * the panel's default place, so the panel follows the plant. A moved panel is kept inside the volume.
     * Plant poses, colliders and saves are untouched.
     */
    private val panelOffsets=mutableMapOf<PanelKey,Vector3>()
    /**
     * 1.1.0 last round (owner, after the headset test): false. In the Workspace a plant panel has no drag bar and no
     * offset, as in the gardens: the To-Do and Pomodoro panels stand above their plant, the Magic Tree's panel beyond
     * the turned model's box (in front; beside the tree when there is no room in front), all facing the front of the
     * volume and inside it. Saved offsets are not read and not deleted. The offset code stays for the record.
     */
    private val PLANT_PANELS_MOVABLE=false
    private fun placeBar(key:PanelKey,parent:Entity?,at:Vector3,shown:Boolean,turn:com.pico.spatial.core.math.Quat?) {
        if(PLANT_PANELS_MOVABLE) bar(key).place(parent,at,shown,turn)
    }
    /** The size a plant panel was last placed with (metres in the volume), for the checks below. */
    private val panelSizes=mutableMapOf<PanelKey,Pair<Float,Float>>()
    private fun panelOf(key:PanelKey)=when(key) {PanelKey.Magic -> magicPanel;PanelKey.Todo -> todoPanel;PanelKey.Timer -> timerPanel}
    private fun plantOf(key:PanelKey):SpatialObjectInstance?=when(key) {PanelKey.Magic -> magic;PanelKey.Todo -> tree;PanelKey.Timer -> clock}
    private fun panelPoints(key:PanelKey,n:Int):List<Vector3>? {
        val parent=owner ?: return null;val panel=panelOf(key)?.takeIf {it.enabled} ?: return null;val size=panelSizes[key] ?: return null
        fun unit(v:Vector3)=v*(1f/v.length())
        val c=panel.convertPositionTo(Vector3.ZERO,parent)
        val r=unit(panel.convertPositionTo(Vector3(1f,0f,0f),parent)-c);val u=unit(panel.convertPositionTo(Vector3(0f,1f,0f),parent)-c)
        // The Magic Tree's panel is placed by its centre, the two small panels by the middle of their lower edge.
        val low=if(key==PanelKey.Magic) -1f else 0f
        return (-n..n).flatMap {i -> (0..2*n).map {j -> c+r*(i/n.toFloat()*size.first/2)+u*((low+j/n.toFloat())*size.second/2)}}
    }
    /** Test/diagnostic: how far the shown panel is from its plant's turned box (metres; negative: they meet). */
    internal fun panelClearance(key:PanelKey):Float? {
        val parent=owner ?: return null;val plant=plantOf(key) ?: return null
        val b=(plant as? com.ivory.magicgardenspatial.content.assets.MagicTreeInstance)?.bodyBounds() ?: plant.visualBounds(plant.root)
        if(b.isEmpty()) return null
        return panelPoints(key,3)?.minOf {p -> val l=parent.convertPositionTo(p,plant.root)
            maxOf(maxOf(b.min.x-l.x,l.x-b.max.x),maxOf(b.min.y-l.y,l.y-b.max.y),maxOf(b.min.z-l.z,l.z-b.max.z))}
    }
    /** Test/diagnostic: how far inside the volume the shown panel's farthest point is (metres; negative: outside). */
    internal fun panelInside(key:PanelKey):Float? {
        val half=halfExtent ?: return null
        return panelPoints(key,1)?.minOf {p -> minOf(half.x-kotlin.math.abs(p.x),half.y-kotlin.math.abs(p.y),half.z-kotlin.math.abs(p.z))}
    }
    /** Test/diagnostic: the shown panel's scale in the volume. */
    internal fun panelScale(key:PanelKey):Float? {
        val parent=owner ?: return null;val panel=panelOf(key)?.takeIf {it.enabled} ?: return null
        return (panel.convertPositionTo(Vector3(1f,0f,0f),parent)-panel.convertPositionTo(Vector3.ZERO,parent)).length()
    }
    private val panelBars=mutableMapOf<PanelKey,PanelGrabBar>()
    private var magicBind:Triple<Float,Boolean,Boolean>?=null
    fun panelBar(key:PanelKey)=panelBars[key].takeIf {PLANT_PANELS_MOVABLE}
    private fun bar(key:PanelKey)=panelBars.getOrPut(key) {PanelGrabBar("Shared${key.name}PanelBar",false,"Shared:${key.name}").also {registerPanel(it.entity())}}
    fun panelOffset(key:PanelKey)=(panelOffsets[key] ?: Vector3.ZERO).let {PanelOffset(it.x,it.y,it.z)}
    /** Saved offsets, applied by the next refresh. [skip] is the panel in the player's hand. */
    fun setPanelOffsets(offsets:(PanelKey)->PanelOffset,skip:PanelKey?=null) {
        if(!PLANT_PANELS_MOVABLE) return
        var changed=false
        for(key in PanelKey.entries) {
            if(key==skip) continue
            val o=PanelOffset.limited(offsets(key));val next=if(o.zero) null else Vector3(o.x,o.y,o.z)
            val before=panelOffsets[key]
            if(before?.let {PanelOffset(it.x,it.y,it.z)}!=next?.let {PanelOffset(it.x,it.y,it.z)}) changed=true
            if(next==null) panelOffsets.remove(key) else panelOffsets[key]=next
        }
        if(changed) {refreshTimerPanel();rebindMagic(false)}
    }
    private val lastTop=mutableMapOf<PanelKey,Float>()
    /**
     * Headset round: the height of a plant its panel sits on. Bounds that are empty or not a number never place
     * the panel (it would vanish or be sent out of the volume): the last good height is used instead.
     */
    private fun panelTop(key:PanelKey,instance:SpatialObjectInstance):Float {
        val bounds=instance.visualBounds(instance.root)
        return bounds.max.y.takeIf {!bounds.isEmpty() && it.isFinite() && kotlin.math.abs(it)<10f}?.also {lastTop[key]=it} ?: run {
            Log.w("MagicGardenInput","PANEL_BOUNDS_INVALID space=Shared key=$key bounds=$bounds kept=${lastTop[key]}")
            PanelDragDiagnostics.invalidBounds.incrementAndGet()
            lastTop[key] ?: 0.20f
        }
    }
    /** A drag distance in scene metres: moves the panel and its bar now. Display only; the host saves on release. */
    fun dragPanel(key:PanelKey,delta:Vector3) {
        if(modeLease?.registered==false || !PLANT_PANELS_MOVABLE) return
        val before=panelOffsets[key] ?: Vector3.ZERO
        val o=PanelOffset.limited(PanelOffset(before.x+delta.x,before.y+delta.y,before.z+delta.z))
        panelOffsets[key]=Vector3(o.x,o.y,o.z)
        when(key) {
            PanelKey.Todo -> refreshTodoPanel(true)
            PanelKey.Timer -> refreshClockPanel(true)
            PanelKey.Magic -> rebindMagic(true)
        }
    }
    /** The fit of a panel at its default anchor plus the player's offset. [keep] stores the place actually reached. */
    private fun offsetFit(key:PanelKey,anchor:Vector3,right:Vector3,up:Vector3,width:Float,height:Float,half:Vector3,keep:Boolean):PanelFit? {
        fun point(v:Vector3)=PanelPoint(v.x,v.y,v.z)
        val o=panelOffsets[key]
        if(o==null) return PanelPlacement.fit(point(anchor),point(right),point(up),width,height,point(half))
        // Vertical: never below the floor of the volume (with room for the bar) and never so high that the panel shrinks.
        val margin=0.008f
        val low=minOf(anchor.y,-half.y+margin+2*PanelGrabBar.DROP)
        val high=maxOf(anchor.y,half.y-margin-height)
        val wanted=Vector3(anchor.x+o.x,(anchor.y+o.y).coerceIn(low,high),anchor.z+o.z)
        val fit=PanelPlacement.fit(point(wanted),point(right),point(up),width,height,point(half))
        if(keep && fit!=null) panelOffsets[key]=Vector3(fit.anchor.x-anchor.x,fit.anchor.y-anchor.y,fit.anchor.z-anchor.z)
        return fit
    }
    private fun rebindMagic(keep:Boolean) {
        val panel=magicPanel ?: return;val args=magicBind ?: return
        bindMagicPanel(panel,args.first,args.second,args.third,keep)
    }
    fun bindMagicPanel(panel:Entity?,scale:Float,visible:Boolean,expanded:Boolean=true,keep:Boolean=false) {
        panel ?: return
        if(magicPanel!==panel) magicPanel?.enabled=false
        registerPanel(panel);magicPanel=panel;magicBind=Triple(scale,visible,expanded)
        val plant=magic ?: run {panel.enabled=false;panelBars[PanelKey.Magic]?.hide();return}
        val offset=panelOffsets[PanelKey.Magic]
        val profile=com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.profile(expanded)
        panelSizes[PanelKey.Magic]=profile.widthMeters to profile.heightMeters
        if(!PLANT_PANELS_MOVABLE) {
            // Beyond the turned model's box, facing the front of the volume: in front of the tree, or beside it when
            // the panel would leave the volume there. The height is brought inside first; it is the same on every side.
            val shown=visible && presented && magicPlaced
            val w=profile.widthMeters;val h=profile.heightMeters
            val sides=listOf(Vector3(0f,0f,1f) to 0f,Vector3(1f,0f,0f) to w/2,Vector3(-1f,0f,0f) to w/2)
            plant.bindPanel(panel,scale,shown,expanded,Vector3.ZERO,sides[0].first,lean=false)
            val parent=owner;val half=halfExtent;val anchor=panel.getParent()
            if(parent!=null && half!=null && anchor!=null) {
                fun centre()=anchor.convertPositionTo(panel.transform().position,parent)
                val dy=PanelBounds.correction(centre().y,h/2,half.y)
                var placed=false
                for((side,extra) in sides) {
                    plant.bindPanel(panel,scale,shown,expanded,Vector3(0f,dy,0f),side,lean=false,extra=extra)
                    val c=centre()
                    if(PanelBounds.correction(c.x,w/2,half.x)==0f && PanelBounds.correction(c.z,0.01f,half.z)==0f) {placed=true;break}
                }
                if(!placed) {
                    // No side has room (a tree larger than the space left): in front, moved inside the volume.
                    plant.bindPanel(panel,scale,shown,expanded,Vector3(0f,dy,0f),sides[0].first,lean=false)
                    val c=centre()
                    val dx=PanelBounds.correction(c.x,w/2,half.x);val dz=PanelBounds.correction(c.z,0.01f,half.z)
                    plant.bindPanel(panel,scale,shown,expanded,Vector3(dx,dy,dz),sides[0].first,lean=false)
                    Log.w(GARDEN_TAG,"MAGIC_PANEL_NO_FREE_SIDE moved=($dx,$dy,$dz)")
                }
            }
            TreePanelDiagnostics.sharedVisible=panel.enabled
            TreePanelDiagnostics.sharedRoot=plant.root.id.toString()
            plant.root.transform().position.let {TreePanelDiagnostics.sharedPosition=PotVector(it.x,it.y,it.z)}
            return
        }
        plant.bindPanel(panel,scale,visible && presented && magicPlaced,expanded,offset ?: Vector3.ZERO)
        val parent=owner;val half=halfExtent;val anchor=panel.getParent()
        if(offset!=null && parent!=null && half!=null && anchor!=null) {
            // A moved panel stays inside the volume, with its bar.
            val c=anchor.convertPositionTo(panel.transform().position,parent)
            val dx=PanelBounds.correction(c.x,profile.widthMeters/2,half.x)
            val dy=PanelBounds.correction(c.y-PanelGrabBar.DROP,profile.heightMeters/2+PanelGrabBar.DROP,half.y)
            val dz=PanelBounds.correction(c.z,PanelGrabBar.DEPTH,half.z)
            if(dx!=0f || dy!=0f || dz!=0f) {
                val inside=Vector3(offset.x+dx,offset.y+dy,offset.z+dz)
                plant.bindPanel(panel,scale,visible && presented && magicPlaced,expanded,inside)
                if(keep) panelOffsets[PanelKey.Magic]=inside
            }
        }
        val p=panel.transform().position
        val counter=plant.root.yawCounter()
        placeBar(PanelKey.Magic,anchor,Vector3(p.x,p.y-profile.heightMeters/2,p.z)+counter.turn(Vector3(0f,-PanelGrabBar.DROP,PanelGrabBar.FRONT)),panel.enabled,counter.quat())
        TreePanelDiagnostics.sharedVisible=panel.enabled
        TreePanelDiagnostics.sharedRoot=plant.root.id.toString()
        plant.root.transform().position.let {TreePanelDiagnostics.sharedPosition=PotVector(it.x,it.y,it.z)}
    }
    /** Only an unsaved new tree is fitted. Existing plant/menu poses are immutable obstacles. */
    fun placeMagicIfNeeded(save:(PotTransform)->Unit):Boolean {
        if(magicPlaced || !presented) return magicPlaced
        val plant=magic ?: return false;val parent=owner ?: return false;val half=halfExtent ?: return false
        val panel=magicPanel ?: return false
        plant.root.enabled=true;panel.enabled=true
        val obstacles=(instances.values.toList()+listOfNotNull(clock,tree)).map {it.visualBounds(parent)}+
            panelRoots.filter {it!==panel && it.enabled}.map {it.getVisualBounds(parent,true,true)}
        for(y in listOf(-0.05f,-0.2f,0.1f,0.25f)) for(z in listOf(-0.38f,-0.25f,0f,0.2f)) for(x in listOf(-0.3f,0.3f,0f,-0.15f,0.15f)) {
            plant.root.transform().setPosition(Vector3(x,y,z))
            val b=plant.presentationBox(parent,com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.Expanded.widthMeters)
            if(b.min.x < -half.x || b.max.x > half.x || b.min.y < -half.y || b.max.y > half.y-CONTROL_CLEARANCE_METERS || b.min.z < -half.z || b.max.z > half.z) continue
            if(obstacles.filterNot {it.isEmpty()}.any {n -> b.min.x<n.max.x+GAP && b.max.x>n.min.x-GAP && b.min.y<n.max.y+GAP && b.max.y>n.min.y-GAP && b.min.z<n.max.z+GAP && b.max.z>n.min.z-GAP}) continue
            magicPlaced=true;save(plant.snapshotObject().transform)
            Log.i(GARDEN_TAG,"MAGIC_TREE_PLACED bounds=$b half=$half")
            return true
        }
        plant.root.enabled=false;panel.enabled=false
        Log.w(GARDEN_TAG,"MAGIC_TREE_NO_FIT half=$half existingPlacementsPreserved=true")
        return false
    }
    internal var plantPress:(()->Unit)?=null
    internal var plantTap:((Entity?)->Unit)?=null
    fun dispatchPlantPress() {if(presented) plantPress?.invoke()}
    fun dispatchPlantTap(hit:Entity?) {if(!presented) return;Log.i(GARDEN_TAG,"UI_PLANT_TAP target=${hit?.id} resolved=${resolve(hit)?.type}");plantTap?.invoke(hit)}
    /** v1.1 guide pointer: read-only access to an admitted core plant. */
    fun plantInstance(type:SpatialObjectType):SpatialObjectInstance?=when(type) {
        SpatialObjectType.MAGIC_TREE -> magic
        SpatialObjectType.TODO_TREE -> tree
        SpatialObjectType.TOMATO_CLOCK -> clock
        else -> null
    }
    fun plantRoot(type:SpatialObjectType):Entity?=when(type) {
        SpatialObjectType.MAGIC_TREE -> magic?.root
        SpatialObjectType.TODO_TREE -> tree?.root
        SpatialObjectType.TOMATO_CLOCK -> clock?.root
        else -> null
    }
    /**
     * 5B revision: the To-Do Tree stays out of the scene until its gift is claimed and confirmed.
     * Visibility only: the tree's identity, saved pose and data are untouched.
     */
    private var todoAvailable=true
    fun setTodoAvailable(available:Boolean) {
        if(modeLease?.registered==false) return
        if(todoAvailable==available && tree?.root?.enabled==(presented && treePlacementVisible && available)) {TodoTreeGateProbe.report("Shared",tree?.root);return}
        todoAvailable=available
        tree?.root?.let {
            it.enabled=presented && treePlacementVisible && available
            Log.i(GARDEN_TAG,"TODO_TREE_GATE space=Shared available=$available enabled=${it.enabled}")
        }
        TodoTreeGateProbe.report("Shared",tree?.root)
        if(!available) {todoPanel?.enabled=false;panelBars[PanelKey.Todo]?.hide()}
        announce()
    }
    private var clockPlacementVisible=true
    fun setPomodoroAvailable(available:Boolean) {
        if(modeLease?.registered==false) return
        pomodoroAvailable=available
        PomodoroUnlockGate.apply(clock?.root,presented && available && clockPlacementVisible,"Shared")
        loadingMarker?.enabled=presented && available
        if(!available) {timerPanel?.enabled=false;panelBars[PanelKey.Timer]?.hide()}
        announce()
    }
    private var owner: Entity?=null
    private var factory: FlowerpotVisualFactory?=null
    private var content: SpatialViewContent?=null
    private val instances=linkedMapOf<String,PotInstance>()
    private val applied=mutableMapOf<String,FlowerpotData>()
    private var halfExtent: Vector3?=null
    private var tree: TodoTreeInstance?=null
    private var appliedTree: TodoTreeData?=null
    private var treePlacementAttempted=false
    private var clock: TomatoClockInstance?=null
    private var loadingMarker: Entity?=null
    private val panelRoots=mutableSetOf<Entity>()
    private var todoPanel: Entity?=null
    private var todoProfile: TodoProjectionProfile?=null
    private var todoPanelScale=1f
    private var todoPanelVisible=false
    private var previousTodoFit: PanelFit?=null
    private var previousTreeRayProbe: String?=null
    private var timerPanel: Entity?=null
    private var timerPanelVisible: Boolean?=null
    private var projection: ProjectionProfile?=null
    private var projectionScale=1f
    private var projectionRequested=false
    private var previousPanelFit: PanelFit?=null
    private var projectionDiagnosticPending=true
    private var appliedClock: TomatoClockData?=null
    private var clockPlacementAttempted=false
    fun create(content: SpatialViewContent) {
        check(owner==null)
        this.content=content
        GardenInputDiagnostics.scene=java.lang.ref.WeakReference(this)
        owner=Entity().apply { setName("GardenPlacementOwner") }
        modeLease=modeOwner?.register(checkNotNull(owner)) {presented=it;applyVisibility()}
        content.addEntity(checkNotNull(owner))
        factory=FlowerpotFactory()
        Log.i(GARDEN_TAG,"MULTI_SCENE_READY owner=${owner?.id}")
    }
    fun reconcile(pots: List<FlowerpotData>,draggingId: String?,clockData: TomatoClockData?=null, treeData: TodoTreeData?=null) {
        if(modeLease?.registered==false) return
        val parent=owner ?: return
        // Filter only the projection; never filter the persisted ViewModel layout.
        val visiblePots = if (com.ivory.magicgardenspatial.platform.DeveloperFeatures.experimentalFlowerpots) pots else emptyList()
        val ids=visiblePots.map { it.id }.toSet()
        instances.keys.filterNot { it in ids }.forEach { id ->
            instances.remove(id)?.destroy(); applied.remove(id)
            Log.i(GARDEN_TAG,"POT_REMOVED id=$id count=${instances.size}")
        }
        visiblePots.forEach { data ->
            val instance=instances[data.id] ?: checkNotNull(factory).create(data).also {
                parent.addChild(it.root); instances[data.id]=it
                Log.i(GARDEN_TAG,"POT_CREATED id=${data.id} entity=${it.root.id} transform=${data.transform} bounds=${it.visualBounds(parent)}")
            }
            // Selection/status recomposition must not reset a live dragged transform.
            if(data.id!=draggingId && applied[data.id]!=data) { instance.apply(data); applied[data.id]=data }
        }
        if (treeData != null && treeData.id == tree?.id && treeData.id != draggingId && treeData != appliedTree) {
            tree?.root?.applyTransform(treeData.transform); appliedTree = treeData
        }
        if (clockData != null && clockData.id == clock?.id && clockData.id != draggingId && clockData != appliedClock) {
            clock?.root?.applyTransform(clockData.transform)
            appliedClock = clockData
        }
    }
    suspend fun loadTodoTree(loader: AssetModelLoader, data: TodoTreeData) {
        if(tree != null) return
        val parent = owner ?: return
        modeOwner?.observe()
        val ticket=modeLease?.ticket()
        if(modeOwner!=null && ticket==null) throw CancellationException("Shared mode inactive")
        SpaceEntityOwner.trace("IMPORT_BEGIN","type=TODO_TREE owner=${parent.id} lease=${ticket?.owner} generation=${ticket?.generation}")
        val started = android.os.SystemClock.elapsedRealtime()
        val instance = try {TodoTreeFactory(loader).create(data, parent,
            beforeAttach={if(modeOwner?.qaHooksAllowed==true) SpaceVisualDiagnostics.beforeSharedAdmission?.invoke("TODO_TREE",it)},
            admit={modeOwner?.observe();owner===parent && (modeOwner==null || modeLease?.accepts(ticket)==true)})}
        catch(e:Exception) {SpaceEntityOwner.trace("IMPORT_REJECT","type=TODO_TREE owner=${parent.id} generation=${ticket?.generation} reason=${e.message}");throw e}
        try {
            currentCoroutineContext().ensureActive();modeOwner?.observe()
            if(owner !== parent || (modeOwner!=null && modeLease?.accepts(ticket)!=true)) throw CancellationException("Stale Shared import")
            tree = instance; appliedTree = data;applyVisibility()
            SpaceEntityOwner.trace("IMPORT_ATTACH","type=TODO_TREE entity=${instance.root.id} uuid=${instance.root.getUUID()} owner=${parent.id} lease=${ticket?.owner} generation=${ticket?.generation}")
        } catch(e:Exception) {instance.destroy();SpaceEntityOwner.trace("IMPORT_REJECT","type=TODO_TREE entity=${instance.root.id} owner=${parent.id} generation=${ticket?.generation} reason=${e.message}");throw e}
        Log.i(GARDEN_TAG,"TODO_TREE_LOAD_COMPLETE id=${data.id} durationMs=${android.os.SystemClock.elapsedRealtime()-started}")
    }
    fun placeTreeIfNeeded(onPlaced: (String, PotTransform)->Unit, onUnavailable: ()->Unit) {
        // A withheld tree has no usable presentation bounds; do not turn that into a failed placement.
        if(!presented || !todoAvailable) return
        val instance=tree ?: return
        if(halfExtent==null || treePlacementAttempted) return
        treePlacementAttempted=true
        val pose=findPlacement(instance, instances.values.toList()+listOfNotNull(clock?.takeIf { it.root.enabled }))
        if(pose!=null) { treePlacementAttempted=true;treePlacementVisible=true; instance.root.enabled=true; onPlaced(instance.id,pose) }
        else {treePlacementVisible=false;instance.root.enabled=false; onUnavailable() }
    }
    fun showLoadingMarker(data: TomatoClockData) {
        if(!pomodoroAvailable) return
        val parent=owner ?: return
        if(loadingMarker!=null) return
        val material=com.pico.spatial.core.ecs.resource.UnlitMaterial.create().apply {
            setBaseColor(com.pico.spatial.core.math.Color4(0.91f,0.55f,0.43f,1f))
        }
        loadingMarker=com.pico.spatial.core.ecs.ModelEntity(
            com.pico.spatial.core.ecs.resource.MeshResource.createSphere(0.035f),material).apply {
            setName("TomatoLoadingMarker"); applyTransform(data.transform); parent.addChild(this)
        }
        loadingMarker?.enabled=presented && pomodoroAvailable
        com.ivory.magicgardenspatial.platform.StartupTrace.mark("PLACEHOLDER_CREATED")
    }
    suspend fun loadTomatoClock(loader: AssetModelLoader, data: TomatoClockData) {
        if(clock!=null) return
        val parent = owner ?: return
        modeOwner?.observe()
        val ticket=modeLease?.ticket()
        if(modeOwner!=null && ticket==null) throw CancellationException("Shared mode inactive")
        SpaceEntityOwner.trace("IMPORT_BEGIN","type=TOMATO_CLOCK owner=${parent.id} lease=${ticket?.owner} generation=${ticket?.generation}")
        val instance = try {TomatoClockFactory(loader).create(data,parent,
            beforeAttach={if(modeOwner?.qaHooksAllowed==true) SpaceVisualDiagnostics.beforeSharedAdmission?.invoke("TOMATO_CLOCK",it)},
            admit={modeOwner?.observe();owner===parent && (modeOwner==null || modeLease?.accepts(ticket)==true)})}
        catch(e:Exception) {SpaceEntityOwner.trace("IMPORT_REJECT","type=TOMATO_CLOCK owner=${parent.id} generation=${ticket?.generation} reason=${e.message}");throw e}
        try {
            currentCoroutineContext().ensureActive();modeOwner?.observe()
            if(owner !== parent || (modeOwner!=null && modeLease?.accepts(ticket)!=true)) throw CancellationException("Stale Shared import")
            clock = instance;setPomodoroAvailable(pomodoroAvailable);appliedClock = data
            loadingMarker?.destroy(); loadingMarker=null
            SpaceEntityOwner.trace("IMPORT_ATTACH","type=TOMATO_CLOCK entity=${instance.root.id} uuid=${instance.root.getUUID()} owner=${parent.id} lease=${ticket?.owner} generation=${ticket?.generation}")
        } catch(e:Exception) {instance.destroy();SpaceEntityOwner.trace("IMPORT_REJECT","type=TOMATO_CLOCK entity=${instance.root.id} owner=${parent.id} generation=${ticket?.generation} reason=${e.message}");throw e}
    }
    fun placeClockIfNeeded(onPlaced: (String, PotTransform) -> Unit, onUnavailable: () -> Unit) {
        val instance = clock ?: return
        if (halfExtent == null || clockPlacementAttempted) return
        // A locked model or minimized window has no usable presentation bounds yet.
        // Do not turn that transient state into a permanent failed-placement decision.
        if(!pomodoroAvailable || !instance.root.enabled || instance.visualBounds(owner).isEmpty()) return
        clockPlacementAttempted = true
        val transform = findPlacement(instance, instances.values.toList()+listOfNotNull(tree?.takeIf {it.root.enabled}))
        if (transform != null) {
            Log.i(GARDEN_TAG, "TOMATO_PLACED id=${instance.id} transform=$transform bounds=${instance.visualBounds(owner)}")
            onPlaced(instance.id, transform)
        } else {
            clockPlacementVisible=false
            instance.root.enabled = false
            onUnavailable()
        }
    }
    fun registerPanel(panel: Entity?) { panel?.let { panelRoots.add(it) } }
    fun attachTodoPanel(panel: Entity?, visible: Boolean, panelScale: Float, profile: TodoProjectionProfile) {
        if(modeLease?.registered==false) return
        val instance=tree ?: return
        panel ?: return
        registerPanel(panel)
        if(todoPanel !== panel) {
            todoPanel?.enabled=false
            todoPanel=panel; instance.root.addChild(panel); panel.setName("TodoTaskPanel")
            previousTodoFit=null
            Log.i(GARDEN_TAG,"TODO_PANEL_ATTACHED id=${profile.attachmentId} tree=${instance.id}")
        }
        todoProfile=profile; todoPanelScale=panelScale; todoPanelVisible=visible
        refreshTodoPanel()
    }
    private fun refreshTodoPanel(keep:Boolean=false) {
        val instance=tree ?: return
        val panel=todoPanel ?: return
        val parent=owner ?: return
        val half=halfExtent ?: run { panel.enabled=false; panelBars[PanelKey.Todo]?.hide(); return }
        val profile=todoProfile ?: return
        val top=panelTop(PanelKey.Todo,instance)
        // v1.1 rotate bar: the panel keeps its direction when the tree is turned (identity when it was not).
        val counter=instance.root.yawCounter()
        val origin=instance.root.convertPositionTo(Vector3.ZERO,parent)
        val right=instance.root.convertPositionTo(counter.turn(Vector3(1f,0f,0f)),parent)-origin
        val up=instance.root.convertPositionTo(Vector3(0f,1f,0f),parent)-origin
        val anchor=instance.root.convertPositionTo(Vector3(0f,top+GardenProjection.PlantGapMeters,0f),parent)
        fun point(v: Vector3)=PanelPoint(v.x,v.y,v.z)
        val fit=offsetFit(PanelKey.Todo,anchor,right,up,profile.widthMeters,profile.heightMeters,half,keep)
        if(fit!=null) {
            panelSizes[PanelKey.Todo]=profile.widthMeters*fit.scale to profile.heightMeters*fit.scale
            panel.transform().setPosition(parent.convertPositionTo(Vector3(fit.anchor.x,fit.anchor.y,fit.anchor.z),instance.root)).setQuaternion(counter.quat())
                .setScaleVector(Vector3(todoPanelScale*fit.scale,todoPanelScale*fit.scale,todoPanelScale*fit.scale))
            if(previousTodoFit!=fit) {
                Log.i(GARDEN_TAG,"TODO_PANEL_FIT id=${profile.attachmentId} scale=${fit.scale} widthMeters=${profile.widthMeters*fit.scale} inside=true")
                previousTodoFit=fit
            }
        }
        panel.enabled=presented && todoPanelVisible && instance.root.enabled && fit!=null
        val p=panel.transform().position
        placeBar(PanelKey.Todo,instance.root,p+counter.turn(Vector3(0f,-PanelGrabBar.DROP,PanelGrabBar.FRONT)),panel.enabled,counter.quat())
    }
    fun attachTimerPanel(panel: Entity?, visible: Boolean, panelScale: Float, profile: ProjectionProfile) {
        if(modeLease?.registered==false) return
        val instance=clock ?: return
        panel ?: return
        registerPanel(panel)
        if (timerPanel !== panel) {
            // Size-specific SDK attachments can be cached; only the current mode may render or receive input.
            timerPanel?.enabled=false
            timerPanel=panel
            instance.root.addChild(panel)
            panel.setName("TomatoTimerPanel")
            previousPanelFit=null
            Log.i(GARDEN_TAG,"P0_INPUT_PANEL localId="+panel.id+" uuid="+panel.getUUID()+" host="+profile.attachmentId)
            Log.i(GARDEN_TAG,"TIMER_PANEL_ATTACHED clock=${instance.id} panel=${panel.id}")
        }
        require(panelScale.isFinite() && panelScale>0f)
        projection=profile; projectionScale=panelScale; projectionRequested=visible
        refreshTimerPanel()
    }
    /** Called after every live drag transform as well as every declarative panel update. */
    fun refreshTimerPanel() {
        magicPanel?.let {it.transform().setPosition(it.transform().position)}
        if(modeLease?.registered==false) return
        refreshTodoPanel()
        refreshClockPanel(false)
        // Fixed panels: the tree's panel chooses its side again whenever a plant moves.
        if(!PLANT_PANELS_MOVABLE) rebindMagic(false)
    }
    /** Test/diagnostic: the entity whose axes are the volume's. */
    internal fun volumeRoot()=owner
    /** Test/diagnostic: the shown panel of a plant, or null. */
    internal fun shownPanel(key:PanelKey)=panelOf(key)?.takeIf {it.enabled}
    private fun refreshClockPanel(keep:Boolean) {
        if(modeLease?.registered==false) return
        val instance=clock ?: return
        val panel=timerPanel ?: return
        val parent=owner ?: return
        val half=halfExtent ?: run { panel.enabled=false; panelBars[PanelKey.Timer]?.hide(); return }
        val profile=projection ?: return
        fun point(v: Vector3)=PanelPoint(v.x,v.y,v.z)
        fun vector(p: PanelPoint)=Vector3(p.x,p.y,p.z)
        // v1.1 rotate bar: the panel keeps its direction when the plant is turned (identity when it was not).
        val counter=instance.root.yawCounter()
        val origin=instance.root.convertPositionTo(Vector3.ZERO,parent)
        val right=instance.root.convertPositionTo(counter.turn(Vector3(1f,0f,0f)),parent)-origin
        val up=instance.root.convertPositionTo(Vector3(0f,1f,0f),parent)-origin
        val top=panelTop(PanelKey.Timer,instance)
        val anchor=instance.root.convertPositionTo(Vector3(0f,top+GardenProjection.PlantGapMeters,0f),parent)
        if(projectionDiagnosticPending) {
            for(candidate in listOf(GardenProjection.Expanded,GardenProjection.Compact)) {
                val preview=PanelPlacement.fit(point(anchor),point(right),point(up),candidate.widthMeters,candidate.heightMeters,point(half))
                Log.i(GARDEN_TAG,"TIMER_PANEL_LAYOUT previewOnly=true targetWidth=${candidate.widthMeters} "+
                    "fit=${preview?.scale} widthLocalMeters=${preview?.let { candidate.widthMeters*it.scale }} inside=${preview!=null} corners=${preview?.corners}")
            }
            projectionDiagnosticPending=false
        }
        val fit=offsetFit(PanelKey.Timer,anchor,right,up,profile.widthMeters,profile.heightMeters,half,keep)
        if(fit!=null) {
            panelSizes[PanelKey.Timer]=profile.widthMeters*fit.scale to profile.heightMeters*fit.scale
            panel.transform().setPosition(parent.convertPositionTo(vector(fit.anchor),instance.root)).setQuaternion(counter.quat())
                .setScaleVector(Vector3(projectionScale*fit.scale,projectionScale*fit.scale,projectionScale*fit.scale))
            if(previousPanelFit!=fit) {
                Log.i(GARDEN_TAG,"TIMER_PANEL_FIT targetWidth=${profile.widthMeters} widthLocalMeters=${profile.widthMeters*fit.scale} "+
                    "heightLocalMeters=${profile.heightMeters*fit.scale} fit=${fit.scale} inside=true corners=${fit.corners}")
                previousPanelFit=fit
            }
        } else if(projectionRequested) Log.w(GARDEN_TAG,"TIMER_PANEL_NO_FIT anchor=$anchor half=$half")
        panel.enabled=presented && projectionRequested && instance.root.enabled && fit!=null
        panel.transform().position.let {p -> placeBar(PanelKey.Timer,instance.root,p+counter.turn(Vector3(0f,-PanelGrabBar.DROP,PanelGrabBar.FRONT)),panel.enabled,counter.quat())}
        if(timerPanelVisible!=panel.enabled) {
            timerPanelVisible=panel.enabled
            Log.i(GARDEN_TAG,"TIMER_PANEL_VISIBILITY visible=${panel.enabled} clock=${instance.id}")
        }
    }
    private fun isPanelHit(hit: Entity?): Boolean {
        var node = hit
        while (node != null) {
            if (node in panelRoots) return true
            node = node.getParent()
        }
        return false
    }
    /** Diagnostic evidence only: never bypass a UI hit to force a model click. */
    fun diagnoseTodoClickRoute(expanded: Boolean, force: Boolean = false) {
        val instance=tree ?: return
        val parent=owner ?: return
        val half=halfExtent ?: return
        val scene=parent.scene ?: return
        val bounds=instance.visualBounds(parent)
        val key="$expanded:$bounds:${todoPanel?.enabled}"
        if(!force && previousTreeRayProbe==key) return
        previousTreeRayProbe=key
        for(fraction in listOf(0.12f,0.5f,0.8f)) {
            val hits=scene.rayCast(Vector3(bounds.center.x,bounds.min.y+bounds.size.y*fraction,half.z+0.02f),
                Vector3(0f,0f,-1f),half.z*2+0.1f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),parent).results
            Log.i(GARDEN_TAG,"TREE_CLICK_RAY expanded=$expanded heightFraction=$fraction treeHit=${hits.any { it.entity==instance.root }} "+
                "panelHits=${hits.count { isPanelHit(it.entity) }} hits=${hits.map { it.entity.getName()+":"+it.distance }}")
        }
    }
    fun diagnoseClockBoundary() {
        val instance=clock ?: return
        val parent=owner ?: return
        val half=halfExtent ?: return
        val physics=parent.scene ?: return
        val bounds=instance.visualBounds(parent)
        Log.i(GARDEN_TAG,"P0_BOUNDARY visual="+bounds+" volumeHalf="+half+" root="+instance.root.transform().position)
        for(z in listOf(half.z+0.02f,half.z,half.z-0.004f)) {
            val hits=physics.rayCast(Vector3(bounds.center.x,bounds.center.y,z),Vector3(0f,0f,-1f),half.z*2+0.1f,
                com.pico.spatial.core.ecs.simulation.CollisionCastHitMode.ALL,
                com.pico.spatial.core.ecs.simulation.CollisionGroup(),parent).results
            Log.i(GARDEN_TAG,"P0_BOUNDARY_RAY originZ="+z+" hits="+hits.map { it.entity.getName()+":"+it.distance }+
                " clockHit="+hits.any { it.entity==instance.root })
        }
    }
    fun diagnoseTarget(hit: Entity?, purpose: String): Boolean {
        val target=resolve(hit)
        Log.i(GARDEN_TAG,"P0_INPUT_TARGET purpose="+purpose+" hit="+hit?.id+
            " uuid="+hit?.getUUID()+" name="+hit?.getName()+" enabled="+hit?.enabled+
            " resolved="+target?.id+" kind="+target?.type+" panel="+isPanelHit(hit))
        return if(purpose=="tap") target?.type==SpatialObjectType.TOMATO_CLOCK || target?.type==SpatialObjectType.TODO_TREE || target?.type==SpatialObjectType.MAGIC_TREE else target!=null
    }
    fun isTomatoHit(hit: Entity?) = resolve(hit)?.type == SpatialObjectType.TOMATO_CLOCK
    fun resolve(hit: Entity?): SpatialObjectInstance? {
        if(!presented) return null
        if (isPanelHit(hit)) return null
        var node=hit
        while(node!=null) {
            instances.values.firstOrNull { it.root==node }?.let { return it }
            magic?.takeIf {it.root==node && it.root.enabled}?.let {return it}
            tree?.takeIf { it.root == node && it.root.enabled }?.let { return it }
            clock?.takeIf { it.root == node && it.root.enabled }?.let { return it }
            node=node.getParent()
        }
        return null
    }
    fun get(id: String): SpatialObjectInstance? = magic?.takeIf {it.id==id} ?: instances[id] ?: clock?.takeIf { it.id == id } ?: tree?.takeIf { it.id == id }
    fun hudObstacles(): List<HudBox> {
        val parent = owner ?: return emptyList()
        val bodies = (instances.values.toList()+listOfNotNull(clock,tree,magic)).mapNotNull { instance ->
            val b = instance.visualBounds(parent)
            if (b.isEmpty()) null else HudBox(PotVector(b.min.x,b.min.y,b.min.z),PotVector(b.max.x,b.max.y,b.max.z))
        }
        val projected = listOfNotNull(previousPanelFit.takeIf { timerPanelVisible == true },
            previousTodoFit.takeIf { todoPanel?.enabled == true }).map { fit ->
            HudBox(PotVector(fit.corners.minOf { it.x },fit.corners.minOf { it.y },fit.corners.minOf { it.z }),
                PotVector(fit.corners.maxOf { it.x },fit.corners.maxOf { it.y },fit.corners.maxOf { it.z }))
        }
        return bodies + projected + panelRoots.filter { it.enabled }.mapNotNull { panel ->
            val b = panel.getVisualBounds(parent,true,true)
            if (b.isEmpty()) null else HudBox(PotVector(b.min.x,b.min.y,b.min.z),PotVector(b.max.x,b.max.y,b.max.z))
        }
    }
    // Polish: the unsaved default sits near the volume's mid height instead of its top (saved poses win).
    fun hudDefaultReference(): PotVector? = halfExtent?.let { UiComfortDefaults.sharedMenuReference(PotVector(it.x,it.y,it.z)) }
    /** Half the volume's size (metres), once measured. */
    fun regionHalf(): Vector3? = halfExtent
    /** v1.1 switch portal: an entity of the volume itself, not under the plants' owner, so it shows while they are hidden. */
    fun attachFree(entity: Entity): Boolean { val c=content ?: return false; c.addEntity(entity); return true }
    fun measureRegion(content: SpatialViewContent) {
        val parent=owner ?: return
        val corner=content.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Local,parent)
        val half=Vector3(abs(corner.x),abs(corner.y),abs(corner.z))
        if(half.x<=0f || half.y<=0f || half.z<=0f || half==halfExtent) return
        halfExtent=half
        Log.i(GARDEN_TAG,"REGION_READY halfExtentMeters=$half count=${instances.size}")
        com.ivory.magicgardenspatial.ui.developer.VolumeSizeSpike.reporter=::volumeSpikeReport
    }
    /** v1.1 DEV spike, read only: the measured volume and whether each plant's visual is inside it. */
    private fun volumeSpikeReport():String {
        val parent=owner ?: return "no owner";val half=halfExtent ?: return "no region"
        fun r(v:Float)=Math.round(v*1000)/1000f
        return "half=(${r(half.x)},${r(half.y)},${r(half.z)}) "+SpatialObjectType.entries.mapNotNull {type ->
            val instance=plantInstance(type) ?: return@mapNotNull null
            val b=instance.visualBounds(parent);val p=instance.root.transform().position
            val inside=!b.isEmpty() && b.min.x>=-half.x && b.max.x<=half.x && b.min.y>=-half.y && b.max.y<=half.y && b.min.z>=-half.z && b.max.z<=half.z
            "${type.name}{enabled=${instance.root.enabled} root=(${r(p.x)},${r(p.y)},${r(p.z)}) min=(${r(b.min.x)},${r(b.min.y)},${r(b.min.z)}) max=(${r(b.max.x)},${r(b.max.y)},${r(b.max.z)}) inside=$inside}"
        }.joinToString(" ")
    }
    fun parentDelta(pixels: Vector3): Vector3? {
        val parent=owner ?: return null
        val converter=content ?: return null
        // Verified pixels -> parent meters conversion; translated origins cancel.
        return converter.convertPosition(pixels,ViewCoordinateSpace.Global,parent)-
            converter.convertPosition(Vector3.ZERO,ViewCoordinateSpace.Global,parent)
    }
    fun constrain(instance: SpatialObjectInstance,delta: Vector3): Vector3? {
        val parent=owner ?: return null
        val half=halfExtent ?: return null
        val b=instance.visualBounds(parent)
        if(b.isEmpty()) return null
        val presentation=(instance as? com.ivory.magicgardenspatial.content.assets.MagicTreeInstance)?.presentationBox(parent,com.ivory.magicgardenspatial.ui.magictree.MagicTreePanels.Expanded.widthMeters)
        val min=presentation?.min?.let {Vector3(it.x,it.y,it.z)} ?: b.min
        val max=presentation?.max?.let {Vector3(it.x,it.y,it.z)} ?: b.max
        val low=Vector3(-half.x,-half.y,-half.z)-min
        val high=Vector3(half.x,half.y-CONTROL_CLEARANCE_METERS,half.z)-max
        if(low.x>high.x || low.y>high.y || low.z>high.z) {
            Log.w(GARDEN_TAG,"POT_NO_FIT id=${instance.id} bounds=$b half=$half"); return null
        }
        return Vector3(delta.x.coerceIn(low.x,high.x),delta.y.coerceIn(low.y,high.y),delta.z.coerceIn(low.z,high.z))
    }
    /**
     * v1.1 rotate bar: turns a core plant to [base] plus [steps] steps about the vertical axis and keeps it inside
     * the volume. Its panels keep their place and direction. Display only: the host saves the returned pose.
     * Null when the plant is not there or the turned plant has no room (then nothing changes).
     */
    fun turn(type:SpatialObjectType,base:PotRotation,steps:Int):SpatialObjectSnapshot? {
        if(modeLease?.registered==false) return null
        val instance=plantInstance(type) ?: return null
        val t=instance.root.transform();val before=t.quaternion
        val q=PlantYaw.turned(base,steps)
        t.setQuaternion(com.pico.spatial.core.math.Quat(q.x,q.y,q.z,q.w))
        val inside=constrain(instance,Vector3.ZERO)
        if(inside==null) {t.setQuaternion(before);return null}
        if(inside!=Vector3.ZERO) t.setPosition(t.position+inside)
        refreshTimerPanel();rebindMagic(false)
        Log.i(GARDEN_TAG,"OBJECT_TURNED space=Shared type=$type steps=$steps yawDeg=${Math.toDegrees(PlantYaw.yaw(q).toDouble()).toInt()} nudged=${inside!=Vector3.ZERO}")
        return instance.snapshotObject()
    }
    /** Where a plant's rotate bar sits (owner coordinates): at its base, just in front of it, inside the volume. */
    fun rotateBarAt(type:SpatialObjectType,halfWidth:Float):Vector3? {
        val half=halfExtent ?: return null
        // Headset round: at the front edge of the plant's footprint (the Workspace has no head: the front of the volume).
        val instance=plantInstance(type)?.takeIf {it.root.enabled} ?: return null
        val front=instance.rotateBarPlace(null,0.012f,RotateBarPlace.SHARED_MARGIN_M)?.position ?: return null
        val b=instance.visualBounds(instance.root);val t=instance.root.transform();val p=t.position;val q=t.quaternion;val s=t.scaleVector
        // A plant saved at the very front of the volume has no room in front: the bar goes beside it, never inside it.
        val at=RotateBarPlace.inVolume(front,PotVector(p.x,p.y,p.z),PotRotation(q.x,q.y,q.z,q.w),PotVector(b.min.x,b.min.y,b.min.z),
            PotVector(b.max.x,b.max.y,b.max.z),PotVector(s.x,s.y,s.z),PotVector(half.x,half.y,half.z),halfWidth,RotateBarPlace.SHARED_MARGIN_M)
        return Vector3(at.x,at.y,at.z)
    }
    /** A display-only native control directly under the owner (rotate bars); excluded from plant gestures. */
    fun attachControl(entity:Entity?) {
        entity ?: return
        registerPanel(entity)
        if(entity.getParent()!==owner) owner?.addChild(entity)
    }
    fun findFreeTransform(): PotTransform? {
        val parent = owner ?: return null
        if (halfExtent == null || instances.size >= LayoutValidation.MAX_POTS) return null
        val probe = checkNotNull(factory).create(FlowerpotData(UUID.randomUUID().toString()))
        parent.addChild(probe.root)
        return try {
            findPlacement(probe, instances.values.toList() + listOfNotNull(clock?.takeIf { it.root.enabled }, tree?.takeIf { it.root.enabled }))
        } finally { probe.destroy() }
    }
    private fun findPlacement(target: SpatialObjectInstance, neighbors: List<SpatialObjectInstance>): PotTransform? {
        val parent = owner ?: return null
        val half = halfExtent ?: return null
        val original = target.root.transform().position
        val bounds = neighbors.map { it.visualBounds(parent) }
        for (y in listOf(0f,-0.25f,0.25f)) for (z in listOf(0f,0.25f,-0.25f)) for (x in listOf(0f,-0.25f,0.25f)) {
            target.root.transform().setPosition(Vector3(x,y,z))
            val b = target.visualBounds(parent)
            if (b.isEmpty() || b.min.x < -half.x || b.max.x > half.x || b.min.y < -half.y ||
                b.max.y > half.y-CONTROL_CLEARANCE_METERS || b.min.z < -half.z || b.max.z > half.z) continue
            if (bounds.none { n -> b.min.x < n.max.x+GAP && b.max.x > n.min.x-GAP &&
                b.min.y < n.max.y+GAP && b.max.y > n.min.y-GAP && b.min.z < n.max.z+GAP && b.max.z > n.min.z-GAP }) {
                return target.snapshotObject().transform
            }
        }
        target.root.transform().setPosition(original)
        return null
    }
    fun destroy() {
        modeOwner?.release(owner,modeLease);modeLease=null;presented=modeOwner==null
        plantPress=null;plantTap=null
        if(GardenInputDiagnostics.scene?.get()===this) GardenInputDiagnostics.scene=null
        // The SpatialView owns these canvases. Release parenting, not their SDK lifetime.
        panelRoots.forEach {panel ->
            var ancestor=panel.getParent()
            while(ancestor!=null && ancestor!==owner) ancestor=ancestor.getParent()
            if(ancestor!=null) panel.getParent()?.removeChild(panel)
        }
        runeVfx?.close();runeVfx=null
        panelBars.values.forEach {bar -> bar.entity()?.let(panelRoots::remove);bar.close()}
        panelBars.clear();panelOffsets.clear();magicBind=null
        magic=null;magicPlaced=false;magicPanel=null
        owner?.destroy(); instances.clear(); applied.clear(); tree=null; appliedTree=null; treePlacementAttempted=false; panelRoots.clear(); todoPanel=null; todoProfile=null; previousTodoFit=null; previousTreeRayProbe=null
        loadingMarker=null; timerPanel=null; timerPanelVisible=null; projection=null; previousPanelFit=null; projectionDiagnosticPending=true; projectionRequested=false; factory?.close(); factory=null; owner=null; content=null; halfExtent=null; clock=null; appliedClock=null; clockPlacementAttempted=false
        Log.i(GARDEN_TAG,"MULTI_SCENE_DESTROYED")
    }
    companion object {
        private const val GAP=0.01f
        // Leave room for the compact in-page control region at the top.
        private const val CONTROL_CLEARANCE_METERS=0.12f
    }
}

internal object GardenInputDiagnostics { @Volatile var scene:java.lang.ref.WeakReference<GardenScene>?=null }
