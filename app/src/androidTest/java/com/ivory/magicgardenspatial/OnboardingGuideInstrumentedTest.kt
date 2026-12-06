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
    // v1.1 attention cues: evidence that a cue was started. Display only; none of them is a click target.
    private fun pulses(space:String)=com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics.pulses[space]?.get() ?: 0
    private fun pulsedSince(space:String,before:Int)=await("No guide pulse in $space after $before") {pulses(space)>before}
    private fun glows(name:String)=com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics.glows[name]?.get() ?: 0
    /** The control named [name] is drawing the gold target border. */
    private fun targetGlow(name:String)=await("No target glow on $name") {glows(name)>0}
    private fun noTargetGlow(name:String)=await("Target glow still on $name") {glows(name)==0}
    /** The stars exist on [plant], take no input, and their drift is confirmed moving by native readback. */
    private fun plantSparkles(space:String,plant:String?) {
        val d=com.ivory.magicgardenspatial.content.GuideSparkleDiagnostics
        if(plant==null) {await("Sparkles still shown in $space: ${d.active[space]}") {d.active[space]==null};return}
        await("No sparkles on $plant in $space: ${d.active[space]}") {d.active[space]==plant}
        assertEquals(com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning.SPARKLE_COUNT,d.stars[space])
        assertEquals("Sparkles must not be ray targets",true,d.inputFree[space])
        await("Sparkles on $plant in $space are not moving") {d.moving[space]==plant}
    }

    @Test fun newPlayerWalksTheWholeGuideWithoutExtraRewards()=runBlocking {
        launch("ui-qa-new-")
        assertEquals(OnboardingFlags.Fresh,guide.state.value)
        // Welcome: the product text, three pages, opened without any tap.
        step(OnboardingStep.Welcome);text(GuideCopy.WELCOME_TITLE);text(GuideCopy.welcomePages[0])
        pulsedSince("Shared",0);noTargetGlow("ClaimSeed");plantSparkles("Shared",null) // Welcome: pulse, nothing to highlight.
        val welcomePulses=pulses("Shared")
        click("Guide: Next");text(GuideCopy.welcomePages[1])
        click("Guide: Next");text(GuideCopy.welcomePages[2])
        assertFalse(guide.state.value!!.welcomeSeen)
        click("Guide: Begin")
        step(OnboardingStep.GiftSeed);assertTrue(guide.state.value!!.welcomeSeen)
        pulsedSince("Shared",welcomePulses);targetGlow("ClaimSeed")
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
        // v1.1: the first gift is a meadow stage, so the same popup says that two Flower Patches came with it.
        text("Also received: +2 Flower Patches");text("+2 Flower Patches")
        assertFalse(com.ivory.magicgardenspatial.content.TodoTreeGateProbe.sharedVisible);assertFalse(present("Open To-Do Tree"))
        assertFalse(present("Magic Garden guide: MeetTodo"))
        // While the popup waits there is no card and nothing is pointed at.
        noTargetGlow("ClaimSeed");plantSparkles("Shared",null)
        val giftPulses=pulses("Shared")
        click("Confirm reward")
        await("Popup not cleared") {!delivery.state.value.busy}
        // 2026-12-05: the Inventory is there from the start, so the patches' slot is marked until it is opened.
        assertTrue(delivery.state.value.dot);assertEquals(setOf(com.ivory.magicgardenspatial.domain.decor.DecorType.GrassPatch),delivery.state.value.newDecor)
        await("To-Do Tree not revealed") {com.ivory.magicgardenspatial.content.TodoTreeGateProbe.sharedVisible}
        absent("Reward received: To-Do Tree")
        // The ledger never saw the gift.
        assertTrue(rewards.claimedStageIds.isEmpty());assertEquals(ledgerBefore.currentStage?.id,rewards.currentStage?.id)
        step(OnboardingStep.MeetTodo);text("Select me")
        pulsedSince("Shared",giftPulses);plantSparkles("Shared","TODO_TREE")
        assertEquals(0,app.todoTasks.state.value.totalCount);assertEquals(0,rewards.bottle!!.energy)
        // Open the To-Do Tree: suggestions fill the draft only.
        click("Open To-Do Tree")
        step(OnboardingStep.AddTask);text("Tap a suggestion, then Add task.")
        targetGlow("AddTask");plantSparkles("Shared",null)
        click("Suggestion: ${GuideCopy.taskSuggestions[0]}")
        SystemClock.sleep(500);assertEquals(0,app.todoTasks.state.value.totalCount)
        click("Add task")
        await("Suggested task was not created") {app.todoTasks.state.value.totalCount==1}
        val task=app.todoTasks.state.value.tasks.single()
        assertEquals(GuideCopy.taskSuggestions[0],task.title);assertFalse(task.completed)
        step(OnboardingStep.CompleteTask);text("Tick the box when it's done.") // MVP B3: no detour to the garden first.
        targetGlow("TickTask");noTargetGlow("AddTask")
        assertEquals(0,rewards.bottle!!.energy)
        // The other space: same step state, flag recorded, nothing granted.
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        await("Other space not recorded") {guide.state.value!!.otherSpaceSeen}
        // 2026-12-05: the first visit to the room garden shows the Inventory card once, before the tour's own card.
        inventoryCard()
        step(OnboardingStep.CompleteTask)
        assertEquals(0,rewards.bottle!!.energy);assertFalse(PlantAccess.pomodoro(rewards))
        // Full: its own pulse; the To-Do panel is closed here, so the arrow is on the tree (native tween).
        pulsedSince("Full",0);plantSparkles("Full","TODO_TREE")
        // Panels are per space: open the Full To-Do panel, see the hint and the task's checkbox, then
        // complete the task through the task store (the native checkbox is not a semantics click target).
        click("Open To-Do Tree");text("Tick the box when it's done.");text("Complete task ${task.id}")
        targetGlow("TickTask");plantSparkles("Full",null)
        val tickPulses=pulses("Full")
        app.todoTasks.toggleCompletion(task.id)
        await("Task completion did not charge") {rewards.bottle!!.awaitingRewardClaim}
        step(OnboardingStep.Claim);text("A seed is ready!")
        pulsedSince("Full",tickPulses);targetGlow("ClaimSeed");noTargetGlow("TickTask")
        assertFalse(PlantAccess.pomodoro(rewards))
        click("Claim Seed")
        await("Claim did not unlock Pomodoro") {PlantAccess.pomodoro(rewards)}
        // Owned in the ledger; the plant appears only after Confirm.
        text("Reward received: Pomodoro Plant");text("Also received: +2 Flower Patches")
        assertEquals(setOf(PlantTypes.PomodoroPlant),delivery.state.value.withheld)
        assertFalse(com.ivory.magicgardenspatial.content.PomodoroUnlockGate.fullVisible);assertFalse(present("Magic Garden guide: MeetPomodoro"))
        click("Confirm reward")
        await("Pomodoro Plant not revealed") {com.ivory.magicgardenspatial.content.PomodoroUnlockGate.fullVisible}
        step(OnboardingStep.MeetPomodoro)
        plantSparkles("Full","TOMATO_CLOCK")
        assertEquals(setOf(FixedTutorial.Pomodoro.id),rewards.claimedStageIds.toSet());assertEquals(0,rewards.bottle!!.energy)
        click("Guide: Got it")
        step(OnboardingStep.WhatsNext);assertTrue(guide.state.value!!.pomodoroIntroSeen)
        plantSparkles("Full",null) // The step is done: the stars are gone.
        click("Guide: Done")
        await("Guide not finished") {guide.state.value!!.finished==OnboardingFinish.Completed}
        absent("Magic Garden guide: WhatsNext");text("Collapse Magic Tree");text("Next seed: Magic Ivy");text("0/2")
        // 2026-12-05: the star cue stays until the Inventory is opened once; the Magic Door is in it from the start.
        openInventoryEndsTheStarCue()
        // No cue outlives the guide, and the cues changed no guide flag beyond the tour's own.
        plantSparkles("Full",null);for(name in listOf("ClaimSeed","AddTask","TickTask")) noTargetGlow(name)
        assertNull(com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionDiagnostics.targets["Full"])
        assertEquals(0,com.ivory.magicgardenspatial.content.GuideSparkleDiagnostics.failures.get())
        // The guide granted nothing: one claimed stage, no energy, no extra task, claim not repeatable.
        assertEquals(PlantRewardClaimResult.AlreadyClaimed,app.productivityRewards.claimReward(FixedTutorial.Pomodoro.id))
        assertEquals(1,rewards.claimedStageIds.size);assertEquals(0,rewards.bottle!!.energy)
        assertEquals(0,rewards.ivyCapacity);assertEquals(1,app.todoTasks.state.value.totalCount)
    }

    private val inventoryGuide get()=app.developerProfiles.services.value.inventoryGuide
    private fun inventoryCard() {
        assertEquals(com.ivory.magicgardenspatial.domain.onboarding.InventoryGuideFlags(),inventoryGuide.state.value)
        step(OnboardingStep.MeetInventory);text("Your Inventory");text("Open the Inventory from the star button to arrange your plants.")
        targetGlow("InventoryButton")
        click("Guide: Next");text("There's a Magic Door too — place it and step into your Immersive Garden.")
        assertFalse(inventoryGuide.state.value!!.cardSeen)
        click("Guide: Got it")
        await("Inventory card not recorded") {inventoryGuide.state.value!!.cardSeen}
        absent("Magic Garden guide: MeetInventory")
        assertTrue(java.io.File(app.filesDir,"inventory-guide-v1.properties").readText().startsWith("version=1"+10.toChar()+"cardSeen=true"+10.toChar()+"inventoryOpened=false"))
    }
    private fun openInventoryEndsTheStarCue() {
        assertFalse(inventoryGuide.state.value!!.inventoryOpened);targetGlow("InventoryButton")
        click("Inventory")
        text("Inventory slot: Magic Door")
        await("Inventory opening not recorded") {inventoryGuide.state.value!!.inventoryOpened}
        noTargetGlow("InventoryButton")
    }

    @Test fun resumedNewPlayerNeverSeesTheGuideAgain() {
        launch("ui-qa-new-")
        assertEquals(OnboardingFinish.Completed,guide.state.value!!.finished)
        text("Magic Tree compact nourishment");text("0/2")
        SystemClock.sleep(3000)
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Garden guide:")}})
        assertTrue(PlantAccess.pomodoro(rewards));assertEquals(1,rewards.claimedStageIds.size)
        // v1.1: a finished guide gives no pulse and no arrow.
        assertEquals(0,pulses("Shared"));assertTrue(com.ivory.magicgardenspatial.content.GuideSparkleDiagnostics.active.isEmpty())
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Guide pointer:")}})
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
        text("Also received: +2 Flower Patches");assertFalse("No dot before Confirm",delivery.state.value.dot)
        click("Confirm reward")
        await("Popup not cleared") {!delivery.state.value.busy}
        // The Inventory arrived with this claim: the patches' slot is marked until it is opened.
        assertEquals(setOf(com.ivory.magicgardenspatial.domain.decor.DecorType.GrassPatch),delivery.state.value.newDecor);assertTrue(delivery.state.value.dot)
        step(OnboardingStep.DrawIvy);text("Draw magic vines on your walls. Tap the star button, choose Enter Garden and allow spatial access when asked.")
        assertFalse(present("Guide: Got it"))
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        step(OnboardingStep.DrawIvy);text("Draw magic vines in your garden. Tap the star button, open Inventory and choose Draw.")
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
        // v1.1: an existing player gets no pulse and no arrow.
        assertEquals(0,pulses("Shared"));assertTrue(com.ivory.magicgardenspatial.content.GuideSparkleDiagnostics.active.isEmpty())
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Guide pointer:")}})
        // 2026-12-05: an existing save sees the Inventory card once on its first room-garden visit, has the Magic
        // Door, keeps every claim, and is not put into any other guide step.
        val claimed=rewards.claimedStageIds.toList();val energy=rewards.bottle?.energy;val offer=rewards.currentStage
        android.util.Log.i("MagicGardenQa","EXISTING_SAVE claimed=$claimed energy=$energy offer=${offer?.id}/${offer?.requiredEnergy}")
        click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        inventoryCard()
        SystemClock.sleep(2000)
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Garden guide:")}})
        openInventoryEndsTheStarCue()
        assertEquals(claimed,rewards.claimedStageIds.toList());assertEquals(energy,rewards.bottle?.energy);assertEquals(offer,rewards.currentStage)
        // Leave and come back: the card is not shown again.
        click("Back to Workspace")
        await("Shared Space") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE}
        text("Enter Garden");click("Enter Garden")
        await("Full Space again") {context.getSelfSpaceState()==SpaceState.FULL_SPACE}
        text("Back to Workspace");SystemClock.sleep(4000)
        assertFalse(nodes().any {n -> n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}.any {it.startsWith("Magic Garden guide:")}})
        noTargetGlow("InventoryButton")
    }
}
