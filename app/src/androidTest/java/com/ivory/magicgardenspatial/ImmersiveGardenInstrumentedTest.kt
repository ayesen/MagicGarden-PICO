package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.content.transform
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.GardenArrivalDiagnostics
import com.ivory.magicgardenspatial.content.assets.MeadowAssets
import com.ivory.magicgardenspatial.content.roomgarden.ImmersiveGardenDiagnostics
import com.ivory.magicgardenspatial.content.roomgarden.ImmersiveGardenSession
import com.ivory.magicgardenspatial.content.roomgarden.ImmersiveGardenTuning
import com.ivory.magicgardenspatial.content.roomgarden.ImmersiveSky
import com.ivory.magicgardenspatial.ui.inventory.InventoryCopy
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.content.roomgarden.RoomPlaneSession
import com.ivory.magicgardenspatial.content.snapshotObject
import com.ivory.magicgardenspatial.data.repository.FileDecorRepository
import com.ivory.magicgardenspatial.data.repository.FileIvyRepository
import com.ivory.magicgardenspatial.data.repository.FileRoomGardenLayoutRepository
import com.ivory.magicgardenspatial.data.repository.FileWallAnchorRepository
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent
import com.ivory.magicgardenspatial.domain.decor.DecorType
import com.ivory.magicgardenspatial.domain.decor.WallMount
import com.ivory.magicgardenspatial.domain.ivy.CourtyardModels
import com.ivory.magicgardenspatial.domain.model.SpatialAssetCatalog
import com.ivory.magicgardenspatial.domain.ivy.ImmersiveGardenLayout
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.surface.SurfacePoint
import com.ivory.magicgardenspatial.domain.surface.SurfaceRay
import com.ivory.magicgardenspatial.domain.text.AppLanguageChoice
import com.ivory.magicgardenspatial.platform.AppLanguage
import com.ivory.magicgardenspatial.platform.IMMERSIVE_DECOR
import com.ivory.magicgardenspatial.platform.IMMERSIVE_IVY
import com.ivory.magicgardenspatial.platform.IMMERSIVE_SURFACE
import com.ivory.magicgardenspatial.platform.ImmersiveGarden
import com.ivory.magicgardenspatial.platform.PlantPlacementStores
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.platform.SpatialDataAccess
import com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy
import com.ivory.magicgardenspatial.ui.inventory.DecorMode
import com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
import com.ivory.magicgardenspatial.ui.roomgarden.FullSurfaceMarker
import com.pico.spatial.core.container.*
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 Immersive Garden on the emulator. Run only with [NewPlayerUiProfileRunner] on emulator-5554: it works on a
 * new empty profile in the cache, never on player saves. It checks the saved switch, both modes, that the two
 * modes never share a save file, Ivy and a wall item on the fixed planes, where the plants stand, and that ten
 * enter/leave cycles in each mode leave nothing behind. Strokes are fed through the session's own entry points; it
 * does not check a controller ray, the passthrough reveal, the lighting, or how anything looks.
 */
@RunWith(AndroidJUnit4::class)
class ImmersiveGardenInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val d get()=GardenDecorDiagnostics
    private val g get()=ImmersiveGardenDiagnostics
    private val services get()=app.developerProfiles.services.value
    private fun nodes():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(node:SemanticsNode) {result+=node;node.children.forEach(::tree)}
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        };return result
    }
    private fun texts(node:SemanticsNode)=node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.map {it.text}
    private fun matches(node:SemanticsNode,label:String)=label in texts(node)
    private fun described(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.contains(label)
    private fun shown(label:String)=nodes().any {matches(it,label)}
    private fun enabled(label:String)=nodes().any {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
    private fun state()="space=${context.getSelfSpaceState()} active=${ImmersiveGarden.active} chosen=${ImmersiveGarden.chosen} roots=${RoomGardenScene.liveRoots.get()} " +
        "plants=${RoomGardenScene.livePlants.get()} immersiveLive=${g.live.get()} sky=${g.sky} ground=${g.ground} planes=${RoomPlaneSession.liveSubscriptions.get()} mode=${d.mode}"
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail("$message; ${state()}")
    }
    private fun clickNode(what:String,find:(SemanticsNode)->Boolean)=await("Missing enabled $what") {
        var clicked=false
        val node=nodes().firstOrNull {find(it) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    private fun click(label:String)=clickNode(label) {matches(it,label)}
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}
    private fun log(text:String)=android.util.Log.i("MagicGardenImmersive","IMMERSIVE_TEST $text")
    private fun scene()=RoomGardenScene.current!!
    private fun sha(f:File)=if(f.exists()) MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") {"%02x".format(it)} else "absent"
    private val realNames=listOf(FileRoomGardenLayoutRepository.FileName,"magic-tree-full-v1.properties",FileIvyRepository.NAME,FileIvyRepository.NAME+".bak",
        FileDecorRepository.NAME,FileDecorRepository.NAME+".bak",FileWallAnchorRepository.NAME,FullSurfaceMarker.FILE)
    private val immersiveNames=listOf(FileRoomGardenLayoutRepository.ImmersiveFileName,PlantPlacementStores.IMMERSIVE_MAGIC,IMMERSIVE_IVY,IMMERSIVE_DECOR,IMMERSIVE_SURFACE)
    private fun hashes(names:List<String>)=names.associateWith {sha(File(services.directory,it))}
    /** v1.1: there is no saved switch any more; the garden is chosen by the button that enters it. Kept so the flows below read as before. */
    private fun setSwitch(on:Boolean) {await("Workspace menu",120_000) {enabled("Enter Garden") && nodes().any {described(it,SystemMenuCopy.IMMERSIVE_DESCRIPTION)}}}
    private fun start() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace did not open",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && enabled("Enter Garden")}
    }
    private fun enterGarden(immersive:Boolean) {
        await("Workspace not ready",120_000) {enabled("Enter Garden") && nodes().any {described(it,SystemMenuCopy.IMMERSIVE_DESCRIPTION)}}
        val before=RoomGardenScene.current
        if(immersive) clickNode("Immersive Garden") {described(it,SystemMenuCopy.IMMERSIVE_DESCRIPTION)} else click("Enter Garden")
        arrived(immersive,before)
    }
    /** Waits until a garden other than [before] is open, of the expected kind, with its plants and surfaces. */
    private fun arrived(immersive:Boolean,before:RoomGardenScene?) {
        await("Full Space navigation",180_000) {context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.current.let {it!=null && it!==before} && shown("Back to Workspace")}
        assertEquals("mode of this entry",immersive,ImmersiveGarden.active)
        await("Plants did not arrive",150_000) {GardenArrivalDiagnostics.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && GardenArrivalDiagnostics.arriving.isEmpty() &&
            RoomGardenScene.livePlants.get()>=2 && RoomIvySession.current!=null}
        if(immersive) {
            await("Immersive surroundings") {g.live.get()==1 && g.skySettled && main {RoomIvySession.current?.trackedWalls()?.keys}==ImmersiveGardenLayout.ivyWalls().keys}
            assertEquals("Immersive mode must not start plane tracking",0,RoomPlaneSession.liveSubscriptions.get())
            await("The switch button names the other garden") {shown("Room Garden") && !shown("Immersive Garden")}
        } else {
            await("Real-room plane tracking") {RoomPlaneSession.liveSubscriptions.get()==1}
            assertEquals(0,g.live.get())
            assertTrue(main {RoomIvySession.current!!.trackedWalls().keys}.none {it.startsWith(ImmersiveGardenLayout.SURFACE_PREFIX)})
            await("The switch button names the other garden") {shown("Immersive Garden") && !shown("Room Garden")}
        }
    }
    private fun leaveGarden() {
        await("Leave not ready",60_000) {enabled("Back to Workspace")}
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && RoomGardenScene.liveRoots.get()==0 && RoomIvySession.current==null}
    }
    private fun earnEverything() {
        assertNull("The test profile must be writable",services.rewards.storageError.value)
        val rewards=services.rewards
        var n=0
        while(!rewards.state.value.completed) {
            val stage=rewards.state.value.currentStage!!
            while(rewards.state.value.bottle!!.energy<stage.requiredEnergy) assertTrue(rewards.accept(ProductivityRewardEvent.TaskCompleted("immersive-test-${n++}")))
            assertTrue(rewards.claimReward(stage.id) is PlantRewardClaimResult.Granted)
        }
    }
    private fun select(slot:String) {
        clickNode("slot $slot") {described(it,"Inventory slot: $slot")}
        await("Slot $slot was not selected") {shown(slot)}
    }
    private fun openInventory() {
        await("Inventory entry") {d.barShown && enabled("Inventory")}
        click("Inventory")
        await("Inventory did not open") {d.inventoryOpen && main {d.panel?.shown}==true && nodes().any {described(it,"Inventory slot: Magic Ivy")}}
    }
    private val left=ImmersiveGardenLayout.walls.first()
    /** A height on the left wall's Ivy plane (it starts above the wall's base and ends under its cap): 0 = its lower edge, 1 = its upper edge. */
    private fun wy(f:Float)=left.bottom+f*(left.height-left.bottom)
    private var pointer=7000L
    /**
     * A point of the yard (the yard's own coordinates, as its planes are built) as the screen hands a pointer's
     * point to the Ivy: through the same conversion. (Round 7: the scene's root is not at the world's origin, on the
     * emulator and on the headset alike; a test that skipped the conversion could not see the house wall fail.)
     */
    private fun pointer(session:RoomIvySession,inYard:SurfacePoint):SurfacePoint=checkNotNull(session.scenePointToStage(inYard))
    private fun stroke(session:RoomIvySession,y:Float,on:ImmersiveGardenLayout.Wall=left,x0:Float=-0.3f):Long {
        val wall=on.wall();var before=0;var id=0L;val p=++pointer
        main {assertTrue(session.drawing.planting);before=session.drawing.paths.size}
        for(i in 0..24) {
            main {session.nativeEvent(p,on.id,pointer(session,wall.pose.toStage(SurfacePoint(x0+i*0.006f,y,0f))),true,i==0,SystemClock.uptimeMillis())}
            SystemClock.sleep(12)
        }
        main {
            session.nativeEvent(p,on.id,pointer(session,wall.pose.toStage(SurfacePoint(x0+0.15f,y,0f))),false,false,SystemClock.uptimeMillis())
            assertEquals("release",session.drawing.lastTermination?.reason)
            assertEquals(before+1,session.drawing.paths.size)
            id=session.drawing.paths.last().id
        }
        await("Stroke $id admitted and grown",90_000) {main {id in session.retainedStrokeIds() && session.completeStems()==session.retainedStrokeIds().size}}
        return id
    }

    @Test fun theSwitchIsOffByDefaultSavedLocalizedAndOffKeepsTheRealRoomGarden() {
        start()
        val file=File(app.filesDir,"immersive-garden-v1.properties")
        try {
            // v1.1 menu: no saved switch. Two entry buttons; the old setting file is neither read nor written.
            setSwitch(false)
            assertFalse(file.exists());assertFalse(ImmersiveGarden.active)
            assertFalse(shown("Immersive Garden: Off") || shown("Immersive Garden: On"))
            main {AppLanguage.set(AppLanguageChoice.Chinese)}
            await("Chinese labels") {shown("进入花园") && shown("沉浸花园")}
            main {AppLanguage.set(AppLanguageChoice.English)}
            await("English again") {shown("Enter Garden") && shown("Immersive Garden")}
            // An old build's saved "on" does not decide anything any more, and is left as it is.
            file.writeText("version=1\nimmersive=on\n")

            // Off: the real-room garden, with plane tracking, without any immersive entity or file.
            val created=g.created.get()
            enterGarden(false)
            assertEquals("No immersive surroundings in the real-room garden",created,g.created.get())
            assertTrue(main {scene().sessionRoot()!!.getChildren().none {it.getName()=="ImmersiveGardenRoot"}})
            leaveGarden()
            assertEquals("The real-room garden writes no immersive file",immersiveNames.associateWith {"absent"},hashes(immersiveNames))

            // On, with a sky picture that cannot be used: a flat warm colour, never black; everything else is there.
            setSwitch(true)
            ImmersiveGardenSession.failSkyForTest=true
            enterGarden(true)
            assertEquals("flat",g.sky)
            assertTrue(main {scene().sessionRoot()!!.getChildren().any {it.getName()=="ImmersiveGardenRoot"}})
            assertEquals(3,g.lights);assertEquals(6,g.walls)
            leaveGarden()
            ImmersiveGardenSession.failSkyForTest=false
            // The panorama cannot be read: the packaged gradient is shown.
            ImmersiveGardenSession.skyAssetsForTest=listOf("textures/immersive/absent.jpg" to "panorama",ImmersiveGardenTuning.SKY_GRADIENT_ASSET to "gradient")
            enterGarden(true)
            assertEquals("gradient",g.sky)
            leaveGarden()
            ImmersiveGardenSession.skyAssetsForTest=null
            enterGarden(true)
            // v1.1 sharp sky: the soft base sphere and both halves of the horizon band, decoded once at app start.
            assertEquals("band",g.sky);assertEquals(2,g.skyBands)
            assertEquals("The sky was ready before the garden: no flat colour",0L,g.skyWaitMs)
            assertEquals(1,ImmersiveSky.loads)
            assertEquals(listOf("ImmersiveGardenSky","ImmersiveGardenSkyBandBack","ImmersiveGardenSkyBandFront"),
                main {scene().sessionRoot()!!.getChildren().first {it.getName()=="ImmersiveGardenRoot"}.getChildren().map {it.getName()}.filter {it.startsWith("ImmersiveGardenSky")}.sorted()})
            assertEquals("The old setting file is untouched","version=1\nimmersive=on\n",file.readText())
            // No Courtyard model is packaged yet: every piece is its placeholder, the patch a flat colour.
            if(main {app.assets.open(CourtyardModels.MANIFEST).bufferedReader().use {CourtyardModels.manifest(it.readText())}}.isEmpty()) {
                assertEquals(CourtyardModels.pieceFiles.keys.associateWith {"placeholder"},g.pieces.toMap())
                assertEquals(0,g.modelUses.get());assertTrue(g.modelsSettled)
            }
            leaveGarden()
        } finally {
            ImmersiveGardenSession.failSkyForTest=false;ImmersiveGardenSession.skyAssetsForTest=null
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
            main {AppLanguage.set(AppLanguageChoice.System)}
        }
    }

    /** Stand-ins for Courtyard files that do not exist yet: the packaged Mushroom Cluster model under each name. */
    private fun standIns(files:List<String>,broken:String?=null) {
        val model=SpatialAssetCatalog.MushroomClusterModel!!
        ImmersiveGardenSession.packagedForTest=files.associateWith {CourtyardModels.Packaged(it,model.sha256,model.byteSize)}
        ImmersiveGardenSession.assetForTest={if(it==broken) model.copy(id="courtyard_broken",sha256="0".repeat(64)) else model}
    }
    private fun noStandIns() {ImmersiveGardenSession.packagedForTest=null;ImmersiveGardenSession.assetForTest=null}

    @Test fun suppliedModelsReplaceTheirPlaceholdersFittedToTheLayoutAndAFileThatCannotBeUsedKeepsItsPlaceholder() {
        start()
        try {
            val M=CourtyardModels;val L=ImmersiveGardenLayout
            // Listed: everything but the coffee table; the house wall's file cannot be used.
            standIns(listOf(M.SIDE_WALL,M.HOUSE_WALL,M.FENCE,M.SOFA,M.TABLE,M.CHAIR,"pot_a.glb"),broken=M.HOUSE_WALL)
            setSwitch(true)
            enterGarden(true)
            await("Models did not settle: ${g.pieces} ${g.fits}",120_000) {g.modelsSettled}
            log("models pieces=${g.pieces.toSortedMap()} uses=${g.modelUses.get()} failures=${g.modelFailures.get()} fits=${g.fits.toSortedMap()}")
            assertEquals(mapOf("side_wall_left" to "model","side_wall_right" to "model","side_wall_left_back" to "model","side_wall_right_back" to "model","fence" to "model","sofa" to "model","table" to "model",
                "chair_front" to "model","chair_back" to "model","house_wall" to "placeholder","coffee_table" to "placeholder"),g.pieces.toMap())
            assertEquals(1,g.modelFailures.get())
            fun near(expected:Float,actual:Float,what:String)=assertEquals("$what ${g.fits}",expected,actual,0.01f)
            // The side wall: one whole segment long, 1.2 m tall, on the ground; the wall line (z = 0 of its place) is where
            // the supplied model's flat face is, the measured part of its depth behind its front.
            g.fitted.getValue(M.SIDE_WALL).let {b -> near(M.SIDE_FACE_INSET*(b[5]-b[2]),b[5],"wall front");near(L.SIDE_LENGTH,b[3]-b[0],"wall length");near(0f,b[1],"wall bottom");near(L.SIDE_HEIGHT,b[4],"wall top")}
            // The table keeps its proportions inside its box (uniform scale): on the ground, centred, touching the box.
            g.fitted.getValue(M.TABLE).let {b -> near(0f,b[1],"table bottom");near(0f,(b[0]+b[3])/2,"table centre x");near(0f,(b[2]+b[5])/2,"table centre z")
                assertTrue("table in its box ${g.fits}",b[4]<=L.table.height+0.01f && b[3]-b[0]<=L.table.sizeX+0.01f && b[5]-b[2]<=L.table.sizeZ+0.01f)
                assertTrue("table fills its box one way ${g.fits}",b[4]>=L.table.height-0.01f || b[3]-b[0]>=L.table.sizeX-0.01f || b[5]-b[2]>=L.table.sizeZ-0.01f)}
            // The sofa keeps its proportions inside its box, bottom-centre on its spot.
            g.fitted.getValue(M.SOFA).let {b -> near(0f,b[1],"sofa bottom");near(0f,(b[0]+b[3])/2,"sofa centre x");near(0f,(b[2]+b[5])/2,"sofa centre z")
                assertTrue(b[3]-b[0]<=L.sofa.sizeZ+0.01f && b[4]<=L.sofa.height+0.01f && b[5]-b[2]<=L.sofa.sizeX+0.01f)}
            g.fitted.getValue(M.FENCE).let {b -> near(L.FENCE_HEIGHT,b[4],"fence top");near(0f,b[1],"fence bottom")}
            val names=main {scene().sessionRoot()!!.getChildren().first {it.getName()=="ImmersiveGardenRoot"}.getChildren().map {it.getName()}}
            val fence=names.count {it.startsWith("ImmersiveModel_fence_")}
            assertTrue("fence segments $fence",fence>=3)
            assertEquals(2,names.count {it.startsWith("ImmersiveModel_chair_")});assertEquals(8,names.count {it.startsWith("ImmersiveModel_pot_")})
            assertEquals(2*L.SIDE_SEGMENTS+fence+1+1+2+8,g.modelUses.get())
            assertEquals(setOf("ImmersivePlaceholder_house_wall","ImmersivePlaceholder_coffee_table"),names.filter {it.startsWith("ImmersivePlaceholder_")}.toSet())
            // The Ivy planes and the surfaces do not depend on the models.
            assertEquals(6,g.walls);assertEquals(ImmersiveGardenLayout.ivyWalls().keys,main {RoomIvySession.current!!.trackedWalls().keys})
            File(context.cacheDir,"immersive-hold.txt").takeIf {it.exists()}?.readText()?.trim()?.toLongOrNull()?.let {SystemClock.sleep(it*1000)}
            leaveGarden()
            assertEquals(0,g.live.get())
            // Without the list the placeholders are back.
            noStandIns()
            enterGarden(true)
            await("settled") {g.modelsSettled}
            assertTrue(g.pieces.values.all {it=="placeholder"} || main {app.assets.open(CourtyardModels.MANIFEST).bufferedReader().use {CourtyardModels.manifest(it.readText())}}.isNotEmpty())
            leaveGarden()
        } finally {
            noStandIns()
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * 2026-12-05 (round 7): Magic Ivy on the house wall, on both sides of the door: the controller ray meets each
     * plane from where the player stands (nothing of the house is in its way), a stroke is drawn on each, one is
     * erased, and the other is there again after leaving and coming back. The door, the step and the eave take no ray.
     */
    @Test fun ivyIsDrawnErasedAndRestoredOnBothSidesOfTheHouseDoor() {
        earnEverything()
        start()
        try {
            enterGarden(true)
            val session=RoomIvySession.current!!
            val L=ImmersiveGardenLayout
            val house=L.walls.filter {it.id.contains("wall-house")}
            assertEquals(2,house.size)
            openInventory();select("Magic Ivy");click("Draw")
            await("Draw did not enter planting") {session.drawing.planting}
            fun mid(w:ImmersiveGardenLayout.Wall,fx:Float,fy:Float)=w.wall().pose.toStage(SurfacePoint((fx-0.5f)*w.width,w.bottom+fy*(w.height-w.bottom),0f))
            fun ray(to:SurfacePoint,eye:SurfacePoint=SurfacePoint(0f,1.4f,0f))=main {session.stageWallHit(SurfaceRay(eye,to-eye))}
            val yard=scene().features().first {it is ImmersiveGardenSession} as ImmersiveGardenSession
            log("ray stoppers in Plant Ivy: ${main {yard.rayStoppers()}}")
            log("scene ray stoppers in Plant Ivy: ${main {yard.sceneRayStoppers()}}")
            for(w in house) {
                // From the standing spot and from two other places in the yard, to nine places on the plane.
                for(eye in listOf(SurfacePoint(0f,1.4f,0f),SurfacePoint(-1.2f,1.5f,-0.8f),SurfacePoint(1.0f,1.2f,1.2f))) for(fx in listOf(0.08f,0.5f,0.92f)) for(fy in listOf(0.08f,0.5f,0.92f)) {
                    val to=mid(w,fx,fy)
                    await("The ray from $eye to ${w.id} at $fx,$fy ($to) meets ${ray(to,eye)}",20_000) {ray(to,eye)==w.id}
                }
            }
            // The door, the step and the eave are no part of a plane: a ray at them meets no Ivy plane.
            for(to in listOf(SurfacePoint(L.DOOR_X,1.0f,L.HOUSE_Z),SurfacePoint(L.DOOR_X,L.HOUSE_STEP_HEIGHT/2,L.HOUSE_Z-L.HOUSE_STEP_OUT),SurfacePoint(1.2f,L.HOUSE_EAVE_Y+0.15f,L.HOUSE_Z)))
                assertNull("No plane at $to",ray(to))
            log("house planes take the ray: ${house.map {"${it.id} x=${it.x} width=${it.width} from=${it.bottom} to=${it.height}"}}")
            val ids=house.map {w -> stroke(session,w.bottom+0.5f*(w.height-w.bottom),w,-0.2f)}
            val extra=stroke(session,house[0].bottom+0.25f*(house[0].height-house[0].bottom),house[0],-0.2f)
            click("Exit Planting")
            await("Planting did not end") {!session.editing}
            openInventory();select("Magic Ivy");click("Erase")
            await("Erase did not enter erasing") {session.erasing}
            main {
                val source=session.stemSources().first {it.path.id==extra}
                val p=pointer(session,house[0].wall().pose.toStage(source.path.points[source.path.points.size/2]))
                assertTrue(session.eraseEvent(9101,house[0].id,p,true,true,SystemClock.uptimeMillis()))
            }
            await("Erased stroke retracts and leaves",60_000) {main {extra !in session.retainedStrokeIds() && session.strokePhases().values.none {it.name=="RETRACTING"}}}
            click("Exit Erasing")
            await("The file holds the two house strokes") {session.savedStatus()?.snapshot?.strokes?.map {it.path.id}==ids}
            assertEquals(house.map {it.id},session.savedStatus()!!.snapshot.strokes.map {it.path.planeId})
            leaveGarden()
            enterGarden(true)
            val again=RoomIvySession.current!!
            await("Both house strokes restored mature",90_000) {main {again.restoredCount()==2 && again.retainedStrokeIds()==ids && again.completeStems()==2}}
            log("house strokes drawn, erased and restored ids=$ids erased=$extra")
            leaveGarden()
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    @Test fun ivyAWallItemAndThePlantsLiveInTheImmersiveGardenWithTheirOwnSaves() {
        earnEverything()
        start()
        try {
            // The real-room garden first, so that its files exist and can be compared byte for byte afterwards.
            setSwitch(false)
            enterGarden(false)
            leaveGarden()
            runBlocking {app.plantPlacements(services).flushRoom();services.ivy.flush()}
            val real=hashes(realNames)
            assertNotEquals("The real-room layout exists","absent",real.getValue(FileRoomGardenLayoutRepository.FileName))
            assertEquals(immersiveNames.associateWith {"absent"},hashes(immersiveNames))
            val asked=SpatialDataAccess.asked.get()

            setSwitch(true)
            enterGarden(true)
            val session=RoomIvySession.current!!
            assertEquals("band",g.sky);assertEquals(3,g.lights);assertEquals(6,g.walls)
            assertTrue("The planes are exactly where the layout says: ${g.wallFlatError}",g.wallFlatError<1e-4f)
            await("Painted lawn") {g.ground=="painted"}
            // 2026-12-04 look: the lawn fades into the sky's ground colour, the stone patch is the supplied picture
            // (straight alpha), contact shadows lie under the yard and under the Magic Tree, tufts stand at the bases.
            await("Look: fade=${g.groundFade} stone=${g.stonePatch} shadows=${g.fixedShadows}+${g.objectShadows} tufts=${g.tufts}",60_000) {
                g.groundFade && g.stonePatch=="texture" && g.fixedShadows==21 && g.objectShadows>=1 && g.tufts==CourtyardModels.tuftSpots.size }
            log("look fade=${g.groundFade} stone=${g.stonePatch} fixedShadows=${g.fixedShadows} objectShadows=${g.objectShadows} tufts=${g.tufts} preloadMs=${com.ivory.magicgardenspatial.content.roomgarden.CourtyardPreload.ms}")
            // 2026-12-05: the stone patch is cut out by alpha (drawn with the solid things, under everything that
            // lies on it), and every contact shadow lies on the surface under its item: the ground (+12 mm) or the
            // top of the table it stands on (+6 mm). The small plants stand on the coffee table from the start.
            assertTrue("stone patch masked",g.stonePatchMasked)
            fun spots()=g.objectShadowSpots
            val coffee=ImmersiveGardenLayout.COFFEE_TOP_HEIGHT;val table=ImmersiveGardenLayout.TABLE_HEIGHT
            fun lies(s:FloatArray)=(s[3]==0f && kotlin.math.abs(s[1]-0.012f)<1e-4f) || ((s[3]==coffee || s[3]==table) && kotlin.math.abs(s[1]-(s[3]+0.006f))<1e-4f)
            await("Shadows on their surfaces: ${spots().map {it.toList()}}") {spots().isNotEmpty() && spots().all(::lies)}
            assertTrue("One on the ground, one on the coffee table: ${spots().map {it.toList()}}",spots().any {it[3]==0f} && spots().any {it[3]==coffee})
            // An item on the other table, sunk a little into it or standing a little above it, then on the lawn beside
            // it: the shadow lies on that table's top, then on the ground (spots fed in place of the scene's own; the
            // same refresh that follows a moved or turned item, every 120 ms).
            val tx=ImmersiveGardenLayout.TABLE_X;val tz=ImmersiveGardenLayout.TABLE_Z
            try {
                for((dx,under) in listOf(0f to table-0.02f,0.12f to table+0.03f)) {
                    ImmersiveGardenSession.shadowSpotsForTest=listOf(floatArrayOf(tx+dx,under,tz,0.2f,0.2f))
                    await("Shadow on the table top at ${tx+dx}: ${spots().map {it.toList()}}") {spots().size==1 && spots().all(::lies) && spots().single().let {
                        it[3]==table && kotlin.math.abs(it[0]-(tx+dx))<1e-4f && kotlin.math.abs(it[2]-tz)<1e-4f}}
                }
                ImmersiveGardenSession.shadowSpotsForTest=listOf(floatArrayOf(tx+0.6f,0.01f,tz,0.2f,0.2f))
                await("Shadow on the ground: ${spots().map {it.toList()}}") {spots().size==1 && spots().all(::lies) && spots().single()[3]==0f}
            } finally {ImmersiveGardenSession.shadowSpotsForTest=null}
            await("The scene's own shadows again") {spots().size==3 && spots().all(::lies) && spots().count {it[3]==coffee}==2}
            log("shadows masked=${g.stonePatchMasked} spots=${spots().map {it.toList()}}")
            assertEquals("No spatial permission prompt in immersive mode",asked,SpatialDataAccess.asked.get())
            assertFalse(shown(SpatialDataAccess.HINT))
            main {
                assertTrue(session.trackedWalls().values.all {it.valid})
                // Outside Plant / Erase Ivy the planes take no ray.
                val eye=SurfacePoint(0f,1.4f,0f);val target=left.wall().pose.toStage(SurfacePoint(0f,wy(0.5f),0f))
                assertNull(session.nativeWallHit(SurfaceRay(eye,target-eye)))
            }

            // ---- Plants: on the ground or a table top, inside the garden, placed once by the existing rules.
            await("The plants were not set on the garden's surfaces",60_000) {File(services.directory,IMMERSIVE_SURFACE).exists() &&
                FullSurfaceMarker(File(services.directory,IMMERSIVE_SURFACE)).unsettled().isEmpty()}
            val heights=ImmersiveGardenLayout.supports.map {it.vertices.first().y}
            val plants=main {scene().plantIds().associateWith {id -> scene().get(id)!!.let {p -> Triple(p.type,p.snapshotObject().transform.position,scene().footprint(id))}}}
            for((id,plant) in plants) {
                val (type,p,footprint)=plant
                log("plant type=$type position=$p footprint=$footprint")
                assertTrue("$type inside the garden: $p",p.x in ImmersiveGardenLayout.AREA_MIN_X..ImmersiveGardenLayout.AREA_MAX_X && p.z in ImmersiveGardenLayout.AREA_MIN_Z..ImmersiveGardenLayout.AREA_MAX_Z)
                val base=p.y+checkNotNull(footprint) {"no footprint for $id"}.min.y
                assertTrue("$type stands on a surface: base=$base",heights.any {kotlin.math.abs(base-it)<0.02f})
                if(type==SpatialObjectType.MAGIC_TREE) {
                    assertEquals("The Magic Tree stands on the ground",0f,base,0.02f)
                    assertEquals("at its fixed spot",ImmersiveGardenLayout.MAGIC_TREE_X,p.x,0.05f);assertEquals("at its fixed spot",ImmersiveGardenLayout.MAGIC_TREE_Z,p.z,0.05f)
                }
            }

            // ---- Magic Ivy on a plane: drawn, erased, saved in its own file.
            openInventory();select("Magic Ivy");click("Draw")
            await("Draw did not enter planting") {session.drawing.planting}
            await("Native physics ray hits the plane's target",30_000) {
                main {val eye=SurfacePoint(0f,1.4f,0f);val target=left.wall().pose.toStage(SurfacePoint(0f,wy(0.5f),0f));session.nativeWallHit(SurfaceRay(eye,target-eye))}==left.id
            }
            val first=stroke(session,wy(0.28f))
            val second=stroke(session,wy(0.72f))
            click("Exit Planting")
            await("Planting did not end") {!session.editing}
            openInventory();select("Magic Ivy");click("Erase")
            await("Erase did not enter erasing") {session.erasing}
            main {
                val source=session.stemSources().first {it.path.id==second}
                val p=pointer(session,left.wall().pose.toStage(source.path.points[source.path.points.size/2]))
                assertTrue(session.eraseEvent(9001,left.id,p,true,true,SystemClock.uptimeMillis()))
            }
            await("Erased stroke retracts and leaves",60_000) {main {second !in session.retainedStrokeIds() && session.strokePhases().values.none {it.name=="RETRACTING"}}}
            click("Exit Erasing")
            await("The immersive stroke file holds exactly the remaining stroke") {session.savedStatus()?.snapshot?.strokes?.map {it.path.id}==listOf(first)}
            assertTrue(session.savedStatus()!!.snapshot.strokes.single().let {it.path.planeId==left.id && it.anchorId==null && it.emulatorScene==null})
            assertSame("The session saves to the immersive store",services.immersiveIvy.state.value,session.savedStatus())

            // ---- A wall item hangs on a plane, flush and upright; no world anchor.
            openInventory()
            await("Lantern slot") {nodes().any {described(it,"Inventory slot: Moonbell Lantern")}}
            select("Moonbell Lantern")
            fun records()=services.immersiveDecor.state.value.snapshot.records
            await("The lantern was not hung") {d.mode==DecorMode.Idle && records().size==1 && scene().decorIds().size==1}
            val lantern=records().single()
            assertEquals(DecorType.MoonbellLantern,lantern.type)
            val at=lantern.transform.position.let {SurfacePoint(it.x,it.y,it.z)}
            val faces=main {d.walls!!.invoke()}
            assertEquals(ImmersiveGardenLayout.ivyWalls().keys,faces.map {it.id}.toSet())
            val face=checkNotNull(WallMount.seat(faces,at)) {"The lantern is not on a plane: $at"}
            assertEquals("flush",WallMount.LIFT_M,WallMount.distance(face,at),2e-3f)
            assertEquals("upright",0f,WallMount.tilt(lantern.transform.rotation),1e-4f)
            log("lantern plane=${face.id} at=$at")
            // ---- A floor item stands on a surface of the garden.
            select("Mushroom Cluster")
            await("The mushroom was not placed") {d.mode==DecorMode.Idle && records().size==2 && scene().decorIds().size==2}
            val mushroom=records().first {it.type==DecorType.MushroomCluster}.transform.position
            assertTrue("inside the garden: $mushroom",mushroom.x in ImmersiveGardenLayout.AREA_MIN_X..ImmersiveGardenLayout.AREA_MAX_X && mushroom.z in ImmersiveGardenLayout.AREA_MIN_Z..ImmersiveGardenLayout.AREA_MAX_Z)
            click("Close")
            val savedDecor=records()
            leaveGarden()

            // ---- Separate saves: the immersive files exist; every real-room file is byte-identical.
            runBlocking {app.plantPlacements(services).flushRoom()}
            immersiveNames.forEach {assertTrue("$it was not created",File(services.directory,it).exists())}
            assertEquals("Real-room saves must be byte-identical after an immersive session",real,hashes(realNames))
            assertEquals(savedDecor,FileDecorRepository(File(services.directory,IMMERSIVE_DECOR)).load()!!.records)

            // ---- Re-entry: the stroke is restored by its plane ID, the items by their saved places.
            enterGarden(true)
            val again=RoomIvySession.current!!
            await("Saved stroke restored mature",90_000) {main {again.restoredCount()==1 && again.retainedStrokeIds()==listOf(first) && again.completeStems()==1}}
            await("Saved items restored") {main {scene().decorIds()}==savedDecor.map {it.id}.toSet()}
            assertEquals(lantern.transform,main {scene().get(lantern.id)!!.snapshotObject().transform})
            leaveGarden()
            assertEquals(real,hashes(realNames))

            // ---- Off again: the real-room garden shows nothing of the immersive one, and writes none of its files.
            val immersive=hashes(immersiveNames)
            setSwitch(false)
            enterGarden(false)
            SystemClock.sleep(3_000)
            main {
                assertTrue(RoomIvySession.current!!.retainedStrokeIds().isEmpty())
                assertTrue(scene().decorIds().isEmpty())
                assertTrue(RoomIvySession.current!!.savedStatus()!!.snapshot.strokes.isEmpty())
            }
            leaveGarden()
            assertEquals("The real-room garden must not touch the immersive saves",immersive,hashes(immersiveNames))
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * v1.1 switching inside the Full Space: the menu's switch button, the Magic Door's "Enter" and the house door's
     * "Back to room". Each closes the garden and opens the other one; both gardens keep their own saves. Also the
     * two new floor items (Magic Door, Meadow). Emulator: the taps are the host's own tap entry points.
     */
    @Test fun theGardensSwitchThroughTheMenuTheMagicDoorAndTheHouseDoorAndTheNewItemsAreFloorItems() {
        earnEverything()
        start()
        try {
            enterGarden(false)
            fun records()=services.decor.state.value.snapshot.records
            assertTrue("A fresh room garden",records().isEmpty())
            // ---- The Magic Door is in the Inventory; the "Meadow" item of the last test build is not.
            openInventory()
            await("Magic Door slot") {nodes().any {described(it,"Inventory slot: Magic Door")}}
            assertFalse("The Meadow item is gone",nodes().any {described(it,"Inventory slot: Meadow")})
            select("Magic Door")
            await("The Magic Door was not placed: ${d.mode}") {d.mode==DecorMode.Idle && records().count {it.type==DecorType.MagicDoor}==1}
            val door=records().first {it.type==DecorType.MagicDoor}
            val doorBox=main {scene().footprint(door.id)}!!
            log("door at=${door.transform.position} footprint=$doorBox model=${com.ivory.magicgardenspatial.content.MagicDoor.asset!=null}")
            assertEquals("about 1.4 m tall",1.4f,doorBox.max.y-doorBox.min.y,0.02f)
            assertEquals("its floor is 1 m under its root, as for the first 2 m door (the box is measured from the root)",-1.0f,doorBox.min.y,0.02f)
            // It turns all the way round with the usual steps, saved at each quarter, and ends where it began.
            fun doorYaw()=Math.toDegrees(com.ivory.magicgardenspatial.domain.model.PlantYaw.yaw(records().first {it.id==door.id}.transform.rotation).toDouble())
            val yaw0=doorYaw()
            for(quarter in 1..4) {
                repeat(9) {main {d.turnTap!!.invoke(door.id,1)};SystemClock.sleep(com.ivory.magicgardenspatial.content.RotateBar.TAP_DEBOUNCE_MS+60)}
                val want=yaw0+90.0*quarter
                await("The door's turn was not saved at quarter $quarter: ${doorYaw()} want $want") {val e=((doorYaw()-want)%360+540)%360-180;kotlin.math.abs(e)<1.0}
            }
            assertEquals(door.transform.position,records().first {it.id==door.id}.transform.position)
            log("door turned 360 in 36 steps yaw=${doorYaw()}")
            // ---- The Magic Meadow (restored): grass on the floor round the Magic Tree, grown in by itself.
            val md=com.ivory.magicgardenspatial.content.MagicMeadowDiagnostics
            fun treeBase()=main {scene().magicTree()!!.let {t -> (t.anchors["Tree_Base_Center"] ?: t.root).convertPositionTo(com.pico.spatial.core.math.Vector3.ZERO,t.root.getParent())}}
            await("The Magic Meadow did not grow round the tree in the room garden: radius=${md.radius} growing=${md.growing} failures=${md.failures.get()}",90_000) {md.radius>0f && !md.growing && md.centre!=null}
            val roomRadius=md.radius;val roomGrows=md.grows.get()
            treeBase().let {b -> assertEquals(b.x,md.centre!!.x,0.02f);assertEquals(b.z,md.centre!!.z,0.02f)}
            assertTrue("between its smallest and largest size: $roomRadius",roomRadius in com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowTuning.RADIUS_MIN_M..com.ivory.magicgardenspatial.ui.roomgarden.MagicMeadowTuning.RADIUS_MAX_M)
            assertTrue(md.inputFree);assertTrue("it grew in (animation started)",roomGrows>=1)
            log("room meadow radius=$roomRadius centre=${md.centre} grows=$roomGrows rings=${md.rings}")
            // One of each: the slots have nothing left to place.
            select("Magic Door");SystemClock.sleep(1_500)
            assertEquals("Only one Magic Door",1,records().count {it.type==DecorType.MagicDoor})
            assertEquals("No Meadow item",0,records().count {it.type==DecorType.Meadow})
            click("Close")
            await("Inventory closed") {!d.inventoryOpen}

            // ---- A tap on the Magic Door: "Enter" beside "Take back", in front of the door at hand height.
            main {d.tapItem!!.invoke(door.id)}
            await("The door's buttons") {(d.mode as? DecorMode.Selected)?.id==door.id && nodes().any {described(it,InventoryCopy.DOOR_ENTER_DESCRIPTION)} && shown("Enter") && shown("Take back")}
            val hud=d.hudAt!!
            // Round 7: just above the door's top (1.4 m door, root 1 m above the floor), over its middle.
            assertEquals("just above the door's top",door.transform.position.y+0.4f+com.ivory.magicgardenspatial.ui.inventory.DoorHud.ABOVE_TOP_M,hud.y,0.01f)
            assertEquals(door.transform.position.x,hud.x,0.01f);assertEquals(door.transform.position.z,hud.z,0.01f)
            val roomFiles=listOf(FileDecorRepository.NAME,FileRoomGardenLayoutRepository.FileName)
            val created=g.created.get()
            var before=RoomGardenScene.current
            // The door's light (supplied model): one light with a swirl behind the window, no input on it; "Enter"
            // lets it pour out before the portal.
            val light=com.ivory.magicgardenspatial.content.MagicDoorLightDiagnostics
            val lit=com.ivory.magicgardenspatial.content.MagicDoor.asset!=null
            if(lit) {
                await("The Magic Door has no light: live=${light.live} swirls=${light.swirls} failures=${light.failures.get()}") {light.live==1 && light.swirls==(if(com.ivory.magicgardenspatial.content.MagicDoorLightPlan.WINDOW_DISC) 1 else 0)}
                assertTrue(light.inputFree);assertEquals(0,light.failures.get())
            }
            val pours=light.pours.get()
            clickNode("Enter") {described(it,InventoryCopy.DOOR_ENTER_DESCRIPTION)}
            arrived(true,before)
            if(lit) { assertEquals(pours+1,light.pours.get());assertEquals(door.id,light.lastPourKey) }
            log("door light lit=$lit sky=${light.lastSky} attached=${light.attached.get()} closed=${light.closed.get()}")
            // In the immersive garden only the house door has a light (no swirl: its window is painted).
            if(lit) await("House door light: live=${light.live} swirls=${light.swirls}") {light.live==1 && light.swirls==0}
            // The Magic Tree stands at its default spot, 2.2 times its room size, and the Magic Meadow grows round it.
            val fixed=ImmersiveGardenLayout
            val treeAt=main {scene().magicTree()!!.snapshotObject().transform}
            assertEquals(fixed.MAGIC_TREE_X,treeAt.position.x,1e-3f);assertEquals(fixed.MAGIC_TREE_Z,treeAt.position.z,1e-3f);assertEquals(fixed.MAGIC_TREE_SCALE*com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullHeight/2,treeAt.position.y,1e-3f)
            assertEquals(fixed.MAGIC_TREE_SCALE,treeAt.scale.x,1e-4f);assertEquals(fixed.MAGIC_TREE_SCALE,treeAt.scale.y,1e-4f)
            await("The Magic Meadow did not grow round the fixed tree: radius=${md.radius} centre=${md.centre} failures=${md.failures.get()}",90_000) {
                md.radius>0f && !md.growing && md.centre?.let {kotlin.math.abs(it.x-fixed.MAGIC_TREE_X)<0.12f && kotlin.math.abs(it.z-fixed.MAGIC_TREE_Z)<0.12f && kotlin.math.abs(it.y)<0.02f}==true}
            assertEquals("the same size in both gardens",roomRadius,md.radius,1e-4f)
            log("immersive tree=$treeAt meadow radius=${md.radius} centre=${md.centre}")
            // Evening round: the default spot is only the default. The player turns and drags the tree; the pose is
            // saved in the Immersive Garden's own Magic Tree file at the same size and is what the next entry shows.
            val treeId=com.ivory.magicgardenspatial.domain.model.MagicTreeModel.FullId
            val magic=app.plantPlacements(services).fullMagic(true)
            main {d.turnTap!!.invoke(treeId,2)}
            await("The turn of the Magic Tree was not saved: ${magic.state.value.transform}") {magic.state.value.transform?.rotation.let {it!=null && it!=treeAt.rotation}}
            main {
                val drag=checkNotNull(d.drag);val root=scene().magicTree()!!.root
                assertTrue("the tree can be picked up",run {drag.start(root);drag.activeId==treeId})
                drag.drag(com.pico.spatial.ui.geometry.Offset3D(120f,0f,0f),root)
                drag.release("IMMERSIVE_TREE_TEST_RELEASE")
            }
            await("The drag of the Magic Tree was not saved: ${magic.state.value.transform}") {magic.state.value.transform?.position?.let {kotlin.math.hypot(it.x-fixed.MAGIC_TREE_X,it.z-fixed.MAGIC_TREE_Z)>0.02f}==true}
            val movedTree=magic.state.value.transform!!
            assertEquals("still 2.2 times",fixed.MAGIC_TREE_SCALE,movedTree.scale.x,1e-4f);assertEquals("still on the ground",treeAt.position.y,movedTree.position.y,0.02f)
            assertEquals("the next entry shows the player's pose",movedTree,fixed.magicTree(movedTree,com.ivory.magicgardenspatial.domain.model.MagicTreeModel.fullInitial))
            log("immersive tree moved=$movedTree")
            assertEquals(created+1,g.created.get())
            assertEquals("band",g.sky);assertEquals("The sky was decoded before the garden opened",0L,g.skyWaitMs)
            val roomSaved=hashes(roomFiles)
            // ---- The Immersive Garden has no Magic Door item: its house door is the way back.
            assertTrue(services.immersiveDecor.state.value.snapshot.records.none {it.type==DecorType.MagicDoor})
            openInventory()
            assertFalse("No Magic Door in the Immersive Garden's Inventory",nodes().any {described(it,"Inventory slot: Magic Door")})
            click("Close");await("Inventory closed") {!d.inventoryOpen}
            await("The house door takes a ray") {g.doorTarget}
            assertFalse(d.doorPrompt);assertFalse(shown("Back to room"))
            main {d.tapDoor!!.invoke()}
            await("Back to room was not offered") {d.doorPrompt && shown("Back to room") && nodes().any {described(it,InventoryCopy.DOOR_BACK_DESCRIPTION)}}
            assertFalse("Only one button at the house door",shown("Take back"))
            d.hudAt!!.let {assertEquals(ImmersiveGardenLayout.DOOR_X,it.x,0.01f);assertTrue("in front of the house wall",it.z<ImmersiveGardenLayout.HOUSE_Z)}
            main {d.tapDoor!!.invoke()}
            await("A second tap hides it") {!d.doorPrompt && !shown("Back to room")}
            main {d.tapDoor!!.invoke()}
            await("Back to room again") {d.doorPrompt && nodes().any {described(it,InventoryCopy.DOOR_BACK_DESCRIPTION)}}
            before=RoomGardenScene.current
            val poursBack=light.pours.get()
            clickNode("Back to room") {described(it,InventoryCopy.DOOR_BACK_DESCRIPTION)}
            arrived(false,before)
            if(lit) { assertEquals(poursBack+1,light.pours.get());assertEquals(com.ivory.magicgardenspatial.content.roomgarden.HOUSE_DOOR_LIGHT,light.lastPourKey) }
            assertEquals(0,light.failures.get());assertTrue(light.inputFree)
            await("Immersive session closed") {g.live.get()==0}
            // ---- The room garden is as it was left: its door and meadow where they stood.
            await("Room items restored") {main {scene().decorIds()}==setOf(door.id)}
            // (The saved pose after the full turn above: the same place and facing, as it was saved.)
            assertEquals(records().first {it.id==door.id}.transform,main {scene().get(door.id)!!.snapshotObject().transform})
            assertEquals("The immersive visit did not change the room garden's saves",roomSaved,hashes(roomFiles))
            // The Magic Meadow is round the tree again, the size it was.
            await("The Magic Meadow did not come back in the room garden") {md.radius==roomRadius && !md.growing}

            // ---- The menu's switch button, both ways.
            before=RoomGardenScene.current
            clickNode("switch to immersive") {described(it,SystemMenuCopy.SWITCH_DESCRIPTION)}
            arrived(true,before)
            // The same decoded pictures serve every entry (they are not closed with the garden that showed them first).
            assertEquals("band",g.sky);assertEquals(2,g.skyBands);assertEquals(0L,g.skyWaitMs);assertEquals(1,ImmersiveSky.loads)
            before=RoomGardenScene.current
            clickNode("switch to room") {described(it,SystemMenuCopy.SWITCH_DESCRIPTION)}
            arrived(false,before)
            await("Room items restored again") {main {scene().decorIds()}==setOf(door.id)}

            // ---- Take back works for the door as for any decoration; it can be placed again.
            main {d.tapItem!!.invoke(door.id)}
            await("The door's buttons") {(d.mode as? DecorMode.Selected)?.id==door.id && shown("Take back")}
            click("Take back")
            await("The door was not taken back") {d.mode==DecorMode.Idle && records().none {it.type==DecorType.MagicDoor} && main {scene().decorIds()}.isEmpty()}
            leaveGarden()
            await("The Workspace is back") {enabled("Enter Garden")}
            assertNull(ImmersiveGarden.switchTo);assertFalse(File(app.filesDir,"immersive-garden-v1.properties").exists())
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /** Not a check: keeps the Immersive Garden open for a while so a screenshot can be taken. Skipped unless a hold file is present. */
    /**
     * Headset P0 (2026-12-04): switching inside the Full Space, ten times each way, by the garden menu's button.
     * Every switch leaves to the Workspace (its window restored) and enters the other garden from there; after
     * each, exactly one garden scene is live, in the right mode, and nothing of the other is left.
     */
    @Test fun theGardensSwitchBothWaysTenTimesAndNothingIsLeftBehind() {
        earnEverything()
        start()
        try {
            enterGarden(false)
            val sw=com.ivory.magicgardenspatial.content.GardenSwitch
            val reopens=sw.reopens.get();val abandoned=sw.abandoned.get();val portals=sw.portals.get();val flashes=sw.flashes.get()
            val created=g.created.get()
            var immersive=false
            repeat(20) {round ->
                val before=RoomGardenScene.current
                val to=!immersive
                clickNode("switch $round") {described(it,SystemMenuCopy.SWITCH_DESCRIPTION)}
                arrived(to,before)
                immersive=to
                assertEquals("round $round: one scene",1,RoomGardenScene.liveRoots.get())
                assertEquals("round $round: mode",to,ImmersiveGarden.active)
                assertEquals("round $round: immersive sessions live",if(to) 1 else 0,g.live.get())
                assertEquals("round $round: every switch re-entered",reopens+round+1,sw.reopens.get())
                if(to) assertEquals("round $round: sky","band",g.sky)
                log("switch round=$round immersive=$to state=${state()}")
            }
            assertEquals(abandoned,sw.abandoned.get())
            assertEquals("a portal in the Shared Space at every switch",portals+20,sw.portals.get())
            assertEquals("nothing of the Workspace was shown during a switch",flashes,sw.flashes.get())
            assertFalse("the curtain is up",sw.curtainDown)
            assertEquals("ten immersive sessions",created+10,g.created.get())
            assertEquals(0,g.live.get())
            leaveGarden()
            await("Everything released: ${state()}") {RoomGardenScene.liveRoots.get()==0 && RoomPlaneSession.liveSubscriptions.get()==0 && g.live.get()==0}
            assertEquals(0,com.ivory.magicgardenspatial.content.MagicDoorLightDiagnostics.live)
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    @Test fun holdTheImmersiveGardenOpenForAScreenshot() {
        val seconds=File(context.cacheDir,"immersive-hold.txt").takeIf {it.exists()}?.readText()?.trim()?.toLongOrNull()
        org.junit.Assume.assumeTrue("No hold requested",seconds!=null)
        earnEverything()
        start()
        try {
            setSwitch(true)
            enterGarden(true)
            await("Painted lawn") {g.ground=="painted"}
            openInventory();select("Moonbell Lantern")
            await("lantern") {services.immersiveDecor.state.value.snapshot.records.isNotEmpty()}
            click("Close")
            // 2026-12-05: a small plant on the coffee table, to look at its shadow on the table top (this profile is a throw-away one).
            main {scene().objects().firstOrNull {it.type==SpatialObjectType.TOMATO_CLOCK}?.root?.transform()?.setPosition(
                com.pico.spatial.core.math.Vector3(ImmersiveGardenLayout.coffeeTable.x,ImmersiveGardenLayout.COFFEE_TOP_HEIGHT,ImmersiveGardenLayout.coffeeTable.z))}
            SystemClock.sleep(seconds!!*1000)
            leaveGarden()
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * Evening round, item 5: a plant's panel never meets the plant's model, whatever the plant's turn. Each plant
     * with a panel is turned through 360 degrees in the rotate bar's 10-degree steps, with its panel small and
     * opened, in both gardens; after every step the panel is clear of the turned model's box.
     */
    @Test fun noPanelMeetsItsPlantThroughAFullTurnInBothGardens() {
        earnEverything()
        start()
        // 1.1.0 last round: a panel's size in the garden, per garden. The Immersive Garden's tree is 2.2 times larger; its
        // panel must not be.
        val sizes=mutableMapOf<Triple<Boolean,SpatialObjectType,Boolean>,Float>()
        try {
            for(immersive in listOf(false,true)) {
                setSwitch(immersive)
                enterGarden(immersive)
                for(type in listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)) {
                    val id=checkNotNull(main {scene().plant(type)?.id}) {"no $type"}
                    for(opened in listOf(false,true)) {
                        if(opened) {main {d.tapPlant!!.invoke(type)};SystemClock.sleep(1_200)}
                        await("No panel of $type (opened=$opened immersive=$immersive)",30_000) {main {scene().panelClearance(type)}!=null}
                        sizes[Triple(immersive,type,opened)]=main {scene().shownPanel(type)!!.let {p -> (p.convertPositionTo(V(1f,0f,0f),null)-p.convertPositionTo(V(0f,0f,0f),null)).length()}}
                        if(type==SpatialObjectType.MAGIC_TREE) {
                            // A reading height: the panel's centre between waist and eye level above the tree's base, in both gardens.
                            val plant=main {scene().plant(type)!!};val box=main {(plant as com.ivory.magicgardenspatial.content.assets.MagicTreeInstance).bodyBounds()}
                            val base=main {plant.root.convertPositionTo(V(0f,box.min.y,0f),null).y};val centre=main {scene().shownPanel(type)!!.convertPositionTo(V(0f,0f,0f),null).y}
                            log("magic panel height immersive=$immersive opened=$opened aboveBase=${centre-base} size=${sizes[Triple(immersive,type,opened)]}")
                            assertTrue("The Magic Tree panel's centre is ${centre-base} m above the tree's base (immersive=$immersive opened=$opened)",centre-base in 0.55f..1.60f)
                        }
                        var worst=Float.MAX_VALUE
                        repeat(36) {step ->
                            main {d.turnTap!!.invoke(id,1)}
                            SystemClock.sleep(com.ivory.magicgardenspatial.content.RotateBar.TAP_DEBOUNCE_MS+90)
                            val clear=main {scene().panelClearance(type)}
                            assertTrue("$type immersive=$immersive opened=$opened step=${step+1} (x10 degrees): clearance=$clear",clear!=null && clear>=0.005f)
                            worst=minOf(worst,clear!!)
                        }
                        log("panel clear type=$type immersive=$immersive opened=$opened worstClearance=$worst")
                    }
                    // v1.1.0: no drag bar, no offset. The plant is moved: its panel goes with it and is clear of the
                    // model at every turn there too. (The host places a released plant and binds its panels again;
                    // the turn by no step is that second bind.)
                    assertNull("$type has a panel drag bar",main {scene().panelBar(type)})
                    assertTrue("$type has a panel offset",main {scene().panelOffset(type).zero})
                    val was=main {scene().plant(type)!!.snapshotObject()}
                    val panelWas=main {scene().shownPanel(type)!!.convertPositionTo(V(0f,0f,0f),null)}
                    val moved=was.copy(transform=was.transform.copy(position=was.transform.position.let {com.ivory.magicgardenspatial.domain.model.PotVector(it.x+0.25f,it.y,it.z+0.2f)}))
                    main {scene().place(moved);scene().turn(id,moved.transform.rotation,0)}
                    SystemClock.sleep(400)
                    val panelNow=main {scene().shownPanel(type)!!.convertPositionTo(V(0f,0f,0f),null)}
                    val went=kotlin.math.hypot(panelNow.x-panelWas.x,panelNow.z-panelWas.z)
                    assertTrue("$type panel did not go with its plant: $panelWas -> $panelNow",went>0.1f)
                    val tether=main {scene().panelTether(type)}
                    assertTrue("$type panel is $tether m from its moved plant",tether!=null && tether<=com.ivory.magicgardenspatial.domain.model.PanelTether.LIMIT_M+0.03f)
                    var worstMoved=Float.MAX_VALUE
                    repeat(36) {step ->
                        main {scene().turn(id,moved.transform.rotation,step+1)}
                        SystemClock.sleep(60)
                        val clear=main {scene().panelClearance(type)}
                        assertTrue("$type moved, immersive=$immersive step=${step+1} (x10 degrees): clearance=$clear",clear!=null && clear>=0.005f)
                        worstMoved=minOf(worstMoved,clear!!)
                    }
                    log("panel follows type=$type immersive=$immersive went=$went tether=$tether worstClearanceMoved=$worstMoved")
                    main {scene().place(was);scene().turn(id,was.transform.rotation,0)}
                    SystemClock.sleep(300)
                    main {d.tapPlant!!.invoke(type)};SystemClock.sleep(800)
                }
                leaveGarden()
            }
            // The same panel has the same size in both gardens.
            for(type in listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)) for(opened in listOf(false,true)) {
                val room=sizes.getValue(Triple(false,type,opened));val yard=sizes.getValue(Triple(true,type,opened))
                log("panel size type=$type opened=$opened room=$room immersive=$yard")
                assertEquals("$type panel (opened=$opened) is not the same size in the Immersive Garden",room,yard,room*0.002f)
            }
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    @Test fun tenEnterLeaveCyclesInEachModeLeaveNothingBehind() {
        start()
        try {
            for(immersive in listOf(true,false)) {
                setSwitch(immersive)
                val created=g.created.get();val closed=g.closed.get()
                repeat(10) {cycle ->
                    enterGarden(immersive)
                    if(immersive) await("Painted lawn in cycle $cycle") {g.ground=="painted"}
                    leaveGarden()
                    await("Leftovers after cycle $cycle immersive=$immersive: meadowRefs=${MeadowAssets.references}",30_000) {
                        RoomGardenScene.liveRoots.get()==0 && RoomGardenScene.livePlants.get()==0 && RoomIvySession.current==null &&
                            g.live.get()==0 && RoomPlaneSession.liveSubscriptions.get()==0 && MeadowAssets.references==0 && MeadowAssets.magicLive==0 && !g.targetsEnabled
                    }
                    log("cycle=$cycle immersive=$immersive roots=${RoomGardenScene.liveRoots.get()} plants=${RoomGardenScene.livePlants.get()} live=${g.live.get()}")
                }
                assertEquals("immersive sessions created",if(immersive) 10 else 0,g.created.get()-created)
                assertEquals("immersive sessions closed",if(immersive) 10 else 0,g.closed.get()-closed)
            }
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    // ================= Round 7 (2026-12-05) =================
    private fun r7(text:String)=android.util.Log.i("MagicGardenImmersive","R7_TEST $text")
    private fun heading(t:com.ivory.magicgardenspatial.domain.model.PotTransform)=com.ivory.magicgardenspatial.domain.surface.RoomFrame.heading(t.rotation)!!
    private fun poseOf(id:String)=main {scene().get(id)!!.snapshotObject().transform}
    private fun offset(x:Float,y:Float,z:Float)=com.pico.spatial.ui.geometry.Offset3D(x,y,z)
    private fun V(x:Float,y:Float,z:Float)=com.pico.spatial.core.math.Vector3(x,y,z)
    private fun mark(x:Float,y:Float,z:Float,yaw:Float)=com.ivory.magicgardenspatial.domain.surface.RoomFrame.Mark(x,y,z,yaw)

    /** Items 1, 4 and 5 in one garden: hang, tap the slot again, move onto another wall, turn then move, leave and come back, take back. */
    private fun lanternAndTurnsIn(immersive:Boolean) {
        enterGarden(immersive)
        fun records()=(if(immersive) services.immersiveDecor else services.decor).state.value.snapshot.records
        await("No wall in this garden",90_000) {d.walls!=null && main {d.walls!!.invoke()}.isNotEmpty()}
        val walls=main {d.walls!!.invoke()}
        openInventory()
        await("Lantern slot") {nodes().any {described(it,"Inventory slot: Moonbell Lantern")}}
        select("Moonbell Lantern")
        await("The lantern was not hung") {d.mode==DecorMode.Idle && records().count {it.type==DecorType.MoonbellLantern}==1 && scene().decorIds().size==records().size}
        val id=records().first {it.type==DecorType.MoonbellLantern}.id
        // Item 1, the headset crash: the slot is tapped while a wall item hangs (the taken places are read then).
        select("Moonbell Lantern");SystemClock.sleep(2_000)
        assertTrue("The garden closed after the second tap: ${state()}",context.getSelfSpaceState()==SpaceState.FULL_SPACE && RoomGardenScene.current!=null)
        await("The second tap left a mode behind") {d.mode==DecorMode.Idle}
        val lanterns=records().filter {it.type==DecorType.MoonbellLantern}
        assertTrue("one or two lanterns: ${lanterns.size}",lanterns.size in 1..2)
        if(lanterns.size==2) assertTrue("the second one hangs clear of the first",lanterns.map {it.transform.position}.let {(a,b) -> kotlin.math.abs(a.x-b.x)+kotlin.math.abs(a.y-b.y)+kotlin.math.abs(a.z-b.z)>0.2f})
        // A floor item too, for the turn.
        select("Mushroom Cluster")
        await("The mushroom was not placed") {d.mode==DecorMode.Idle && records().count {it.type==DecorType.MushroomCluster}==1 && scene().decorIds().size==records().size}
        val mushroom=records().first {it.type==DecorType.MushroomCluster}.id
        click("Close")

        // Item 5: grabbed, the lantern goes onto another wall, flush and facing out of it; the release is saved.
        val drag=checkNotNull(d.drag)
        assertTrue("The grab was refused",main {d.grabWall!!.invoke(id)})
        val from=main {scene().wallDragFace()}!!
        var to=from
        if(walls.size>=2) {
            search@ for(step in listOf(offset(150f,0f,0f),offset(-150f,0f,0f),offset(0f,0f,150f),offset(0f,0f,-150f))) for(n in 1..120) {
                to=main {drag.drag(step,scene().get(id)!!.root);scene().wallDragFace()}!!
                if(to!=from) { for(k in 1..4) main {drag.drag(step,scene().get(id)!!.root)};to=main {scene().wallDragFace()}!!;break@search }
            }
            assertNotEquals("The lantern reached no other wall (walls=${walls.map {it.id}})",from,to)
        }
        val held=poseOf(id)
        main {drag.release("R7_WALL_RELEASE")}
        val face=walls.first {it.id==to}
        await("The move was not saved on wall $to") {records().first {it.id==id}.transform.position.let {p -> WallMount.seat(walls,SurfacePoint(p.x,p.y,p.z))?.id==to}}
        val hung=poseOf(id)
        val at=SurfacePoint(hung.position.x,hung.position.y,hung.position.z)
        assertEquals("flush on $to",WallMount.LIFT_M,WallMount.distance(face,at),2e-3f)
        assertEquals("upright",0f,WallMount.tilt(hung.rotation),1e-4f)
        assertEquals("faces out of its wall",kotlin.math.atan2(face.normal.x,face.normal.z),heading(hung),2e-3f)
        assertEquals("in the hand it already faced out of that wall",heading(hung),heading(held),2e-3f)
        r7("immersive=$immersive lantern walls=${walls.size} from=$from to=$to at=$at lanterns=${lanterns.size}")

        // Item 4: turned, then moved (released as the pointer releases, with the snap to a surface): the turn stays.
        val clock=main {scene().plant(SpatialObjectType.TOMATO_CLOCK)!!.id}
        val turns=mutableMapOf<String,Float>()
        for(target in listOf(mushroom,clock)) {
            val before=poseOf(target)
            main {d.turnTap!!.invoke(target,3)};SystemClock.sleep(1_500)
            val turned=poseOf(target)
            assertEquals("turned by 30 degrees",30.0,Math.toDegrees(kotlin.math.abs(com.ivory.magicgardenspatial.domain.surface.RoomFrame.wrap(heading(turned)-heading(before))).toDouble()),0.5)
            main {val root=scene().get(target)!!.root;drag.start(root);assertEquals(target,drag.activeId);drag.drag(offset(90f,0f,0f),root);drag.drag(offset(0f,0f,60f),root);d.releaseSnapped!!.invoke()}
            SystemClock.sleep(1_200)
            val moved=poseOf(target)
            assertTrue("It did not move: ${turned.position} -> ${moved.position}",moved.position!=turned.position)
            assertEquals("The turn was lost by the move",heading(turned),heading(moved),1e-3f)
            turns[target]=heading(moved)
            r7("immersive=$immersive turned-then-moved id=$target yawDeg=${Math.toDegrees(heading(moved).toDouble())} position=${moved.position}")
        }
        await("The mushroom's turn was not saved") {kotlin.math.abs(heading(records().first {it.id==mushroom}.transform)-turns.getValue(mushroom))<1e-3f}
        // Leave and come back: the lantern on its new wall, the turns as they were.
        leaveGarden()
        enterGarden(immersive)
        await("Saved items restored") {main {scene().decorIds()}==records().map {it.id}.toSet()}
        // (The real-room garden's walls are found again one by one after the garden opens.)
        await("The lantern is not on wall $to after re-entry: ${poseOf(id).position}",90_000) {poseOf(id).position.let {p -> WallMount.seat(main {d.walls!!.invoke()},SurfacePoint(p.x,p.y,p.z))?.id}==to}
        assertEquals("exactly where it was left",hung.position,poseOf(id).position)
        for((target,yaw) in turns) assertEquals("turn of $target after re-entry",yaw,heading(poseOf(target)),1e-3f)
        // Taken back.
        main {d.tapItem!!.invoke(id)}
        await("Take back button") {(d.mode as? DecorMode.Selected)?.id==id && enabled("Take back")}
        click("Take back")
        await("Take back did not return the lantern") {d.mode==DecorMode.Idle && records().none {it.id==id} && main {id !in scene().decorIds()}}
        leaveGarden()
    }

    @Test fun round7ALanternIsHungMovedOntoAnotherWallAndTakenBackAndATurnSurvivesAMoveInBothGardens() {
        earnEverything()
        start()
        try {
            lanternAndTurnsIn(true)
            lanternAndTurnsIn(false)
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * Item 2. The emulator has no world anchors and its Stage never moves, so "the room's anchor" is given by the
     * test (RoomFrameAnchor.testAnchor): where the same anchor is seen in each session. A session in which it is
     * seen turned by 180 degrees and moved is what the headset does when the player looks behind them and switches
     * garden: the Stage's origin is put at the head, facing where they look. SIMULATED: this proves the app's own
     * arithmetic and its save/load path, not the headset's anchors.
     */
    @Test fun round7TheRoomGardenKeepsItsPlacesWhenTheStageIsTurnedAndMoved() {
        val Frame=com.ivory.magicgardenspatial.domain.surface.RoomFrame
        val Anchor=com.ivory.magicgardenspatial.content.roomgarden.RoomFrameAnchor
        earnEverything()
        var mark:com.ivory.magicgardenspatial.domain.surface.RoomFrame.Mark?=mark(0.4f,0f,-0.6f,0.3f)
        Anchor.testAnchor={mark}
        start()
        try {
            val file=File(services.directory,com.ivory.magicgardenspatial.data.repository.RoomFrameStore.NAME)
            assertFalse(file.exists())
            fun records()=services.decor.state.value.snapshot.records
            fun poses()=main {scene().objects().associate {it.id to it.snapshotObject().transform}}
            fun relative(anchor:com.ivory.magicgardenspatial.domain.surface.RoomFrame.Mark,t:com.ivory.magicgardenspatial.domain.model.PotTransform):List<Float> {
                val dx=t.position.x-anchor.x;val dz=t.position.z-anchor.z;val c=kotlin.math.cos(anchor.yaw);val s=kotlin.math.sin(anchor.yaw)
                return listOf(dx*c-dz*s,t.position.y-anchor.y,dx*s+dz*c,Frame.wrap(heading(t)-anchor.yaw))
            }
            fun same(what:String,a:com.ivory.magicgardenspatial.domain.surface.RoomFrame.Mark,before:Map<String,com.ivory.magicgardenspatial.domain.model.PotTransform>,
                     b:com.ivory.magicgardenspatial.domain.surface.RoomFrame.Mark,after:Map<String,com.ivory.magicgardenspatial.domain.model.PotTransform>) {
                assertEquals("$what: the same things",before.keys,after.keys)
                for((id,t) in before) {
                    val x=relative(a,t);val y=relative(b,after.getValue(id))
                    for(i in 0..2) assertEquals("$what: $id place in the room [$i] ${t.position} -> ${after.getValue(id).position}",x[i],y[i],1e-3f)
                    assertEquals("$what: $id turn in the room",0f,Frame.wrap(x[3]-y[3]),2e-3f)
                }
            }
            // ---- First visit: the reference is made; this Stage is the room.
            enterGarden(false)
            await("The room's reference") {d.roomFrame?.invoke()?.first=="Created"}
            assertTrue(d.roomFrame!!.invoke()!!.second.identity)
            await("The reference file") {file.exists()}
            val first=mark!!
            assertEquals(first,com.ivory.magicgardenspatial.data.repository.RoomFrameStore(file).load()!!.mark)
            openInventory()
            select("Mushroom Cluster")
            await("The mushroom was not placed") {d.mode==DecorMode.Idle && records().size==1 && scene().decorIds().size==1}
            click("Close")
            val mushroom=records().single().id
            val drag=checkNotNull(d.drag)
            val clock=main {scene().plant(SpatialObjectType.TOMATO_CLOCK)!!.id}
            val tree=main {scene().plant(SpatialObjectType.MAGIC_TREE)!!.id}
            for((target,steps) in listOf(mushroom to 2,clock to -4,tree to 5)) {
                main {d.turnTap!!.invoke(target,steps)};SystemClock.sleep(1_200)
                main {val root=scene().get(target)!!.root;drag.start(root);drag.drag(offset(70f,0f,-40f),root);d.releaseSnapped!!.invoke()}
                SystemClock.sleep(800)
            }
            val placed=poses()
            assertTrue(placed.size>=4)
            leaveGarden()
            runBlocking {app.plantPlacements(services).flushRoom()}
            val saved=hashes(realNames)

            // ---- "I looked behind me": the Stage is turned by 180 degrees and moved. Entered from the Workspace.
            val second=mark(-1.1f,0f,0.9f,Frame.wrap(first.yaw+Math.PI.toFloat()))
            mark=second
            enterGarden(false)
            await("The room's reference was not found") {d.roomFrame?.invoke()?.first=="Loaded"}
            await("Saved items restored") {main {scene().decorIds()}==setOf(mushroom)}
            SystemClock.sleep(1_500)
            val turned=poses()
            same("turned by 180 degrees",first,placed,second,turned)
            assertTrue("The Stage's numbers really differ",kotlin.math.abs(turned.getValue(clock).position.x-placed.getValue(clock).position.x)+kotlin.math.abs(turned.getValue(clock).position.z-placed.getValue(clock).position.z)>0.5f)
            runBlocking {app.plantPlacements(services).flushRoom()}
            assertEquals("Looking at the garden saves nothing",saved,hashes(realNames))
            // Moved in this session: what is saved is its place in the room.
            await("The mushroom could not be grabbed in the second visit",60_000) {main {d.drag!!.start(scene().get(mushroom)!!.root);d.drag!!.activeId==mushroom}}
            // (Each visit has its own drag handler.)
            main {val root=scene().get(mushroom)!!.root;d.drag!!.drag(offset(-80f,0f,30f),root);d.releaseSnapped!!.invoke()}
            SystemClock.sleep(1_000)
            val moved=poses()
            assertTrue("It did not move: ${turned.getValue(mushroom).position}",moved.getValue(mushroom).position!=turned.getValue(mushroom).position)
            await("The move was saved in the room's coordinates") {
                val room=d.roomFrame!!.invoke()!!.second.toRoom(moved.getValue(mushroom));val r=records().single().transform
                kotlin.math.abs(r.position.x-room.position.x)+kotlin.math.abs(r.position.y-room.position.y)+kotlin.math.abs(r.position.z-room.position.z)<1e-3f}

            // ---- To the Immersive Garden and back, facing yet another way: the room garden is where it was.
            var before=RoomGardenScene.current
            main {d.switchGarden!!.invoke()}
            arrived(true,before)
            assertNull("The Immersive Garden has no room reference",d.roomFrame?.invoke())
            val third=mark(0.7f,0f,1.6f,Frame.wrap(first.yaw-1.9f))
            mark=third
            before=RoomGardenScene.current
            main {d.switchGarden!!.invoke()}
            arrived(false,before)
            await("The room's reference was not found after the Immersive Garden") {d.roomFrame?.invoke()?.first=="Loaded"}
            await("Saved items restored") {main {scene().decorIds()}==setOf(mushroom)}
            SystemClock.sleep(1_500)
            same("back from the Immersive Garden",second,moved,third,poses())
            leaveGarden()

            // ---- Another room (the anchor is not found): shown as before this round, relative to the player; nothing is rewritten.
            runBlocking {app.plantPlacements(services).flushRoom()}
            val kept=hashes(realNames)+("frame" to sha(file))
            mark=null
            enterGarden(false)
            await("Unresolved") {d.roomFrame?.invoke()?.first=="Unresolved"}
            assertTrue(d.roomFrame!!.invoke()!!.second.identity)
            await("Saved items restored") {main {scene().decorIds()}==setOf(mushroom)}
            leaveGarden()
            runBlocking {app.plantPlacements(services).flushRoom()}
            assertEquals("A room that is not recognised changes no save",kept,hashes(realNames)+("frame" to sha(file)))
            // ---- The first room again: everything is where it was left there.
            mark=second
            enterGarden(false)
            await("Loaded again") {d.roomFrame?.invoke()?.first=="Loaded"}
            await("Saved items restored") {main {scene().decorIds()}==setOf(mushroom)}
            SystemClock.sleep(1_500)
            same("the first room again",second,moved,second,poses())
            r7("room places kept: objects=${placed.size} first=$first second=$second third=$third")
            leaveGarden()
        } finally {
            Anchor.testAnchor=null
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /** Items 7 and 8. The emulator has no controller and its head does not move: the click and the view are given by the test. */
    @Test fun round7TheThumbstickBringsTheMenuAndTheOpenTrayAndMenuFollowTheView() {
        val Head=com.ivory.magicgardenspatial.content.roomgarden.FullHead
        val Follow=com.ivory.magicgardenspatial.domain.model.ViewFollow
        earnEverything()
        start()
        try {
            for(immersive in listOf(true,false)) {
                // Entering while looking to the right: the star button starts in front of the player, not at its old default.
                Head.testView=V(0f,1.5f,0f) to V(1f,0f,0f)
                enterGarden(immersive)
                fun view()=main {Head.viewIn(scene().sessionRoot())}!!
                fun menu()=main {d.menuPlace!!.invoke()}!!
                fun near(a:com.ivory.magicgardenspatial.domain.model.PotVector,b:com.ivory.magicgardenspatial.domain.model.PotVector,eps:Float=0.03f)=kotlin.math.abs(a.x-b.x)<eps && kotlin.math.abs(a.y-b.y)<eps && kotlin.math.abs(a.z-b.z)<eps
                // 1.1.0 (2026-12-06), rewritten for the new rule: a home place below the view; a panel moves only after a
                // turn of more than 60 degrees that lasts 0.5 s; a dragged panel stays until such a turn.
                fun home(o:com.ivory.magicgardenspatial.domain.model.ViewFollow.Offset)=Follow.place(view().first,view().second,o)
                fun looking(deg:Double,from:Double,up:Float=0f):com.pico.spatial.core.math.Vector3 {val a=Math.toRadians(from+deg);return V(kotlin.math.sin(a).toFloat(),up,-kotlin.math.cos(a).toFloat())}
                await("The star button did not start at its home below the view: ${d.menuPlace?.invoke()} want=${home(Follow.MENU_HOME)}") {near(home(Follow.MENU_HOME),menu(),0.04f)}
                r7("immersive=$immersive entry menu=${menu()} view=${view()}")
                await("The menu did not come to rest after entry: ${d.menuPlace?.invoke()}") {!d.following}
                SystemClock.sleep(300)
                val restAt=menu()
                // Looking around (up to 45 degrees to either side, up and down): the open menu does not move.
                for((turn,up) in listOf(45.0 to 0f,-45.0 to 0.4f,30.0 to -0.6f,0.0 to 0f)) {
                    Head.testView=V(0f,1.5f,0f) to looking(turn,90.0,up)
                    SystemClock.sleep(1_100)
                    assertEquals("The menu moved while the player looked around (turn=$turn up=$up)",restAt,menu());assertFalse(d.following)
                }
                // A real turn (90 degrees): after the hold time it glides to its home below the new view centre.
                Head.testView=V(0f,1.5f,0f) to V(0f,0f,1f)
                val asked=SystemClock.uptimeMillis()
                SystemClock.sleep(250)
                // The hold time runs from the first frame that sees the new view. While the garden still loads, the main
                // thread can hold this read back for longer; then the read says nothing about it.
                val early=menu();val readAfter=SystemClock.uptimeMillis()-asked
                if(readAfter<Follow.HOLD_MS) assertTrue("It must not move at once: rest=$restAt now=$early after=${readAfter}ms following=${d.following}",near(restAt,early))
                else r7("immersive=$immersive the early read came after $readAfter ms (main thread busy): the no-move check is skipped")
                await("The open menu did not go home after the turn: ${d.menuPlace?.invoke()} want=${home(Follow.MENU_HOME)}",10_000) {near(home(Follow.MENU_HOME),menu()) && !d.following}
                r7("immersive=$immersive menu followed in ${SystemClock.uptimeMillis()-asked} ms to ${menu()}")
                val rest=menu();SystemClock.sleep(600);assertEquals("no jitter at rest",rest,menu())
                // The thumbstick: wherever the player looks now, the button comes to its home below their view.
                Head.testView=V(0.3f,1.5f,0.2f) to V(-1f,0f,0f)
                val calls=d.summons
                com.ivory.magicgardenspatial.content.roomgarden.SummonShortcut.testPress=true
                await("The thumbstick did nothing") {d.summons==calls+1}
                await("The star button did not come to its home: ${d.menuPlace?.invoke()} want=${home(Follow.MENU_HOME)}") {near(home(Follow.MENU_HOME),menu(),0.04f)}
                assertTrue("at a height the player reaches",menu().y in 0.9f..1.7f)
                // The Inventory tray opens at its home: below the view centre, like a tray at chest height.
                openInventory()
                val panel=d.panel!!
                await("Tray place") {main {panel.currentPlace()}!=null}
                SystemClock.sleep(700)
                val opened=main {panel.currentPlace()}!!
                assertTrue("The tray did not open at its home: $opened want=${home(Follow.HOME)}",near(home(Follow.HOME),opened,0.04f))
                assertTrue("below eye level: $opened",opened.y<1.5f-0.25f)
                // Dragged up and to the side (the old limits would have pulled it back): it stays exactly there...
                main {panel.dragBy(V(0f,0.40f,0.30f))}
                SystemClock.sleep(300)
                val tray=main {panel.currentPlace()}!!
                assertTrue("the drag moved it: $opened -> $tray",tray.y>opened.y+0.3f)
                SystemClock.sleep(1_500)
                assertEquals("A dragged tray must stay where it was put",tray,main {panel.currentPlace()}!!);assertFalse(d.following)
                // ...also while the player looks around...
                Head.testView=V(0.3f,1.5f,0.2f) to looking(-25.0,-90.0,0.3f)
                SystemClock.sleep(1_200)
                assertEquals("The dragged tray moved while the player looked around",tray,main {panel.currentPlace()}!!)
                // ...until the next real change of facing: then it returns to its home below the new view.
                Head.testView=V(0.3f,1.5f,0.2f) to V(0f,0f,-1f)
                await("The dragged tray did not return home after the turn: ${main {panel.currentPlace()}} want=${home(Follow.HOME)}",10_000) {near(home(Follow.HOME),main {panel.currentPlace()}!!) && !d.following}
                assertTrue("The tray is shown and turned to the player",main {panel.shown})
                val still=main {panel.currentPlace()}!!;SystemClock.sleep(600);assertEquals("no jitter at rest",still,main {panel.currentPlace()}!!)
                r7("immersive=$immersive tray opened=$opened dragged=$tray home=$still summons=${d.summons}")
                click("Close")
                Head.testView=null
                leaveGarden()
            }
        } finally {
            Head.testView=null
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    private fun r8(text:String)=android.util.Log.i("MagicGardenImmersive","R8_TEST $text")

    /** Round 8, items 2 to 5, in both gardens. The emulator's head does not move: the view is given by the test. */
    @Test fun round8PanelsStayNearTheirPlantAndFollowingPanelsStayInView() {
        val Head=com.ivory.magicgardenspatial.content.roomgarden.FullHead
        val Follow=com.ivory.magicgardenspatial.domain.model.ViewFollow
        val Tether=com.ivory.magicgardenspatial.domain.model.PanelTether
        fun offset(x:Float,y:Float,z:Float)=com.ivory.magicgardenspatial.domain.model.PanelOffset(x,y,z)
        earnEverything()
        start()
        try {
            for(immersive in listOf(true,false)) {
                Head.testView=V(0f,1.5f,0f) to V(0f,0f,-1f)
                // v1.1.0: a saved offset of an earlier version is ignored (not applied, not rewritten).
                val far=offset(1.5f,1.2f,0f)
                app.panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,com.ivory.magicgardenspatial.domain.model.PanelKey.Magic,far)
                enterGarden(immersive)
                val scene=scene()
                fun view()=main {Head.viewIn(scene.sessionRoot())}!!
                val types=listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK).filter {main {scene.plant(it)}!=null}
                assertTrue("plants $types",SpatialObjectType.MAGIC_TREE in types && types.size>=2)
                for(type in types) {
                    if(main {scene.shownPanel(type)}==null) main {d.tapPlant!!.invoke(type)}
                    await("The $type panel did not open") {main {scene.shownPanel(type)}!=null && main {scene.panelTether(type)}!=null}
                    // v1.1.0: a plant panel is not movable. The saved offset is ignored and stays in the file; a drag
                    // report moves nothing. (The round 8 checks of a restored and a dragged panel are removed with the bar.)
                    // Measured from its plant: the plant itself may still be set on a surface while this runs.
                    val at=main {scene.shownPanel(type)!!.let {it.convertPositionTo(V(0f,0f,0f),it.getParent())}}
                    assertTrue("$type is ${main {scene.panelTether(type)}} m from its plant",main {scene.panelTether(type)}!!<=Tether.LIMIT_M+0.03f)
                    assertTrue("$type has an offset",main {scene.panelOffset(type).zero})
                    main {repeat(6) {scene.dragPanel(type,V(0.2f,0.1f,0f))};scene.panelDragEnded(type)}
                    SystemClock.sleep(300)
                    val after=main {scene.shownPanel(type)!!.let {it.convertPositionTo(V(0f,0f,0f),it.getParent())}}
                    assertTrue("$type moved by a drag report: $at -> $after",kotlin.math.abs(after.x-at.x)<0.001f && kotlin.math.abs(after.y-at.y)<0.001f && kotlin.math.abs(after.z-at.z)<0.001f)
                    r8("immersive=$immersive $type fixed tether=${main {scene.panelTether(type)}}")
                }
                assertEquals("The saved offset of an earlier version was changed",far,app.panelLayout.state.value[com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,com.ivory.magicgardenspatial.domain.model.PanelKey.Magic])
                // 1.1.0 (2026-12-06), rewritten: the old checks pulled a dragged panel back into a visible range. Now the
                // menu and the tray rest at their home below the view, a drag is free, and nothing follows while an Ivy
                // tool is active.
                fun near(a:com.ivory.magicgardenspatial.domain.model.PotVector,b:com.ivory.magicgardenspatial.domain.model.PotVector,eps:Float=0.03f)=kotlin.math.abs(a.x-b.x)<eps && kotlin.math.abs(a.y-b.y)<eps && kotlin.math.abs(a.z-b.z)<eps
                fun home(o:com.ivory.magicgardenspatial.domain.model.ViewFollow.Offset)=Follow.place(view().first,view().second,o)
                fun menu()=main {d.menuPlace!!.invoke()}!!
                await("The menu did not come to rest at its home: ${d.menuPlace?.invoke()} want=${home(Follow.MENU_HOME)}",15_000) {!d.following && near(home(Follow.MENU_HOME),menu(),0.04f)}
                openInventory()
                val tray=d.panel!!
                await("Tray place") {main {tray.currentPlace()}!=null}
                SystemClock.sleep(700)
                val opened=main {tray.currentPlace()}!!
                assertTrue("the tray opens at its home below the view: $opened want=${home(Follow.HOME)}",near(home(Follow.HOME),opened,0.04f))
                // Far to the side and up: outside the old limits. It is not pulled back.
                main {tray.dragBy(V(0.6f,0.9f,0f))}
                SystemClock.sleep(300)
                val dragged=main {tray.currentPlace()}!!
                assertTrue("the drag moved it: $opened -> $dragged",dragged.x>opened.x+0.5f && dragged.y>opened.y+0.8f)
                SystemClock.sleep(1_500)
                assertEquals("A dragged tray must stay where it was put",dragged,main {tray.currentPlace()}!!);assertFalse(d.following)
                r8("immersive=$immersive tray opened=$opened dragged=$dragged menu=${menu()}")
                // The Ivy tool panel opens at its home below the view, wherever the player looks.
                Head.testView=V(0.2f,1.5f,0.1f) to (if(immersive) V(1f,0f,-0.2f) else V(-1f,0f,0.3f))
                SystemClock.sleep(300)
                select("Magic Ivy");click("Draw")
                val session=RoomIvySession.current!!
                await("Draw did not enter planting") {session.drawing.planting}
                fun toolsAt()=main {d.tools?.takeIf {it.enabled}?.transform()?.position}?.let {com.ivory.magicgardenspatial.domain.model.PotVector(it.x,it.y,it.z)}
                await("The tool panel did not open at its home: ${toolsAt()} want=${home(Follow.TOOLS)}",15_000) {toolsAt()?.let {near(home(Follow.TOOLS),it,0.10f)}==true && !d.following}
                assertTrue("below the view centre: ${toolsAt()}",toolsAt()!!.y<1.5f-0.2f)
                r8("immersive=$immersive tools opened at ${toolsAt()} (home ${home(Follow.TOOLS)})")
                assertTrue("the tool panel is shown",d.toolsShown)
                // While an Ivy tool is active nothing follows: the player turns right round and nothing moves.
                val toolsBefore=toolsAt()!!;val menuBefore=menu()
                await("Following is not paused while painting") {d.followPaused}
                Head.testView=V(0.2f,1.5f,0.1f) to (if(immersive) V(-1f,0f,0.2f) else V(1f,0f,-0.3f))
                SystemClock.sleep(2_000)
                assertEquals("The tool panel moved while painting",toolsBefore,toolsAt()!!)
                assertEquals("The menu moved while painting",menuBefore,menu())
                assertFalse(d.following);assertTrue(d.followPaused)
                // Its bar drags it anywhere; it is not pulled back.
                val drag=checkNotNull(com.ivory.magicgardenspatial.content.PanelDragDiagnostics.drags["Full:Toolbar"])
                val bar=checkNotNull(main {com.ivory.magicgardenspatial.content.PanelGrabBar.bars()["RoomIvyToolbarBar"]?.entity()})
                await("The tool panel's bar is not shown") {main {bar.enabled}}
                main {assertTrue("the bar starts a drag while painting",drag.start(bar));drag.drag(V(-0.15f,0.08f,0f));drag.release()}
                SystemClock.sleep(600)
                val moved=toolsAt()!!
                assertTrue("the drag moved it: $toolsBefore -> $moved",kotlin.math.abs(moved.x-(toolsBefore.x-0.15f))<0.01f && kotlin.math.abs(moved.y-(toolsBefore.y+0.08f))<0.01f)
                main {assertTrue(drag.start(bar));drag.drag(V(0f,0.5f,0f));drag.release()}
                SystemClock.sleep(1_500)
                val high=toolsAt()!!
                assertTrue("a drag up is kept: $moved -> $high",kotlin.math.abs(high.y-(moved.y+0.5f))<0.01f && !d.following)
                r8("immersive=$immersive tools home=$toolsBefore dragged=$moved then=$high")
                click("Exit Planting")
                await("Planting did not end") {!session.drawing.planting}
                click("Close")
                Head.testView=null
                leaveGarden()
                app.panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,com.ivory.magicgardenspatial.domain.model.PanelKey.Magic,offset(0f,0f,0f))
            }
        } finally {
            Head.testView=null
            runCatching {app.panelLayout.set(com.ivory.magicgardenspatial.domain.model.PanelSpace.Full,com.ivory.magicgardenspatial.domain.model.PanelKey.Magic,offset(0f,0f,0f))}
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }
    /** Round 8, items 3 and 6: every target a hand or the eyes can press has the system's hover effect; the kit's rocks, bushes and flowers are in. */
    @Test fun round8EveryPressTargetHasTheHoverEffectAndTheNatureKitIsInTheYard() {
        val Hover=com.pico.spatial.core.ecs.HoverEffectComponent::class.java
        val Collision=com.pico.spatial.core.ecs.CollisionComponent::class.java
        val Interactable=com.pico.spatial.core.ecs.InteractableComponent::class.java
        earnEverything()
        start()
        try {
            for(immersive in listOf(true,false)) {
                enterGarden(immersive)
                val scene=scene()
                if(immersive) await("Models did not settle: ${g.pieces}",120_000) {g.modelsSettled}
                for(type in listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)) if(main {scene.plant(type)}!=null && main {scene.shownPanel(type)}==null) main {d.tapPlant!!.invoke(type)}
                await("The Magic Tree's rotate bar") {d.rotateBars[SpatialObjectType.MAGIC_TREE.name]?.let {main {it.shown}}==true}
                // Place one of each decoration that is in the tray, so that their roots are checked too.
                SystemClock.sleep(1_500)
                fun hovered(e:com.pico.spatial.core.ecs.Entity):Boolean {var at:com.pico.spatial.core.ecs.Entity?=e;while(at!=null) {if(at.components[Hover]!=null) return true;at=at.getParent()};return false}
                val report=main {
                    var top=scene.sessionRoot()!!;while(top.getParent()!=null) top=top.getParent()!!
                    val all=ArrayList<com.pico.spatial.core.ecs.Entity>()
                    fun walk(e:com.pico.spatial.core.ecs.Entity) {all+=e;e.getChildren().forEach(::walk)}
                    walk(top)
                    val targets=all.filter {it.components[Collision]!=null && it.components[Interactable]!=null}
                    fun label(e:com.pico.spatial.core.ecs.Entity)=e.getName().ifEmpty {"<unnamed under ${e.getParent()?.getName()} / ${e.getParent()?.getParent()?.getName()} children=${e.getChildren().map {it.getName()}}>"}
                    targets.map {label(it)+(if(it.enabled) "" else "(off)")}.sorted() to targets.filterNot(::hovered).map(::label).sorted()
                }
                r8("immersive=$immersive press targets=${report.first}")
                r8("immersive=$immersive without hover=${report.second}")
                // Plants, their panel bars, the rotate bar's handle and ends, and the star button.
                main {
                    for(type in listOf(SpatialObjectType.MAGIC_TREE,SpatialObjectType.TODO_TREE,SpatialObjectType.TOMATO_CLOCK)) scene.plant(type)?.let {assertTrue("$type",hovered(it.root))}
                    val bars=com.ivory.magicgardenspatial.content.PanelGrabBar.bars()
                    assertTrue("panel bars ${bars.keys}",bars.isNotEmpty())
                    for((name,bar) in bars) bar.entity()?.let {assertTrue("panel bar $name",hovered(it))}
                    val rotate=d.rotateBars.getValue(SpatialObjectType.MAGIC_TREE.name).entity()!!
                    val parts=ArrayList<com.pico.spatial.core.ecs.Entity>()
                    fun walk(e:com.pico.spatial.core.ecs.Entity) {if(e.components[Collision]!=null && e.components[Interactable]!=null) parts+=e;e.getChildren().forEach(::walk)}
                    walk(rotate)
                    assertEquals("the rotate bar's handle and two ends",3,parts.size)
                    assertTrue(parts.all {it.components[Hover]!=null})
                }
                // What may take a press without a hover effect: surfaces (the ground, walls, Ivy planes), which are not buttons.
                val allowed=Regex("(?i).*(surface|ground|floor|wall|plane|ivy|stopper|catcher|backdrop|sky|blocker).*")
                assertTrue("press targets without the hover effect: ${report.second.filterNot {allowed.matches(it)}}",report.second.all {allowed.matches(it)})
                if(immersive) {
                    // Item 6: the kit's rocks and bushes stand in the yard; the door is a target with the effect.
                    val names=main {scene.sessionRoot()!!.getChildren().first {it.getName()=="ImmersiveGardenRoot"}.getChildren().map {it.getName()}}
                    r8("yard pieces=${g.pieces.toSortedMap()} failures=${g.modelFailures.get()} uses=${g.modelUses.get()} cutouts=${com.ivory.magicgardenspatial.content.CutoutMaterials.found.toSortedMap()}")
                    // Final, 2026-12-06: the kit's rocks and bushes were taken out of the yard again (the flowers stay in the Flower Patches).
                    assertEquals("bushes $names",0,names.count {it.startsWith("ImmersiveModel_bush_")})
                    assertEquals("rocks $names",0,names.count {it.startsWith("ImmersiveModel_rock_")})
                    assertEquals(0,g.modelFailures.get())
                    assertTrue(com.ivory.magicgardenspatial.content.CutoutMaterials.found.keys.none {it.startsWith("bush_") || it.startsWith("rock_")})
                }
                leaveGarden()
            }
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * Round 8, item 1, as far as the emulator goes: a stroke drawn on a real-room wall now is there again after
     * leaving to the Workspace and after a visit to the Immersive Garden. The emulator has no world anchors: its
     * strokes are bound through the simulated room's own walls, not through the anchor rule that failed on the
     * headset (that rule is checked by Round8IvyRestoreTest on the JVM, and on the headset by the owner).
     */
    @Test fun round8ARoomIvyStrokeDrawnNowIsThereAgainAfterTheWorkspaceAndAfterTheImmersiveGarden() {
        earnEverything()
        start()
        try {
            enterGarden(false)
            var session=RoomIvySession.current!!
            await("Real wall candidates",120_000) {main {session.trackedWalls().values.any {it.valid}}}
            openInventory();select("Magic Ivy");click("Draw")
            await("Draw did not enter planting") {session.drawing.planting}
            SystemClock.sleep(1_800)
            var id=0L;var wallId=""
            val p=++pointer
            val wall=main {session.trackedWalls().values.filter {it.valid}.maxBy {w -> w.local.triangles().maxOf {(a,b,c) -> (b-a).cross(c-a).length()}}}
            val triangle=wall.local.triangles().maxBy {(a,b,c) -> (b-a).cross(c-a).length()}
            val centre=triangle.reduce {a,b -> a+b}*(1f/3f)
            val direction=(triangle[1]-triangle[0]).let {it*(1f/it.length())}
            wallId=wall.id
            for(i in 0..24) {
                main {session.nativeEvent(p,wall.id,wall.pose.toStage(centre+direction*(i*0.006f)),true,i==0,SystemClock.uptimeMillis())}
                SystemClock.sleep(12)
            }
            main {
                session.nativeEvent(p,wall.id,wall.pose.toStage(centre+direction*0.15f),false,false,SystemClock.uptimeMillis())
                assertEquals("release",session.drawing.lastTermination?.reason)
                id=session.drawing.paths.last().id
            }
            await("Stroke $id admitted and grown",90_000) {main {id in session.retainedStrokeIds() && session.completeStems()==session.retainedStrokeIds().size}}
            click("Exit Planting")
            await("Planting did not end") {!session.editing}
            await("The stroke was not saved") {session.savedStatus()?.snapshot?.strokes?.map {it.path.id}==listOf(id)}
            val saved=sha(File(services.directory,FileIvyRepository.NAME))
            r8("room ivy stroke id=$id wall=$wallId file=$saved")
            click("Close")
            // ---- Leave to the Workspace and come back.
            leaveGarden()
            enterGarden(false)
            session=RoomIvySession.current!!
            await("The stroke was not restored after the Workspace: restored=${main {session.restoredCount()}} kept=${main {session.retainedStrokeIds()}}",90_000) {
                main {session.restoredCount()==1 && session.retainedStrokeIds()==listOf(id) && session.completeStems()==1}}
            // ---- Through the Immersive Garden and back.
            var before=RoomGardenScene.current
            main {d.switchGarden!!.invoke()}
            arrived(true,before)
            assertTrue("The room's stroke is not in the Immersive Garden",main {RoomIvySession.current!!.retainedStrokeIds()}.isEmpty())
            before=RoomGardenScene.current
            main {d.switchGarden!!.invoke()}
            arrived(false,before)
            session=RoomIvySession.current!!
            await("The stroke was not restored after the Immersive Garden: restored=${main {session.restoredCount()}} kept=${main {session.retainedStrokeIds()}}",90_000) {
                main {session.restoredCount()==1 && session.retainedStrokeIds()==listOf(id) && session.completeStems()==1}}
            assertEquals("The saved strokes were not rewritten",saved,sha(File(services.directory,FileIvyRepository.NAME)))
            r8("room ivy stroke id=$id restored after the Workspace and after the Immersive Garden; file unchanged")
            leaveGarden()
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    private fun fin(text:String)=android.util.Log.i("MagicGardenImmersive","FINAL_TEST $text")

    /**
     * Final fix 0e (2026-12-06): the room garden's Inventory shows how many Ivy strokes the garden holds, at once
     * after drawing, after erasing and after coming back. (It showed the number of records in the file, which also
     * keeps hidden records, so it stood at the capacity.) The file is never rewritten by the count.
     */
    @Test fun finalTheRoomInventoryIvyCountFollowsDrawingErasingAndReentering() {
        earnEverything()
        start()
        val diag=com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
        try {
            enterGarden(false)
            var session=RoomIvySession.current!!
            await("Real wall candidates",120_000) {main {session.trackedWalls().values.any {it.valid}}}
            val capacity=services.rewards.state.value.ivyCapacity
            assertTrue("capacity $capacity",capacity>=2)
            fun count(n:Int,what:String) {
                await("Inventory Ivy count $what: wanted $n / $capacity, shown ${diag.ivyCount} (held ${main {session.retainedStrokeIds()}}, file ${session.savedStatus()?.snapshot?.strokes?.size})",20_000) {diag.ivyCount==(n to capacity)}
                val text=com.ivory.magicgardenspatial.domain.text.Str.IVY_PLACED_COUNT.text(n,capacity)
                fin("ivy count $what: card=${diag.ivyCount} text '$text' shown=${nodes().any {node -> texts(node).any {it.contains(text)}}}")
            }
            openInventory()
            count(0,"before drawing")
            val wall=main {session.trackedWalls().values.filter {it.valid}.maxBy {w -> w.local.triangles().maxOf {(a,b,c) -> (b-a).cross(c-a).length()}}}
            val triangle=wall.local.triangles().maxBy {(a,b,c) -> (b-a).cross(c-a).length()}
            val centre=triangle.reduce {a,b -> a+b}*(1f/3f)
            val direction=(triangle[1]-triangle[0]).let {it*(1f/it.length())}
            fun draw(sign:Float):Long {
                var id=0L;val p=++pointer
                val from=centre+direction*(sign*0.04f)
                for(i in 0..24) {
                    main {session.nativeEvent(p,wall.id,wall.pose.toStage(from+direction*(sign*i*0.006f)),true,i==0,SystemClock.uptimeMillis())}
                    SystemClock.sleep(12)
                }
                main {
                    session.nativeEvent(p,wall.id,wall.pose.toStage(from+direction*(sign*0.15f)),false,false,SystemClock.uptimeMillis())
                    assertEquals("release",session.drawing.lastTermination?.reason)
                    id=session.drawing.paths.last().id
                }
                await("Stroke $id admitted and grown",90_000) {main {id in session.retainedStrokeIds() && session.completeStems()==session.retainedStrokeIds().size}}
                return id
            }
            select("Magic Ivy");click("Draw")
            await("Draw did not enter planting") {session.drawing.planting}
            SystemClock.sleep(1_800)
            val first=draw(1f)
            click("Exit Planting")
            await("Planting did not end") {!session.editing}
            openInventory()
            count(1,"after the first stroke")
            select("Magic Ivy");click("Draw")
            await("Draw did not enter planting") {session.drawing.planting}
            SystemClock.sleep(1_800)
            val second=draw(-1f)
            click("Exit Planting")
            await("Planting did not end") {!session.editing}
            await("Both strokes saved") {session.savedStatus()?.snapshot?.strokes?.map {it.path.id}==listOf(first,second)}
            openInventory()
            count(2,"after the second stroke")
            // Erase the first one.
            select("Magic Ivy");click("Erase")
            await("Erase did not enter erasing") {session.erasing}
            main {
                val source=session.stemSources().first {it.path.id==first}
                assertTrue(session.eraseEvent(9101,wall.id,wall.pose.toStage(source.path.points[source.path.points.size/2]),true,true,SystemClock.uptimeMillis()))
            }
            await("Erased stroke retracts and leaves",60_000) {main {first !in session.retainedStrokeIds() && session.strokePhases().values.none {it.name=="RETRACTING"}}}
            click("Exit Erasing")
            await("The file holds the second stroke") {session.savedStatus()?.snapshot?.strokes?.map {it.path.id}==listOf(second)}
            openInventory()
            count(1,"after erasing")
            val saved=sha(File(services.directory,FileIvyRepository.NAME))
            runCatching {click("Close")}
            // Leave and come back: the count is that of the strokes shown again.
            leaveGarden()
            enterGarden(false)
            session=RoomIvySession.current!!
            await("The stroke was not restored: restored=${main {session.restoredCount()}} kept=${main {session.retainedStrokeIds()}}",90_000) {
                main {session.restoredCount()==1 && session.retainedStrokeIds()==listOf(second) && session.completeStems()==1}}
            openInventory()
            count(1,"after coming back")
            assertEquals("The saved strokes were not rewritten",saved,sha(File(services.directory,FileIvyRepository.NAME)))
            runCatching {click("Close")}
            leaveGarden()
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }

    /**
     * Final fix 0c (2026-12-06): a Flower Patch on a table top of the Immersive Garden shows its painted ground. The
     * tops were declared under the models' real surfaces, so the ground lay inside the table. One patch is saved on
     * the round table at the corrected height, one on the coffee table at the old height (as a player's save has it).
     */
    @Test fun finalAFlowerPatchOnATableTopHasItsGroundAboveTheTable() {
        earnEverything()
        val L=ImmersiveGardenLayout;val half=com.ivory.magicgardenspatial.content.GrassPatchTuning.HEIGHT/2
        val lift=com.ivory.magicgardenspatial.content.GrassPatchTuning.LIFT_M
        val onTable=java.util.UUID.randomUUID().toString();val onCoffee=java.util.UUID.randomUUID().toString();val onLawn=java.util.UUID.randomUUID().toString()
        val oldCoffee=L.COFFEE_SIZE*0.445f
        val store=services.decor(true)
        val type=com.ivory.magicgardenspatial.domain.decor.DecorType.GrassPatch
        fun at(x:Float,y:Float,z:Float)=com.ivory.magicgardenspatial.domain.model.PotTransform(position=com.ivory.magicgardenspatial.domain.model.PotVector(x,y,z))
        runBlocking {
            store.initialize()
            assertTrue(store.place(type,onTable,at(L.TABLE_X+0.05f,L.TABLE_HEIGHT+half,L.TABLE_Z)))
            assertTrue(store.place(type,onCoffee,at(L.coffeeTable.x,oldCoffee+half,L.coffeeTable.z-0.05f)))
            assertTrue(store.place(type,onLawn,at(1.6f,half,1.2f)))
        }
        val file=File(services.directory,IMMERSIVE_DECOR);val saved=sha(file)
        start()
        try {
            enterGarden(true)
            fun find(e:com.pico.spatial.core.ecs.Entity,name:String):com.pico.spatial.core.ecs.Entity? {if(e.getName()==name) return e;for(c in e.getChildren()) find(c,name)?.let {return it};return null}
            fun patchNow(id:String)=find(scene().sessionRoot()!!,"GrassPatch_${id.replace('-','_')}")
            await("The three patches are in the garden",60_000) {main {listOf(onTable,onCoffee,onLawn).all {patchNow(it)!=null}}}
            await("The table models are in",60_000) {main {find(scene().sessionRoot()!!,"ImmersiveGardenRoot")!!.getChildren().count {it.getName().startsWith("ImmersiveModel_table_") || it.getName().startsWith("ImmersiveModel_coffee_table_")}}==2}
            fun ground(id:String)=main {
                val root=patchNow(id)!!;val g=root.getChildren().first {it.getName().startsWith("GrassPatchGround_")}
                val b=g.getVisualBounds(null,true,true)
                assertTrue("the ground of $id is drawn: enabled=${g.enabled} bounds=${b.min}..${b.max}",g.enabled && !b.isEmpty())
                Triple(b.min.y,b.max.y,root.transform().position.y)
            }
            fun top(piece:String)=main {find(scene().sessionRoot()!!,"ImmersiveGardenRoot")!!.getChildren().first {it.getName().startsWith("ImmersiveModel_${piece}_")}.getVisualBounds(null,true,true).max.y}
            val table=ground(onTable);val coffee=ground(onCoffee);val lawn=ground(onLawn)
            val tableTop=top("table");val coffeeTop=top("coffee_table")
            fin("patch grounds y: table=$table (model top $tableTop, surface ${L.TABLE_HEIGHT}) coffee=$coffee (model top $coffeeTop, surface ${L.COFFEE_TOP_HEIGHT}, saved at $oldCoffee) lawn=$lawn")
            // The round table's top is flat: the ground is above the whole model.
            assertTrue("above the round table: ${table.first} > $tableTop",table.first>tableTop+0.001f)
            assertEquals(L.TABLE_HEIGHT+lift,table.first,0.0045f)
            // The coffee table's top is uneven and has a higher rim: the ground is above the surface it stands on, and
            // the patch saved at the old height is shown on the corrected surface.
            assertEquals(L.COFFEE_TOP_HEIGHT+half,coffee.third,1e-4f)
            assertEquals(L.COFFEE_TOP_HEIGHT+lift,coffee.first,0.0045f)
            assertTrue("was inside the table before: ${oldCoffee+lift} < ${L.COFFEE_TOP_HEIGHT}",oldCoffee+lift+0.004f<L.COFFEE_TOP_HEIGHT+lift)
            // On the lawn nothing changed.
            assertEquals(half,lawn.third,1e-4f);assertEquals(lift,lawn.first,0.0045f)
            assertEquals("The saved places were not rewritten",saved,sha(file))
            leaveGarden()
        } finally {
            if(context.getSelfSpaceState()==SpaceState.FULL_SPACE) runCatching {click("Back to Workspace")}
        }
    }
}
