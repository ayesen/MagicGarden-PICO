package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.TaskResult
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.garden.PlantAccess
import com.pico.spatial.core.container.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NewPlayerUiInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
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
    private fun matches(node:SemanticsNode,label:String)=
        node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} ||
        label in node.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun await(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+120_000
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(100)}
        fail(message)
    }
    private fun text(label:String)=await("Missing $label") {nodes().any {matches(it,label)}}
    private fun click(label:String) {
        await("Missing enabled $label") {
            var clicked=false
            val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
    }
    private fun isolated() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        text("Enter Garden")
        // 5B: a fresh profile starts with the guide open. Skip it through the UI so the unlock checks below run
        // against the ordinary panels. The resumed process finds the tour already skipped.
        if(app.developerProfiles.services.value.onboarding.state.value?.active==true) {
            text("Magic Garden guide: Welcome");click("Skip tour");click("Confirm skip tour")
            await("Tour not skipped") {app.developerProfiles.services.value.onboarding.state.value!!.finished==
                com.ivory.magicgardenspatial.domain.onboarding.OnboardingFinish.Skipped}
            // 5B revision: a new player has only the Magic Tree. The gift stays claimable after a skip; claim
            // and confirm it through the UI so the To-Do Tree these checks use is present.
            assertTrue(app.developerProfiles.services.value.delivery.giftPendingNow())
            click("Claim Seed");click("Confirm reward");click("Collapse Magic Tree")
            await("Gift not delivered") {!app.developerProfiles.services.value.delivery.giftPendingNow()}
            assertTrue(app.productivityRewards.state.value.claimedStageIds.isEmpty())
        }
        text("Magic Tree compact nourishment");text("To-Do Tree")
    }

    @Test fun newPlayerLocksBothScenesThenNativeClaimUnlocksBothAtZeroOfTwo()=runBlocking {
        isolated()
        assertFalse(PlantAccess.pomodoro(app.productivityRewards.state.value))
        text("0/1")
        await("Shared Pomodoro should be loaded but hidden") {PomodoroUnlockGate.sharedLoaded && !PomodoroUnlockGate.sharedVisible}
        await("Magic Tree is available before tutorial claim") {
            var available=false
            inst.runOnMainSync {available=com.ivory.magicgardenspatial.content.TreePanelDiagnostics.sharedVisible &&
                com.ivory.magicgardenspatial.content.GardenInputDiagnostics.scene?.get()?.plantRoot(
                    com.ivory.magicgardenspatial.domain.model.SpatialObjectType.MAGIC_TREE)?.enabled==true}
            available
        }
        assertTrue(PlantTypes.ToDoTree in app.productivityRewards.state.value.unlockedPlants)
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        text("Back to Workspace");text("Full Space Magic Tree UI")
        await("Full Pomodoro should remain hidden") {PomodoroUnlockGate.fullLoaded && !PomodoroUnlockGate.fullVisible}
        await("Three core plants loaded with Pomodoro still locked") {
            com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene.livePlants.get()==3
        }
        app.todoTasks.initialize()
        val task=(app.todoTasks.create("Isolated first tutorial task") as TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(task.id)
        text("Seed ready notification");click("Magic Tree compact nourishment")
        text("1/1");text("Seed Ready")
        assertFalse(PomodoroUnlockGate.fullVisible)
        click("Claim Seed")
        text("0/2")
        // 5B revision: owned at once, but the plant is revealed only after the reward popup is confirmed.
        text("Reward received: Pomodoro Plant");assertFalse(PomodoroUnlockGate.fullVisible)
        click("Confirm reward")
        await("Confirm should expose the existing Full Space model") {PomodoroUnlockGate.fullVisible}
        assertTrue(PlantAccess.pomodoro(app.productivityRewards.state.value))
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,app.productivityRewards.claimReward(FixedTutorial.Pomodoro.id))
        click("Back to Workspace")
        await("Shared Space") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        text("Enter Garden");text("Shared Space Magic Tree UI");text("0/2")
        await("Same unlock should expose Shared model") {PomodoroUnlockGate.sharedVisible}
        app.todoTasks.toggleCompletion(task.id);app.todoTasks.toggleCompletion(task.id)
        assertEquals(0,app.productivityRewards.state.value.bottle!!.energy)
    }

    @Test fun resumeIsolatedNewPlayerAfterProcessRestartKeepsLegitimateUnlock() {
        isolated()
        assertTrue(PlantAccess.pomodoro(app.productivityRewards.state.value))
        text("0/2")
        await("Restored model visibility") {PomodoroUnlockGate.sharedVisible}
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,app.productivityRewards.claimReward(FixedTutorial.Pomodoro.id))
    }
}
