package com.ivory.magicgardenspatial.domain.model

/** Keep the hit surface inside the rendered bounds when the model is flush with a volume face. */
object TomatoColliderGeometry {
    const val FaceInsetMeters = 0.002f
    fun insetDimension(visualSize: Float): Float {
        require(visualSize.isFinite() && visualSize > FaceInsetMeters * 2)
        return visualSize - FaceInsetMeters * 2
    }
}
