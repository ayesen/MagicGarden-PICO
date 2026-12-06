package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.ProductivityRewards
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.magictree.NourishmentBinding
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.core.container.*
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NourishmentUiInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private fun nodes(only:View?=null):List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(node:SemanticsNode) { result+=node; node.children.forEach(::tree) }
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            if(only!=null) view(only) else WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        }
        return result
    }
    private fun matches(node:SemanticsNode,label:String)=
        node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} ||
        label in node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun await(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+90_000L
        while(SystemClock.uptimeMillis()<until) { if(condition()) return; SystemClock.sleep(100) }
        fail(message)
    }
    private fun click(label:String,only:View?=null) {
        var clicked=false
        await("No enabled native action: $label") {
            val node=nodes(only).firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
    }
    private fun launch() {
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Shared native roots not ready") {
            nodes().any {matches(it,"Enter Garden")} && MenuProbe.enabled &&
                com.ivory.magicgardenspatial.content.GardenInputDiagnostics.scene?.get()?.plantRoot(
                    com.ivory.magicgardenspatial.domain.model.SpatialObjectType.TODO_TREE)!=null
        }
    }

    @Test fun independentMenuAndTreeUseExclusiveSpaceHostsAndHidePlacementDebug() {
        launch()
        val app=context.applicationContext as SpatialApplication
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-"))
        // v1.1: the menu is opened by the system button (kept open for this test by the runner); the button has its own saved place.
        val pose=app.systemButtonShared.state.value.transform
        await("Shared Tree UI absent") {nodes().any {matches(it,"Shared Space Magic Tree UI")}}
        fun descendants(root:SemanticsNode):List<SemanticsNode> = listOf(root)+root.children.flatMap(::descendants)
        fun menuOnly() {
            val menu=nodes().first {matches(it,"Magic Garden Main Menu")}
            val content=descendants(menu)
            assertFalse(content.any {matches(it,"Tree Nourishment") || matches(it,"Claim Seed") || matches(it,"Seed Ready")})
        }
        menuOnly()
        assertNotEquals(com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedMenuRoot,
            com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedRoot)
        // The Magic Tree panel is placed after the Workspace grow-in.
        await("Magic Tree panel not placed") {com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedPosition!=com.ivory.magicgardenspatial.domain.model.PotVector(0f,0f,0f)}
        val treePosition=com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedPosition
        assertNotEquals(MenuProbe.position,treePosition)
        assertTrue("The system button has its native tap and grab target",
            com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics.entries["Shared"]?.native()==true)
        val original=app.productivityRewards.state.value
        click("Enter Garden")
        await("Full Space transition") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        await("Full Tree UI missing") {nodes().any {matches(it,"Full Space Magic Tree UI")}}
        await("Correct single Full Space menu action") {
            val all=nodes()
            all.count {matches(it,"Back to Workspace") && it.config.contains(SemanticsActions.OnClick)}==1 &&
                all.none {matches(it,"Enter Garden") && it.config.contains(SemanticsActions.OnClick)}
        }
        menuOnly()
        assertNotEquals(com.ivory.magicgardenspatial.content.TreePanelDiagnostics.fullMenuRoot,
            com.ivory.magicgardenspatial.content.TreePanelDiagnostics.fullRoot)
        assertFalse(nodes().any {matches(it,"Surface placement")})
        // v1.1: the Inventory is a menu entry, there once the Inventory is unlocked or strokes exist.
        await("Inventory entry must follow its rule") {
            com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.barShown==nodes().any {matches(it,"Inventory")}}
        assertSame(original,app.productivityRewards.state.value)
        if(InstrumentationRegistry.getArguments().getString("captureFull")=="true") {
            android.util.Log.i("MagicGardenQa","FULL_SPACE_QA_READY")
            SystemClock.sleep(20_000L) // Test-only inspection window; no player-profile mutation.
        }
        click("Back to Workspace")
        await("Shared return") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && MenuProbe.enabled}
        await("Shared menu restored") {
            nodes().count {matches(it,"Enter Garden") && it.config.contains(SemanticsActions.OnClick)}==1 &&
                nodes().none {matches(it,"Back to Workspace") && it.config.contains(SemanticsActions.OnClick)}
        }
        menuOnly()
        assertEquals(pose,app.systemButtonShared.state.value.transform)
        assertEquals(treePosition,com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedPosition)
    }

    @Test fun nativeClaimTaskFocusRestAndReloadUpdateBindingWithoutTouchingPlayerProgression()=runBlocking {
        launch()
        var host:ViewGroup?=null
        await("No native fixture host") {
            inst.runOnMainSync {
                host=WindowInspector.getGlobalWindowViews().filter {it.isShown && it.width>=1520 && it.height>=1040}
                    .mapNotNull {it.findViewById<ViewGroup>(android.R.id.content)}.firstOrNull()
            }; host!=null
        }
        val dir=File(context.cacheDir,"nourishment-ui-${UUID.randomUUID()}").apply {mkdirs()}
        val file=File(dir,"progression.bin")
        val owner=mutableStateOf(ProductivityRewards(repository=FileProgressionRepository(file)))
        val compact=mutableStateOf(true)
        val tasks=TodoTaskStore(FileTodoTaskRepository(File(dir,"tasks.txt")),rewards=owner.value)
        tasks.initialize()
        var holder:FrameLayout?=null; var compose:ComposeView?=null
        val debugFlag=mutableStateOf(false)
        try {
            inst.runOnMainSync {
                holder=FrameLayout(host!!.context)
                compose=ComposeView(host!!.context).apply {setContent {PicoTheme {
                    EnchantedPanel(androidx.compose.ui.Modifier, GardenPalette.SageGreen) {
                        if(com.ivory.magicgardenspatial.ui.roomgarden.DeveloperUiPolicy.placementControls(true,debugFlag.value)) {
                            com.ivory.magicgardenspatial.ui.roomgarden.components.SurfacePlacementPanel(
                                com.ivory.magicgardenspatial.ui.roomgarden.SurfacePlacementState(),true,
                                onPotato={},onTree={},onConfirm={},onCancel={},onDebug={},onRetry={})
                        } else NourishmentBinding(owner.value,claimsEnabled=true,compact=compact.value)
                    }
                }}}
                val density=host!!.resources.displayMetrics.density
                holder!!.addView(compose,FrameLayout.LayoutParams((760*density).toInt(),(520*density).toInt()))
                host!!.addView(holder,ViewGroup.LayoutParams((760*density).toInt(),(520*density).toInt()))
            }
            fun text(value:String)=await("Missing fixture text $value") {nodes(compose).any {matches(it,value)}}
            text("0/1")
            val task=(tasks.create("Nourishment fixture") as TaskResult.Success).task!!
            tasks.toggleCompletion(task.id)
            text("1/1 · Seed Ready")
            click("Claim Seed",compose)
            text("0/2")
            tasks.toggleCompletion(task.id);tasks.toggleCompletion(task.id)
            assertEquals(0,owner.value.state.value.bottle!!.energy)
            var now=0L
            var timer=PomodoroSession(FileTimerRepository(File(dir,"timer.txt")),MonotonicClock {now},PomodoroConfig.TenSecondTest,owner.value)
            timer.select(SessionType.Focus);timer.start();timer.stop()
            text("1/2");timer.stop();assertEquals(1,owner.value.state.value.bottle!!.energy)
            val restored=ProductivityRewards(repository=FileProgressionRepository(file))
            inst.runOnMainSync {owner.value=restored;compact.value=false}
            text("1/2");text("Nourishing")
            timer=PomodoroSession(FileTimerRepository(File(dir,"timer.txt")),MonotonicClock {now},PomodoroConfig.TenSecondTest,restored)
            timer.select(SessionType.ShortBreak);timer.start();now=10_000L;timer.snapshot()
            text("2/2");text("Seed Ready")
            click("Claim Seed",compose)
            text("All Rewards Claimed")
            assertEquals(2,restored.state.value.ivyCapacity)
            assertEquals(setOf(ProgressionFeatures.Inventory,ProgressionFeatures.PlantCollection),restored.state.value.unlockedFeatures)
            assertEquals(PlantRewardClaimResult.AlreadyClaimed,restored.claimReward(PlantRewardConfiguration.IvyStageId))
            assertFalse(nodes(compose).any {matches(it,"Claim Seed")})
            val before=restored.state.value
            inst.runOnMainSync {debugFlag.value=true}
            text("Surface placement");text("Show detected planes")
            assertSame(before,restored.state.value)
            inst.runOnMainSync {debugFlag.value=false}
            text("All Rewards Claimed")

        } finally {
            inst.runOnMainSync {compose?.disposeComposition();holder?.let {host?.removeView(it)}}
            dir.deleteRecursively()
        }
    }
}
