package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.onboarding.*
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.garden.PlantAccess
import com.ivory.magicgardenspatial.ui.onboarding.GuideCopy
import com.pico.spatial.core.container.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 5B Phase 1 guide checks. Run only with the isolated cache-profile runners on emulator-5554:
 * [NewPlayerUiProfileRunner] then [ResumeNewPlayerUiProfileRunner] for the tour, [IsolatedUiProfileRunner]
 * for the existing-player check. UI actions go through semantics; nothing touches live player files.
 */
@RunWith(AndroidJUnit4::class)
class OnboardingGuideInstrumentedTest {
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private val guide get()=app.developerProfiles.services.value.onboarding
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
    private fun present(label:String)=nodes().any {matches(it,label)}
    private fun await(message:String,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+120_000
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(100)}
        fail(message+" | guide="+guide.state.value+" labels="+nodes().flatMap {
            it.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}}.filter {"guide" in it.lowercase()})
    }
    private fun text(label:String)=await("Missing $label") {present(label)}
    private fun absent(label:String)=await("Unexpected $label") {!present(label)}
    private fun step(step:OnboardingStep)=text("Magic Garden guide: ${step.name}")
    private fun click(label:String) {
        await("Missing enabled $label") {
            var clicked=false
            val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) &&
                !it.config.contains(SemanticsProperties.Disabled)}
            if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
            clicked
        }
    }
    private fun launch(prefix:String) {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/"+prefix)) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        text("Enter Garden")
    }
    private val rewards get()=app.productivityRewards.state.value

    @Test fun newPlayerWalksTheWholeGuideWithoutExtraRewards()=runBlocking {
        launch("ui-qa-new-")
        assertEquals(OnboardingFlags.Fresh,guide.state.value)
        // Welcome: the product text, three pages, opened without any tap.
        step(OnboardingStep.Welcome);text(GuideCopy.WELCOME_TITLE);text(GuideCopy.welcomePages[0])
        click("Guide: Next");text(GuideCopy.welcomePages[1])
        click("Guide: Next");text(GuideCopy.welcomePages[2])
        assertFalse(guide.state.value!!.welcomeSeen)
        click("Guide: Begin")
        step(OnboardingStep.GiftSeed);assertTrue(guide.state.value!!.welcomeSeen)
        // 5B revision: only the Magic Tree exists; it is Ready and its first claim delivers the To-Do Tree.
        val delivery=app.developerProfiles.services.value.delivery
        assertTrue(delivery.giftPendingNow());absent("Open To-Do Tree")
        assertFalse(com.ivory.magicgardenspatial.content.TodoTreeGateProbe.sharedVisible)
        val ledgerBefore=rewards
        // The ring rig attaches a few seconds after the tree; wait until it renders the gift as Ready.
        await("Gift not rendered as Ready") {com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus.ready.value["Shared"]==true}
        click("Claim Seed")
        await("Gift receipt not saved") {guide.state.value!!.todoSeedPlanted}
        // Owned, receipt durable, but the tree stays out of the scene and the guide holds until Confirm.
        assertEquals(setOf(PlantTypes.ToDoTree),delivery.state.value.withheld)
        text("Reward received: To-Do Tree");text("You received");text("Turn your tasks into growth.")
        assertFalse(com.ivory.magicgardenspatial.content.TodoTreeGateProbe.sharedVisible);assertFalse(present("Open To-Do Tree"))
        assertFalse(present("Magic Garden guide: MeetTodo"))
        click("Confirm reward")
        await("Popup not cleared") {!delivery.state.value.busy}
        await("To-Do Tree not revealed") {com.ivory.magicgardenspatial.content.TodoTreeGateProbe.sharedVisible}
        absent("Reward received: To-Do Tree")
        // The ledger never saw the gift.
        assertTrue(rewards.claimedStageIds.isEmpty());assertEquals(ledgerBefore.currentStage?.id,rewards.currentStage?.id)
        step(OnboardingStep.MeetTodo);text("Select me")
        assertEquals(0,app.todoTasks.state.value.totalCount);assertEquals(0,rewards.bottle!!.energy)
        // Open the To-Do Tree: suggestions fill the draft only.
        click("Open To-Do Tree")
        step(OnboardingStep.AddTask);text("Tap a suggestion, then Add task.")
        click("Suggestion: ${GuideCopy.taskSuggestions[0]}")
        SystemClock.sleep(500);assertEquals(0,app.todoTasks.state.value.totalCount)
        click("Add task")
        await("Suggested task was not created") {app.todoTasks.state.value.totalCount==1}
        val task=app.todoTasks.state.value.tasks.single()
        assertEquals(GuideCopy.taskSuggestions[0],task.title);assertFalse(task.completed)
        step(OnboardingStep.CompleteTask);text("Tick the box when it's done.") // MVP B3: no detour to the garden first.
        assertEquals(0,rewards.bottle!!.energy)
        // The other space: same step state, flag recorded, nothing granted.
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        await("Other space not recorded") {guide.state.value!!.otherSpaceSeen}
        step(OnboardingStep.CompleteTask)
        assertEquals(0,rewards.bottle!!.energy);assertFalse(PlantAccess.pomodoro(rewards))
        // Panels are per space: open the Full To-Do panel, see the hint and the task's checkbox, then
        // complete the task through the task store (the native checkbox is not a semantics click target).
        click("Open To-Do Tree");text("Tick the box when it's done.");text("Complete task ${task.id}")
        app.todoTasks.toggleCompletion(task.id)
        await("Task completion did not charge") {rewards.bottle!!.awaitingRewardClaim}
        step(OnboardingStep.Claim);text("A seed is ready!")
        assertFalse(PlantAccess.pomodoro(rewards))
        click("Claim Seed")
        await("Claim did not unlock Pomodoro") {PlantAccess.pomodoro(rewards)}
        // Owned in the ledger; the plant appears only after Confirm.
        text("Reward received: Pomodoro Plant")
        assertEquals(setOf(PlantTypes.PomodoroPlant),delivery.state.value.withheld)
        assertFalse(com.ivory.magicgardenspatial.content.PomodoroUnlockGate.fullVisible);assertFalse(present("Magic Garden guide: MeetPomodoro"))
        click("Confirm reward")
        await("Pomodoro Plant not revealed") {com.ivory.magicgardenspatial.content.PomodoroUnlockGate.fullVisible}
        step(OnboardingStep.MeetPomodoro)
        assertEquals(setOf(FixedTutorial.Pomodoro.id),rewards.claimedStageIds.toSet());assertEquals(0,rewards.bottle!!.energy)
        click("Guide: Got it")
        step(OnboardingStep.WhatsNext);assertTrue(guide.state.value!!.pomodoroIntroSeen)
        click("Guide: Done")
        await("Guide not finished") {guide.state.value!!.finished==OnboardingFinish.Completed}
        absent("Magic Garden guide: WhatsNext");text("Collapse Magic Tree");text("Next seed: Magic Ivy");text("0/2")
        // The guide granted nothing: one claimed stage, no energy, no extra task, claim not repeatable.
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,app.productivityRewards.claimReward(FixedTutorial.Pomodoro.id))
        assertEquals(1,rewards.claimedStageIds.size);assertEquals(0,rewards.bottle!!.energy)
        assertEquals(0,rewards.ivyCapacity);assertEquals(1,app.todoTasks.state.value.totalCount)
    }

    @Test fun resumedNewPlayerNeverSeesTheGuideAgain() {
        launch("ui-qa-new-")
        assertEquals(OnboardingFinish.Completed,guide.state.value!!.finished)
        text("Magic Tree compact nourishment");text("0/2")
        SystemClock.sleep(3000)
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Garden guide:")}})
        assertTrue(PlantAccess.pomodoro(rewards));assertEquals(1,rewards.claimedStageIds.size)
    }

    /** QA round 2. Third process on the finished new-player profile ([ResumeNewPlayerUiProfileRunner]). */
    @Test fun ivyRewardLeadsAGuidedPlayerIntoTheGarden()=runBlocking {
        launch("ui-qa-new-")
        assertEquals(OnboardingFinish.Completed,guide.state.value!!.finished);assertFalse(guide.state.value!!.ivyIntroSeen)
        val delivery=app.developerProfiles.services.value.delivery
        app.todoTasks.initialize()
        repeat(2) { app.todoTasks.toggleCompletion((app.todoTasks.create("Ivy unit $it") as com.ivory.magicgardenspatial.domain.todo.TaskResult.Success).task!!.id) }
        await("Ivy stage not ready") {rewards.bottle!!.awaitingRewardClaim}
        click("Magic Tree compact nourishment");click("Claim Seed")
        await("Ivy not unlocked") {PlantTypes.MagicIvy in rewards.unlockedPlants}
        // The card waits for the popup's Confirm.
        text("Reward received: Magic Ivy");assertFalse(present("Magic Garden guide: DrawIvy"))
        click("Confirm reward")
        await("Popup not cleared") {!delivery.state.value.busy}
        step(OnboardingStep.DrawIvy);text("Draw magic vines on your walls. Press Enter Garden on the menu and allow spatial access when asked.")
        assertFalse(present("Guide: Got it"))
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        step(OnboardingStep.DrawIvy);text("Draw magic vines in your garden. Try your first stroke.")
        click("Guide: Got it")
        await("Ivy intro not recorded") {guide.state.value!!.ivyIntroSeen}
        absent("Magic Garden guide: DrawIvy")
        // The card granted nothing.
        assertEquals(2,rewards.claimedStageIds.size);assertEquals(0,rewards.bottle!!.energy);assertEquals(2,rewards.ivyCapacity)
    }

    @Test fun existingPlayerIsNeverPutIntoTheGuide() {
        launch("ui-qa-clone-")
        val flags=guide.state.value
        assertTrue("Existing player classified as new: $flags",flags==null || !flags.active)
        text("Magic Tree compact nourishment")
        SystemClock.sleep(5000)
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Garden guide:")}})
        absent("Skip tour");text("Magic Tree compact nourishment")
    }
}
