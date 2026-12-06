package com.ivory.magicgardenspatial.content

import android.util.Log
import com.ivory.magicgardenspatial.domain.model.SpatialObjectSnapshot
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.geometry.Offset3D

/** Only movement-space policy varies between the bounded workspace and the room. */
internal interface PlantInteractionScene {
    fun resolve(hit:Entity?):SpatialObjectInstance?
    fun get(id:String):SpatialObjectInstance?
    fun parentDelta(pixels:Vector3):Vector3?
    fun constrain(instance:SpatialObjectInstance,delta:Vector3):Vector3?
    fun refreshTimerPanel()
}

internal class PotDragHandler(private val scene: PlantInteractionScene,private val select: (String)->Unit,private val changed: (SpatialObjectSnapshot)->Unit) {
    constructor(scene:GardenScene,select:(String)->Unit,changed:(SpatialObjectSnapshot)->Unit):this(
        object:PlantInteractionScene {
            override fun resolve(hit:Entity?)=scene.resolve(hit)
            override fun get(id:String)=scene.get(id)
            override fun parentDelta(pixels:Vector3)=scene.parentDelta(pixels)
            override fun constrain(instance:SpatialObjectInstance,delta:Vector3)=scene.constrain(instance,delta)
            override fun refreshTimerPanel()=scene.refreshTimerPanel()
        },select,changed)
    var activeId: String?=null
        private set
    fun start(hit: Entity?) {
        release("PREVIOUS_DRAG_CANCELLED")
        val pot=scene.resolve(hit) ?: return
        activeId=pot.id; pot.dragging(true); select(pot.id)
        com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.pickedUp()
        Log.i(GARDEN_TAG,"OBJECT_SELECTED type=${pot.type} id=${pot.id} entity=${pot.root.id}")
    }
    fun drag(amount: Offset3D,hit: Entity?) {
        val id=activeId ?: return
        val pot=scene.get(id) ?: return
        if(scene.resolve(hit)?.id!=id) return
        val delta=scene.parentDelta(Vector3(amount.x,amount.y,amount.z)) ?: return
        val applied=scene.constrain(pot,delta) ?: return
        val t=pot.root.transform(); t.setPosition(t.position+applied)
        scene.refreshTimerPanel()
        Log.i(GARDEN_TAG,"DRAG_AMOUNT type=${pot.type} id=$id target=${hit?.id} pixels=$amount parentDeltaMeters=$delta applied=$applied positionMeters=${t.position}")
    }
    fun release(reason: String) {
        val id=activeId ?: return
        activeId=null
        scene.get(id)?.let { pot ->
            pot.dragging(false)
            val snapshot=pot.snapshotObject(); changed(snapshot)
            com.ivory.magicgardenspatial.domain.audio.GardenAudio.cues.released()
            Log.i(GARDEN_TAG,"$reason id=$id transform=${snapshot.transform}")
        }
    }
}
