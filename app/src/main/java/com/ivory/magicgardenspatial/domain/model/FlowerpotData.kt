package com.ivory.magicgardenspatial.domain.model

import java.util.UUID
import kotlin.math.abs

data class PotVector(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)
data class PotRotation(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f, val w: Float = 1f)
data class PotTransform(
    val position: PotVector = PotVector(),
    val rotation: PotRotation = PotRotation(),
    val scale: PotVector = PotVector(1f, 1f, 1f),
)
data class FlowerpotData(val id: String, val transform: PotTransform = PotTransform())

object LayoutValidation {
    const val MAX_POTS = 64

    fun validate(pots: List<FlowerpotData>) {
        require(pots.size <= MAX_POTS) { "Too many pots" }
        require(pots.map { it.id }.toSet().size == pots.size) { "Duplicate pot IDs" }
        pots.forEach { pot ->
            require(UUID.fromString(pot.id).toString() == pot.id) { "Invalid pot ID" }
            val (p, q, s) = pot.transform
            require(listOf(p.x, p.y, p.z).all { it.isFinite() && abs(it) <= 10f }) { "Invalid position" }
            require(listOf(s.x, s.y, s.z).all { it.isFinite() && it > 0f && it <= 10f }) { "Invalid scale" }
            val norm = q.x*q.x + q.y*q.y + q.z*q.z + q.w*q.w
            require(norm.isFinite() && abs(norm - 1f) < 0.01f) { "Invalid rotation" }
        }
    }
}
