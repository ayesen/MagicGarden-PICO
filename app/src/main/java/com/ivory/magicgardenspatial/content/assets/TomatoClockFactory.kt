package com.ivory.magicgardenspatial.content.assets

import android.util.Log
import com.ivory.magicgardenspatial.platform.StartupTrace
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.domain.model.*
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Vector3
import kotlin.math.abs
import kotlinx.coroutines.ensureActive

internal class TomatoClockInstance(
    override val id: String,
    override val root: Entity,
    private val grabMarker: Entity,
    override val visual: Entity,
) : SpatialObjectInstance {
    override val type = SpatialObjectType.TOMATO_CLOCK
    override fun visualBounds(relativeTo: Entity?) = visual.getVisualBounds(relativeTo, true, true)
    override fun dragging(active: Boolean) { grabMarker.enabled = active }
    override fun destroy() { root.destroy() }
}

internal class TomatoClockFactory(private val loader: AssetModelLoader) {
    suspend fun create(data: TomatoClockData, placementOwner: Entity,
        beforeAttach:suspend (Entity)->Unit={},admit:()->Boolean={true}): TomatoClockInstance {
        var definition = SpatialAssetCatalog.PomodoroPlant
        val model = try { loader.instantiate(definition) }
        catch(e: kotlinx.coroutines.CancellationException) { throw e }
        catch(e: Exception) {
            Log.w(GARDEN_TAG,"RUNTIME_MODEL_FALLBACK",e)
            definition = SpatialAssetCatalog.TripoClockPotatoRuntime
            try { loader.load(definition) }
            catch(cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch(legacyFailure: Exception) {
                Log.w(GARDEN_TAG,"LEGACY_RUNTIME_MODEL_FALLBACK",legacyFailure)
                definition = SpatialAssetCatalog.TomatoClockRuntime
                loader.load(definition)
            }
        }
        val assemblyStart=StartupTrace.now()
        StartupTrace.mark("ENTITY_SETUP_BEGIN")
        val root = Entity().apply { setName("TomatoClock_${data.id.replace('-', '_')}");enabled=false }
        try {
            root.addChild(model)
            beforeAttach(root)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if(!admit()) throw kotlinx.coroutines.CancellationException("Stale Pomodoro visual owner")
            root.enabled=true
            placementOwner.addChild(root)
            // Measure only after attachment, in the unchanged public wrapper coordinate space.
            val native = model.getVisualBounds(root, true, true)
            check(!native.isEmpty() && abs(native.size.y - definition.sourceHeightMeters) < 0.05f) {
                "GLB native bounds do not match source meters/Y-up contract: $native"
            }
            val visualScale = PlantVisualNormalization.scale(definition,PotVector(native.size.x,native.size.y,native.size.z))
            val originalScale=model.transform().scaleVector
            model.transform().setScaleVector(Vector3(originalScale.x*visualScale.x,originalScale.y*visualScale.y,originalScale.z*visualScale.z))
            val scaled = model.getVisualBounds(root, true, true)
            model.transform().setPosition(model.transform().position - scaled.center)
            val centered = model.getVisualBounds(root, true, true)
            check(abs(centered.center.x) < 0.001f && abs(centered.center.y) < 0.001f && abs(centered.center.z) < 0.001f)
            check(abs(centered.size.y - definition.displayHeightMeters) < 0.001f)
            StartupTrace.mark("BOUNDS_NORMALIZED","durationMs=${StartupTrace.now()-assemblyStart}")
            // Keep a boundary-clamped model hittable: the volume entry ray must start outside its collider.
            val colliderSize = Vector3(
                TomatoColliderGeometry.insetDimension(centered.size.x),
                TomatoColliderGeometry.insetDimension(centered.size.y),
                TomatoColliderGeometry.insetDimension(centered.size.z),
            )
            root.components.set(CollisionComponent(
                collisionShape = listOf(ShapeResource.createBox(colliderSize)),
                physicsMaterial = PhysicsMaterialResource(),
            ))
            root.components.set(InteractableComponent());com.ivory.magicgardenspatial.content.HoverMark.on(root)
            StartupTrace.mark("COLLIDER_READY","durationMs=${StartupTrace.now()-assemblyStart}")
            val models = mutableListOf<ModelComponent>()
            fun inspect(entity: Entity) {
                entity.components[ModelComponent::class.java]?.let { models.add(it) }
                entity.getChildren().forEach(::inspect)
            }
            inspect(model)
            check(models.isNotEmpty() && models.all { it.materials.size > 0 }) { "GLB has missing render geometry/materials" }
            StartupTrace.mark("MATERIALS_INSPECTED","durationMs=${StartupTrace.now()-assemblyStart}")
            // A separate indicator preserves every imported PBR material and clock-hand transform.
            // Performance B1: independent clone of the unchanged process-level marker (no per-plant mesh creation).
            val marker = CoreModelTemplates.grabMarker().apply {
                setName("ClockGrabMarker")
                transform().setPosition(Vector3(0f, centered.max.y + 0.014f, 0f))
                enabled = false
            }
            root.addChild(marker)
            root.applyTransform(data.transform)
            Log.i(GARDEN_TAG, "TOMATO_ASSET_READY asset="+definition.id+" id=${data.id} entity=${root.id} rawBounds=$native normalizedBounds=$centered " +
                "visualScale=$visualScale colliderMeters=$colliderSize models=${models.size} materialSlots=${models.sumOf { it.materials.size }} " +
                "materialContract=verified-source")
            Log.i(GARDEN_TAG,"P0_INPUT_CLOCK localId="+root.id+" uuid="+root.getUUID()+
                " enabled="+root.enabled+" collider="+(root.components[CollisionComponent::class.java]!=null)+
                " interactable="+(root.components[InteractableComponent::class.java]!=null))
            StartupTrace.mark("TOMATO_READY","durationMs=${StartupTrace.now()-assemblyStart}")
            return TomatoClockInstance(data.id, root, marker, model)
        } catch (e: Exception) { root.destroy(); throw e }
    }
}
