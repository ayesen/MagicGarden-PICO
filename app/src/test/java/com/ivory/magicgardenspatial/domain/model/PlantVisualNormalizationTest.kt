package com.ivory.magicgardenspatial.domain.model

import org.junit.Assert.*
import org.junit.Test

class PlantVisualNormalizationTest {
    @Test fun replacementsKeepApprovedEnvelopeWithNewSourcePivotsAndAspect() {
        for((definition,source) in listOf(
            SpatialAssetCatalog.TodoTree to PotVector(.769042969f,.999511719f,.506347656f),
            SpatialAssetCatalog.PomodoroPlant to PotVector(.858886719f,.999511719f,.500488281f))) {
            val scale=PlantVisualNormalization.scale(definition,source)
            val target=checkNotNull(definition.displayEnvelopeMeters)
            assertEquals(target.x,source.x*scale.x,.000001f)
            assertEquals(target.y,source.y*scale.y,.000001f)
            assertEquals(target.z,source.z*scale.z,.000001f)
        }
    }
    @Test fun legacyFallbackKeepsUniformScaling() {
        val scale=PlantVisualNormalization.scale(SpatialAssetCatalog.TripoClockPotatoRuntime,PotVector(.81f,.9793396f,.484f))
        assertEquals(scale.x,scale.y,0f);assertEquals(scale.y,scale.z,0f)
        assertEquals(.28f,scale.y*.9793396f,.000001f)
    }
    @Test fun invalidMeasuredOrTargetBoundsFailBeforeNativeScale() {
        for(value in listOf(0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)) {
            assertThrows(IllegalArgumentException::class.java) {
                PlantVisualNormalization.scale(SpatialAssetCatalog.TodoTree,PotVector(value,1f,1f))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlantVisualNormalization.scale(SpatialAssetCatalog.TodoTree.copy(displayEnvelopeMeters=PotVector(1f,.4f,1f)),PotVector(1f,1f,1f))
        }
    }
}
