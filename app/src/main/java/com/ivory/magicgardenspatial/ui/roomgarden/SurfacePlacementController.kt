package com.ivory.magicgardenspatial.ui.roomgarden

import com.ivory.magicgardenspatial.domain.model.*
import com.ivory.magicgardenspatial.domain.surface.*
import kotlinx.coroutines.flow.*

/** Transient plane identity + current Stage pose: a future WorldTracking adapter may consume this.
 * This is deliberately not a persistent spatial-anchor record.
 */
data class SurfacePlacementCommit(val objectPose:SpatialObjectSnapshot,val detectedPlaneId:String)
data class SurfacePlacementState(val tracking:Boolean=false,val status:String="Starting plane tracking",
    val surfaces:Map<String,DetectedSurface> = emptyMap(),val plant:SpatialObjectSnapshot?=null,
    val footprint:PlantFootprint?=null,val preview:SurfacePlacementCommit?=null,val debug:Boolean=false,
    val message:String="Select a plant, then tap a detected floor or tabletop.")

/** Stage-local state only. Never reads or writes any repository. */
class SurfacePlacementController {
    private val mutable=MutableStateFlow(SurfacePlacementState())
    val state=mutable.asStateFlow()
    fun tracking(running:Boolean,status:String) {
        mutable.value=if(running) mutable.value.copy(tracking=true,status=status)
        else mutable.value.copy(tracking=false,status=status,surfaces=emptyMap(),preview=null,
            message="No tracked support surface. Existing plant positions are unchanged.")
    }
    fun upsert(surface:DetectedSurface) {
        if(!mutable.value.tracking) return
        mutable.value=mutable.value.copy(surfaces=mutable.value.surfaces+(surface.id to surface))
        val preview=mutable.value.preview ?: return
        if(preview.detectedPlaneId==surface.id) {
            val p=preview.objectPose.transform.position
            previewAt(surface.id,SurfacePoint(p.x,p.y+checkNotNull(mutable.value.footprint).min.y,p.z))
        }
    }
    fun remove(id:String) {
        val lost=mutable.value.preview?.detectedPlaneId==id
        mutable.value=mutable.value.copy(surfaces=mutable.value.surfaces-id,
            preview=mutable.value.preview?.takeUnless { it.detectedPlaneId==id },
            message=if(lost) "Surface lost. Tap another detected support surface." else mutable.value.message)
    }
    fun debug() { mutable.value=mutable.value.copy(debug=!mutable.value.debug) }
    fun begin(plant:SpatialObjectSnapshot,footprint:PlantFootprint) {
        mutable.value=mutable.value.copy(plant=plant,footprint=footprint,preview=null,
            message="Tap a detected floor or tabletop to preview. Then Confirm placement.")
    }
    fun cancel() { mutable.value=mutable.value.copy(plant=null,footprint=null,preview=null) }
    fun previewAt(id:String,point:SurfacePoint) {
        val s=mutable.value
        val plant=s.plant ?: return
        val footprint=s.footprint ?: return
        val plane=s.surfaces[id]
        val hit=if(s.tracking && plane?.kind()==SurfaceKind.Support)
            SurfaceGeometry.intersect(SurfaceRay(point+SurfacePoint(0f,0.03f,0f),SurfacePoint(0f,-1f,0f)),plane,0.06f) else null
        val pose=hit?.let { SurfaceGeometry.aligned(it,footprint,plant.transform.scale) }?.takeIf { pose ->
            runCatching { LayoutValidation.validate(listOf(FlowerpotData(plant.id,pose))) }.isSuccess
        }
        mutable.value=s.copy(preview=pose?.let { SurfacePlacementCommit(plant.copy(transform=it),id) },
            message=if(pose!=null) "Preview fits. Confirm placement or tap another surface." else "Footprint does not fit this tracked surface. Try farther from its edge.")
    }
    fun confirm():SurfacePlacementCommit? {
        val s=mutable.value
        val old=s.preview ?: return null
        val footprint=s.footprint ?: return null
        val p=old.objectPose.transform.position
        previewAt(old.detectedPlaneId,SurfacePoint(p.x,p.y+footprint.min.y,p.z))
        val result=mutable.value.preview ?: return null
        cancel()
        return result
    }
    fun snapReleased(plant:SpatialObjectSnapshot,footprint:PlantFootprint,
                     supports:Collection<DetectedSurface> = mutable.value.surfaces.values):SurfacePlacementCommit? {
        val s=mutable.value
        if(!s.tracking) return null
        val p=plant.transform.position
        // MVP B2: the support plane below the released plant, at any height; the pot may overhang an edge.
        val (hit,rootY)=FullPlantPlacement.below(supports,SurfacePoint(p.x,p.y,p.z),footprint) ?: return null
        // 2026-12-05: the plant keeps the turn the player gave it (the aligned pose is upright with no turn of its own).
        return (SurfaceGeometry.aligned(hit,footprint,plant.transform.scale,plantRest=true)?.copy(rotation=plant.transform.rotation)
            ?: plant.transform.copy(position=PotVector(p.x,rootY,p.z))).takeIf { pose ->
            runCatching { LayoutValidation.validate(listOf(FlowerpotData(plant.id,pose))) }.isSuccess
        }?.let { SurfacePlacementCommit(plant.copy(transform=it),hit.surface.id) }
    }
}
