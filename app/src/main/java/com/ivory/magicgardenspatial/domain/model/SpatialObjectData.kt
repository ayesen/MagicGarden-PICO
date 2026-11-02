package com.ivory.magicgardenspatial.domain.model

/** Scene-object identity is separate from a model hierarchy's ephemeral native Entity ID. */
enum class SpatialObjectType { FLOWERPOT, TOMATO_CLOCK, TODO_TREE }
data class SpatialObjectSnapshot(val id: String, val type: SpatialObjectType, val transform: PotTransform)
data class TodoTreeData(val id: String, val transform: PotTransform = PotTransform())

data class TomatoClockData(val id: String, val transform: PotTransform = PotTransform())

data class SpatialAssetDefinition(
    val id: String,
    val assetPath: String,
    val sha256: String,
    val byteSize: Long,
    val sourceHeightMeters: Float,
    val displayHeightMeters: Float,
)

object SpatialAssetCatalog {
    val TodoTree = SpatialAssetDefinition(
        id = "todo_tree", assetPath = "models/todo/TodoTree.runtime.glb",
        sha256 = "4c742a3cbf0b2995f2eddf9c8b88cf0054538e0c8d0180aefd82404c4799abcc", byteSize = 3544804L,
        sourceHeightMeters = 0.97955322265625f, displayHeightMeters = 0.30f,
    )
    // Supplied artwork copied byte-for-byte; prior assets remain available for rollback.
    val TripoClockPotato = SpatialAssetDefinition(
        id = "pomodoro_tripo_clock_potato",
        assetPath = "models/pomodoro/TripoClockPotato.glb",
        sha256 = "1450e4da16a01da446b941066e8e89629e4cb24f32fa58dad9de0406194797c2",
        byteSize = 64_725_376L,
        sourceHeightMeters = 0.9793396f,
        displayHeightMeters = 0.28f,
    )
    // Core glTF runtime derivative; original Tripo copy remains available unchanged.
    val TripoClockPotatoRuntime = TripoClockPotato.copy(
        id = "pomodoro_tripo_clock_potato_runtime",
        assetPath = "models/pomodoro/TripoClockPotato.runtime.glb",
        sha256 = "1f78ebe606aa46f5049c093e5d68b27bd6302c94a40f6bfa5ba78412099cae66",
        byteSize = 5_963_696L,
    )

    val TomatoClock = SpatialAssetDefinition(
        id = "pomodoro_tomato_clock",
        assetPath = "models/pomodoro/PomodoroTomatoClock.glb",
        sha256 = "ec7c6c280ca87f1a011d01f4b06065a6683aa5f2a46187178d5983780cdb7dec",
        byteSize = 1_234_816L,
        sourceHeightMeters = 2.8065238f,
        displayHeightMeters = 0.28f,
    )
    // Derived static runtime copy; original GLB remains packaged and unchanged.
    val TomatoClockRuntime = TomatoClock.copy(
        id = "pomodoro_tomato_clock_runtime",
        assetPath = "models/pomodoro/PomodoroTomatoClock.runtime.glb",
        sha256 = "917110b994b350ce124ce3ff0aa76ccb2b663332d7d94974f10552fe7a87e070",
        byteSize = 1671592L,
    )
}
