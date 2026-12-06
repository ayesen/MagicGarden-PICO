package com.ivory.magicgardenspatial.ui.roomgarden

import android.util.Log
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import com.ivory.magicgardenspatial.ui.hud.MainHudPlacementStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * MVP B2: sets each Full Space core plant once on a detected support surface in front of the player
 * ([FullPlantPlacement]); MVP B1: while no surface is known (spatial data refused or not there yet) the plant
 * waits at a comfort pose in front of the player instead of the assumed floor. Only plants without a
 * [FullSurfaceMarker] receipt are touched; a plant the player moved is never moved again. Shared Space
 * placements are not read or written.
 */
/**
 * Detected planes arrive one by one (a low table can be reported before the floor). Returns the support
 * planes once their set has not changed for one second; suspends until then, so call it with a timeout.
 */
internal suspend fun stableSupports(read:()->List<DetectedSurface>):List<DetectedSurface> {
    var last=emptySet<String>();var same=0
    while(true) {
        val now=read();val ids=now.map { it.id }.toSet()
        if(ids.isNotEmpty() && ids==last) { if(++same>=4) return now } else { last=ids;same=0 }
        kotlinx.coroutines.delay(250)
    }
}

internal class FullPlantSettler(private val scene:RoomGardenScene,private val layout:RoomGardenLayoutStore,
    private val magic:MainHudPlacementStore,private val marker:FullSurfaceMarker,
    /** v1.1 Immersive Garden: the layout is fixed around the Stage origin, and the Magic Tree belongs on its stone patch. */
    private val immersive:Boolean=false,
    /** Round 7: saved poses are in the room's coordinates; shown ones in the Stage's (RoomFrame). Identity by default. */
    private val inStage:(com.ivory.magicgardenspatial.domain.model.PotTransform)->com.ivory.magicgardenspatial.domain.model.PotTransform={it},
    private val inRoom:(com.ivory.magicgardenspatial.domain.model.PotTransform)->com.ivory.magicgardenspatial.domain.model.PotTransform={it}) {
    private val mutex=Mutex()
    private val provisional=mutableSetOf<SpatialObjectType>()

    suspend fun pending():Boolean=withContext(Dispatchers.IO) { marker.unsettled().isNotEmpty() }
    /** The player released this plant: its pose is the player's from now on. */
    suspend fun moved(type:SpatialObjectType) { withContext(Dispatchers.IO) { marker.settle(setOf(type)) } }

    suspend fun run(entry:PlayerFrame,supports:Collection<DetectedSurface>,dragging:String?) = mutex.withLock {
        // Immersive Garden: measured from the standing spot (not from where the head happens to be), straight ahead.
        val frame=if(immersive) PlayerFrame(com.ivory.magicgardenspatial.domain.surface.SurfacePoint(0f,entry.head.y,0f)) else entry
        var pending=withContext(Dispatchers.IO) { marker.unsettled() }
        // Immersive Garden: the Magic Tree has a fixed spot (ImmersiveGardenLayout.magicTree); it is never settled here.
        if(immersive && SpatialObjectType.MAGIC_TREE in pending) { withContext(Dispatchers.IO) { marker.settle(setOf(SpatialObjectType.MAGIC_TREE)) };pending=pending-SpatialObjectType.MAGIC_TREE }
        if(pending.isEmpty()) return@withLock
        magic.initialize()
        val saved=layout.state.value.layout ?: return@withLock
        val magicState=magic.state.value
        fun id(type:SpatialObjectType)=when(type) {
            SpatialObjectType.MAGIC_TREE -> MagicTreeModel.FullId
            SpatialObjectType.TOMATO_CLOCK -> saved.clock.id
            else -> saved.tree.id
        }
        fun current(type:SpatialObjectType)=inStage(when(type) {
            SpatialObjectType.MAGIC_TREE -> magicState.transform ?: MagicTreeModel.fullInitial
            SpatialObjectType.TOMATO_CLOCK -> saved.clock.transform
            else -> saved.tree.transform
        })
        val requests=pending.filter { it!=SpatialObjectType.MAGIC_TREE || (magicState.loaded && magicState.writable) }.map { type ->
            PlantRequest(type.name,scene.footprint(id(type))?.takeIf { it.valid() } ?: CorePlantArrangement.fullFootprint(type),
                if(immersive && type==SpatialObjectType.MAGIC_TREE) 0f else CorePlantArrangement.fullLateral(type))
        }
        val plan=if(supports.isEmpty()) emptyMap() else withContext(Dispatchers.Default) { FullPlantPlacement.choose(supports,frame,requests) }
        val settled=mutableSetOf<SpatialObjectType>()
        for(request in requests) {
            val type=SpatialObjectType.valueOf(request.key)
            if(dragging==id(type)) continue
            val rest=plan[request.key]
            if(rest==null && type in provisional) continue
            val p=rest?.position ?: FullPlantPlacement.comfort(frame,request)
            val pose=current(type).copy(position=PotVector(p.x,p.y,p.z))
            if(runCatching { LayoutValidation.validate(listOf(FlowerpotData(id(type),pose))) }.isFailure) continue
            val snapshot=SpatialObjectSnapshot(id(type),type,pose)
            scene.place(snapshot) // No effect before the model is loaded; the load then uses the saved pose.
            if(type==SpatialObjectType.MAGIC_TREE) magic.save(inRoom(pose)) else layout.move(snapshot.copy(transform=inRoom(pose)))
            if(rest!=null) settled.add(type) else provisional.add(type)
            Log.i("MagicGardenRoom","FULL_PLANT_PLACED type=$type source=${when {rest==null->"comfort";rest.surfaceId==null->"floor-level";rest.table->"table";else->"floor"}} " +
                "surface=${rest?.surfaceId} position=$p supports=${supports.size} head=${frame.head} ahead=${frame.ahead}")
        }
        if(settled.isNotEmpty()) withContext(Dispatchers.IO) { marker.settle(settled) }
    }
}
