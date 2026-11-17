package com.ivory.magicgardenspatial.domain.model

/** Intentional touch regions on the approved 1.05 m trunk. No canopy/flower/leaf hit volume. */
object MagicTreeInteractionGeometry {
    fun bands(base:PotVector,hollow:PotVector,ring:PotVector)=listOf(
        TreeColliderBand(PotVector(hollow.x,hollow.y,(hollow.z+ring.z)/2),PotVector(.18f,.24f,.12f)),
        TreeColliderBand(PotVector(base.x,base.y+.10f,base.z+.04f),PotVector(.14f,.16f,.12f)),
    )
}
