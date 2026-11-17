package com.ivory.magicgardenspatial.domain.model

/** Centered, normalized runtime bodies: compensate the measured bottom/base offset, not asset pivots. */
object CorePlantArrangement {
    const val SharedSupport=-0.94f // 20 mm above the existing 1.92 m volume's base plane.
    const val FullSupport=0f       // Stage-local support; physical floor localization is not implied.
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
