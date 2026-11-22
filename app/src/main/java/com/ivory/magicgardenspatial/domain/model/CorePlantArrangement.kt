package com.ivory.magicgardenspatial.domain.model

/** Centered, normalized runtime bodies: compensate the measured bottom/base offset, not asset pivots. */
object CorePlantArrangement {
    const val SharedSupport=-0.94f // 20 mm above the existing 1.92 m volume's base plane.
    const val FullSupport=0f       // Stage-local support; physical floor localization is not implied.
    fun height(type:SpatialObjectType,full:Boolean):Float=when(type) {
        SpatialObjectType.MAGIC_TREE -> if(full) MagicTreeModel.FullHeight else MagicTreeModel.SharedHeight
        SpatialObjectType.TOMATO_CLOCK -> SpatialAssetCatalog.PomodoroPlant.displayHeightMeters
        SpatialObjectType.TODO_TREE -> SpatialAssetCatalog.TodoTree.displayHeightMeters
        else -> error("Not a core plant")
    }
    /** MVP B2: offset to the player's right for default Full Space placement (same order as the Shared row). */
    fun fullLateral(type:SpatialObjectType)=when(type) {SpatialObjectType.MAGIC_TREE->-.60f;SpatialObjectType.TOMATO_CLOCK->.05f;else->.60f}
    /** Nominal root-relative footprint for a plant whose model is hidden or not loaded yet (bodies are centred). */
    fun fullFootprint(type:SpatialObjectType):com.ivory.magicgardenspatial.domain.surface.PlantFootprint {
        val h=height(type,true)/2; val r=if(type==SpatialObjectType.MAGIC_TREE) .30f else .12f
        return com.ivory.magicgardenspatial.domain.surface.PlantFootprint(
            com.ivory.magicgardenspatial.domain.surface.SurfacePoint(-r,-h,-r),com.ivory.magicgardenspatial.domain.surface.SurfacePoint(r,h,r))
    }
    fun pose(type:SpatialObjectType,full:Boolean):PotTransform {
        val height=when(type) {
            SpatialObjectType.MAGIC_TREE -> if(full) MagicTreeModel.FullHeight else MagicTreeModel.SharedHeight
            SpatialObjectType.TOMATO_CLOCK -> SpatialAssetCatalog.PomodoroPlant.displayHeightMeters
            SpatialObjectType.TODO_TREE -> SpatialAssetCatalog.TodoTree.displayHeightMeters
            else -> error("Not a core plant")
        }
        val x=when(type) {SpatialObjectType.MAGIC_TREE->-.52f;SpatialObjectType.TOMATO_CLOCK->.20f;else->.74f}
        return PotTransform(PotVector(x,(if(full) FullSupport else SharedSupport)+height/2,if(full) -1.65f else -.12f))
    }
}
