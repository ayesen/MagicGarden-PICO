package com.ivory.magicgardenspatial.domain.model

data class HudBox(val min: PotVector, val max: PotVector)

/** Fixed-size panel fit. A reference point is supplied once, never followed every frame. */
object MainHudPlacement {
    const val WIDTH = 0.28f
    const val HEIGHT = WIDTH * 260f / 440f
    const val DEPTH = 0.012f
    private const val MARGIN = 0.008f

    fun constrain(position: PotVector, half: PotVector): PotVector? {
        // Include the rear collider, offset behind the panel so it cannot cover native controls.
        val room = PotVector(half.x - WIDTH/2 - MARGIN, half.y - HEIGHT/2 - MARGIN, half.z - DEPTH*1.5f - MARGIN)
        if (listOf(room.x, room.y, room.z).any { !it.isFinite() || it < 0f } ||
            listOf(position.x, position.y, position.z).any { !it.isFinite() }) return null
        return PotVector(position.x.coerceIn(-room.x,room.x), position.y.coerceIn(-room.y,room.y), position.z.coerceIn(-room.z,room.z))
    }

    fun overlaps(position: PotVector, box: HudBox): Boolean =
        position.x-WIDTH/2 < box.max.x+MARGIN && position.x+WIDTH/2 > box.min.x-MARGIN &&
        position.y-HEIGHT/2 < box.max.y+MARGIN && position.y+HEIGHT/2 > box.min.y-MARGIN &&
        position.z-DEPTH/2 < box.max.z+MARGIN && position.z+DEPTH/2 > box.min.z-MARGIN

    fun initial(reference: PotVector, half: PotVector, obstacles: List<HudBox>): PotVector? {
        // Prefer the requested reference, then mid-height/right/front positions with measured clearance.
        // Mid height first: a default near the top of the volume is far above the eyes.
        val candidates = sequence {
            yield(reference)
            for (y in listOf(0f, 0.45f, -0.45f, 0.72f))
                for (x in listOf(0.72f, 0.35f, 0f, -0.45f))
                    for (z in listOf(0.82f, 0.5f, 0f, -0.5f)) yield(PotVector(half.x*x,half.y*y,half.z*z))
        }
        return candidates.mapNotNull { constrain(it,half) }.firstOrNull { p -> obstacles.none { overlaps(p,it) } }
    }
}
