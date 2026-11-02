package com.ivory.magicgardenspatial.domain.model

/** Triangle-clipped horizontal bands measured from the centered, 30 cm runtime GLB.
 * Five primitive boxes avoid applying canopy width to the narrow trunk and pot.
 * Outer faces are inset 2 mm; adjacent bands overlap 2 mm to prevent hit gaps.
 * See artifacts/potted-tree-collider.json for measurements and source hash.
 */
data class TreeColliderBand(val center: PotVector, val size: PotVector)
object PottedTreeColliderGeometry {
    const val RuntimeSha256 = "4c742a3cbf0b2995f2eddf9c8b88cf0054538e0c8d0180aefd82404c4799abcc"
    val envelope = PotVector(0.222883046f,0.300000000f,0.148588697f)
    val bands = listOf(
        TreeColliderBand(PotVector(0.010389062f,-0.118500000f,0.002202462f),PotVector(0.116470471f,0.059000000f,0.113005071f)),
        TreeColliderBand(PotVector(0.014878173f,-0.060000000f,0.002226783f),PotVector(0.175013671f,0.062000000f,0.114656926f)),
        TreeColliderBand(PotVector(-0.001658982f,0.000000000f,-0.005343782f),PotVector(0.215565082f,0.062000000f,0.132022494f)),
        TreeColliderBand(PotVector(0.000976696f,0.060000000f,0.000000000f),PotVector(0.216929653f,0.062000000f,0.144588697f)),
        TreeColliderBand(PotVector(0.006523762f,0.118500000f,-0.001160219f),PotVector(0.169982821f,0.059000000f,0.116290424f))
    )
}
