package com.ivory.magicgardenspatial.ui.inventory

import com.ivory.magicgardenspatial.content.InventoryPanelScene
import com.ivory.magicgardenspatial.content.PotDragHandler

/** Test/diagnostic only: the live Full Space host's Inventory state and the two actions a test cannot point at. */
internal object GardenDecorDiagnostics {
    @Volatile var mode: DecorMode = DecorMode.Idle
    /** v1.1 wall items: the host's grab of a hung item (freezes its wall), the tray hint, the walls and the shown wall overlays. */
    @Volatile var grabWall: ((String) -> Boolean)? = null
    @Volatile var hint: String? = null
    @Volatile var walls: (() -> List<com.ivory.magicgardenspatial.domain.decor.WallFace>)? = null
    /** Round 7: a panel is gliding after the view now; thumbstick calls handled since the app started. */
    @Volatile var following = false
    /** 1.1.0: following is paused now (an Ivy tool is active, or something is dragged). */
    @Volatile var followPaused = false
    /** Test/diagnostic: the Magic Ivy slot's count as last drawn (placed, capacity). */
    @Volatile var ivyCount: Pair<Int, Int>? = null
    @Volatile var summons = 0
    @Volatile var releaseSnapped: (() -> Unit)? = null
    @Volatile var menuPlace: (() -> com.ivory.magicgardenspatial.domain.model.PotVector?)? = null
    /** Round 7: the real-room garden's reference: its state's name and the frame of this session; null in the Immersive Garden. */
    @Volatile var roomFrame: (() -> Pair<String, com.ivory.magicgardenspatial.domain.surface.RoomFrame>?)? = null
    @Volatile var highlightedWalls: (() -> Set<String>)? = null
    /** Tests only: the garden behaves as if no wall were detected. */
    @Volatile var hideWalls = false
    @Volatile var inventoryOpen = false
    /** The Inventory entry is available (unlocked and revealed). */
    @Volatile var barShown = false
    /** The tool bar is shown (only inside a mode). */
    @Volatile var toolsShown = false
    /** The host's "open the Inventory" action (the system menu's Inventory entry). */
    @Volatile var openInventory: (() -> Unit)? = null
    /** A controller tap on a placed item: enters edit mode for it. */
    @Volatile var tapItem: ((String) -> Unit)? = null
    /** A controller tap on a surface or another plant ("elsewhere"), and the A / X shortcut: both cancel the edit. */
    @Volatile var tapElsewhere: (() -> Unit)? = null
    /** A controller tap on a core plant in the garden (press, then tap). */
    @Volatile var tapPlant: ((com.ivory.magicgardenspatial.domain.model.SpatialObjectType) -> Unit)? = null
    @Volatile var shortcut: (() -> Unit)? = null
    /** A tap on an end of the rotate bar of the object with this ID (-1 left, +1 right), and a pull of its handle by this many notches. */
    @Volatile var turnTap: ((String, Int) -> Unit)? = null
    @Volatile var turnPull: ((String, Int) -> Unit)? = null
    /** The same for the Workspace's core plants (bars are listed as "Shared:<type name>"). */
    @Volatile var sharedTurnTap: ((com.ivory.magicgardenspatial.domain.model.SpatialObjectType, Int) -> Unit)? = null
    @Volatile var sharedTurnPull: ((com.ivory.magicgardenspatial.domain.model.SpatialObjectType, Int) -> Unit)? = null
    /** The live rotate bars: by plant type name, and "Item" for the item being edited. */
    val rotateBars = java.util.concurrent.ConcurrentHashMap<String, com.ivory.magicgardenspatial.content.RotateBar>()
    /** Bottom centre of the edit HUD as last applied (Stage metres), or null when it is not shown. */
    @Volatile var hudAt: com.ivory.magicgardenspatial.domain.model.PotVector? = null
    /** The tools canvas (Ivy tool bar, or the edit HUD), to read its direction. Main thread only. */
    @Volatile var tools: com.pico.spatial.core.ecs.Entity? = null
    /** The host's plant and item drag (grab, move, release). */
    @Volatile var drag: PotDragHandler? = null
    @Volatile var panel: InventoryPanelScene? = null
    /** v1.1 doors: a tap on the Immersive Garden's house door, whether its button is shown, a press of the shown door button, and the menu's switch. */
    @Volatile var tapDoor: (() -> Unit)? = null
    @Volatile var doorPrompt = false
    @Volatile var pressDoor: (() -> Unit)? = null
    @Volatile var switchGarden: (() -> Unit)? = null

    fun clear(owner: InventoryPanelScene) {
        if (panel !== owner) return
        mode = DecorMode.Idle; inventoryOpen = false; barShown = false; toolsShown = false; drag = null; panel = null
        tapItem = null; tapElsewhere = null; tapPlant = null; shortcut = null; turnTap = null; turnPull = null; rotateBars.clear(); hudAt = null; tools = null; openInventory = null
        grabWall = null; hint = null; walls = null; highlightedWalls = null; hideWalls = false
        tapDoor = null; doorPrompt = false; pressDoor = null; switchGarden = null
    }
}
