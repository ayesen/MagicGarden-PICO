package com.ivory.magicgardenspatial.ui.garden

import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.model.*

data class GardenUiState(
    val pots: List<FlowerpotData> = emptyList(),
    val selectedId: String? = null,
    val todoTree: TodoTreeData? = null,
    val treeNeedsPlacement: Boolean = false,
    val tomatoClock: TomatoClockData? = null,
    val clockNeedsPlacement: Boolean = false,
    val assetError: String? = null,
    val loading: Boolean = true,
    val loadFailed: Boolean = false,
    val saving: Boolean = false,
    val message: String = Str.LOADING_GARDEN.text(),
)

sealed interface GardenEvent {
    data class Add(val transform: PotTransform?) : GardenEvent
    data class Select(val id: String) : GardenEvent
    data class Move(val id: String, val transform: PotTransform) : GardenEvent
    data class MoveTodoTree(val id: String, val transform: PotTransform) : GardenEvent
    data class MoveTomatoClock(val id: String, val transform: PotTransform) : GardenEvent
    data class AssetLoadFailed(val message: String) : GardenEvent
    data object RemoveSelected : GardenEvent
    data object Save : GardenEvent
}
