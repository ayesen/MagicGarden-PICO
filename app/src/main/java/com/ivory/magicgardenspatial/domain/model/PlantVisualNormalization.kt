package com.ivory.magicgardenspatial.domain.model

/** Visual-only scale: saved root pose, collider coordinates and panel placement stay independent. */
object PlantVisualNormalization {
    fun scale(definition:SpatialAssetDefinition, measured:PotVector):PotVector {
        require(listOf(measured.x,measured.y,measured.z).all {it.isFinite() && it>0f})
        require(definition.displayHeightMeters.isFinite() && definition.displayHeightMeters>0f)
        val target=definition.displayEnvelopeMeters
        if(target==null) {
            val uniform=definition.displayHeightMeters/measured.y
            return PotVector(uniform,uniform,uniform)
        }
        require(listOf(target.x,target.y,target.z).all {it.isFinite() && it>0f})
        require(kotlin.math.abs(target.y-definition.displayHeightMeters)<0.00001f)
        return PotVector(target.x/measured.x,target.y/measured.y,target.z/measured.z)
    }
}
