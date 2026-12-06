package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.domain.todo.TaskResult
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.content.TreePanelDiagnostics
import com.pico.spatial.core.container.*
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeveloperPanelInstrumentedTest {
    /** A dynamically added test ComposeView must own its lifecycle, not borrow a Stage texture's root. */
    private class FixtureOwner:SavedStateRegistryOwner {
        val registry=LifecycleRegistry(this)
        private val saved=SavedStateRegistryController.create(this).also {it.performAttach();it.performRestore(null)}
        override val lifecycle:Lifecycle get()=registry
        override val savedStateRegistry get()=saved.savedStateRegistry
    }
    private val inst get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val app get()=context.applicationContext as SpatialApplication
    private fun nodes(only:View?=null):List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        inst.runOnMainSync {
            fun tree(n:SemanticsNode) {result+=n;n.children.forEach(::tree)}
            fun view(v:View) {
                if(v is ViewRootForTest) tree(v.semanticsOwner.rootSemanticsNode)
                if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
            }
            if(only!=null) view(only) else WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        }
        return result
    }
    private fun label(n:SemanticsNode,text:String)=n.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==text} ||
        text in n.config.getOrElse(SemanticsProperties.ContentDescription) {emptyList()}
    private fun await(message:String,condition:()->Boolean) {
        val end=SystemClock.uptimeMillis()+90_000
        while(SystemClock.uptimeMillis()<end) {if(condition()) return;SystemClock.sleep(100)}
        fail(message)
    }
    private fun confirmationAction(n:SemanticsNode)=n.config.contains(SemanticsActions.OnClick) &&
        listOf("Confirm developer operation","Confirm Reset","Confirm").any {label(n,it)}
    private fun click(text:String) {
        await("Native action missing: $text") {
            val n=nodes().firstOrNull {(label(it,text) || (text=="Confirm developer operation" && confirmationAction(it))) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
            var success=false
            if(n!=null) inst.runOnMainSync {success=n.config[SemanticsActions.OnClick].action?.invoke()==true}
            success
        }
        if(text=="Cancel") await("Dismissed confirmation must leave the native tree before reopening") {
            app.developerPanel.state.value.confirmation==null && nodes().none(::confirmationAction)
        }
    }
    private fun launch() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-"))
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Shared Menu/Tree/DEV roots") {MenuProbe.enabled && TreePanelDiagnostics.sharedVisible && nodes().any {label(it,"DEV")}}
    }
    // Android's profileInstalled marker can change after APK replacement; it is not a game save.
    private fun rootHashes()=app.filesDir.listFiles()!!.filter {it.isFile &&
        (it.extension=="properties" || it.name in com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles.names)}.associate {it.name to
        MessageDigest.getInstance("SHA-256").digest(if(it.extension=="properties") {
            val properties=java.util.Properties().apply {it.inputStream().use(::load)}
            properties.stringPropertyNames().sorted().joinToString("\n") {key->key+"="+properties.getProperty(key)}.toByteArray()
        } else it.readBytes()).toList()}
    private fun operation(action:DeveloperAction)=runBlocking {
        val c=app.developerPanel;c.request(action);val p=checkNotNull(c.state.value.confirmation);c.confirm(p.token)
        assertTrue(c.state.value.message,c.state.value.message?.contains("completed.")==true)
    }

    @Test fun nativePanelTransitionsConfirmedResetsAndOriginalPreservation()=runBlocking {
        launch();assertFalse(app.developerPanel.state.value.open)
        if(app.developerProfiles.services.value.isTest) {
            app.developerPanel.toggle();operation(DeveloperAction.ReturnPlayer);app.developerPanel.close()
        }
        val original=rootHashes();click("DEV");click("Safe resets")
        click("Use isolated test profile");click("Cancel")
        assertFalse(app.developerProfiles.services.value.isTest)
        click("Use isolated test profile");click("Confirm developer operation")
        await("Clone commit and UI synchronization") {app.developerProfiles.services.value.isTest && !app.developerPanel.state.value.busy}
        assertTrue(app.developerPanel.state.value.message,app.developerPanel.state.value.message!!.contains("completed."))
        val tasks=app.todoTasks;tasks.initialize()
        val task=(tasks.create("Developer reset native probe") as TaskResult.Success).task!!
        tasks.toggleCompletion(task.id)
        val claims=app.productivityRewards.state.value.claimedStageIds
        operation(DeveloperAction.Tasks)
        assertTrue(app.todoTasks.state.value.tasks.isEmpty());assertEquals(claims,app.productivityRewards.state.value.claimedStageIds)
        assertTrue(app.productivityRewards.rewardedTaskIds().contains(task.id))
        val keep=(app.todoTasks.create("Keep task on reward reset") as TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(keep.id)
        operation(DeveloperAction.Rewards)
        assertEquals(1,app.todoTasks.state.value.totalCount);assertFalse(app.productivityRewards.state.value.unlockedPlants.contains(PlantTypes.PomodoroPlant))
        assertEquals(0,app.productivityRewards.state.value.bottle!!.energy)
        app.todoTasks.toggleCompletion(keep.id);app.todoTasks.toggleCompletion(keep.id)
        assertEquals(0,app.productivityRewards.state.value.bottle!!.energy)
        operation(DeveloperAction.All)
        assertTrue(app.todoTasks.state.value.tasks.isEmpty());assertEquals(0,app.productivityRewards.state.value.ivyCapacity)
        assertTrue(app.productivityRewards.state.value.claimedStageIds.isEmpty())
        // 5B revision: a fresh test generation starts with the first gift ready ("1/1"), not with an empty "0/1" stage.
        assertTrue(app.developerProfiles.services.value.delivery.giftPendingNow())
        await("Fresh nourishment UI") {nodes().any {label(it,"1/1")}}
        click("Diagnostics");assertTrue(nodes().any {label(it,"Unified Developer Debug Panel")})
        click("Enter Garden")
        await("Full Space panel") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {label(it,"Unified Developer Debug Panel")}}
        await("One active Full developer action") {nodes().count {label(it,"Close DEV") && it.config.contains(SemanticsActions.OnClick)}==1}
        click("Back to Workspace")
        await("Shared Space panel") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && MenuProbe.enabled && nodes().any {label(it,"Unified Developer Debug Panel")}}
        await("One active Shared developer action") {nodes().count {label(it,"Close DEV") && it.config.contains(SemanticsActions.OnClick)}==1}
        // The only new root-level file is the atomic developer profile pointer.
        assertEquals(original,rootHashes().filterKeys {it in original})
        assertTrue(app.developerProfiles.files.backups.listFiles()!!.all(app.developerProfiles.files::verifyBackup))
        click("Close DEV");assertFalse(app.developerPanel.state.value.open)
        android.util.Log.i("MagicGardenQa","DEV_RESET_NATIVE_PASS active=${app.developerProfiles.services.value.id} backupCount=${app.developerProfiles.files.backups.listFiles()!!.size} controllerNotSimulated=true")
        Unit
    }

    @Test fun separateProcessRestoresTestGenerationAndAccess() {
        launch();val s=app.developerProfiles.services.value
        assertTrue(s.isTest);assertTrue(s.tasks.state.value.tasks.isEmpty())
        assertEquals(0,s.rewards.state.value.ivyCapacity);assertEquals(0,s.rewards.state.value.bottle!!.energy)
        assertFalse(s.rewards.state.value.unlockedPlants.contains(PlantTypes.PomodoroPlant))
        assertFalse(app.developerPanel.state.value.open)
        click("DEV");click("Safe resets")
        await("Reset tools after restart") {nodes().any {label(it,"Reset Test Progress")}}
        click("Close DEV")
        android.util.Log.i("MagicGardenQa","DEV_RESTART_PASS pid=${android.os.Process.myPid()} generation=${s.id} nourishment=0/1")
    }

    private fun fullTrace(step:String) {
        inst.runOnMainSync {
            val windows=WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.map {
                "${it.javaClass.simpleName}:shown=${it.isShown},display=${it.display?.displayId},size=${it.width}x${it.height},token=${it.windowToken},params=${it.layoutParams}"
            }
            android.util.Log.i("MagicGardenQa","DEV_FULL_FLOW step=$step space=${context.getSelfSpaceState()} state=${app.developerPanel.state.value} windows=$windows")
        }
    }
    private fun actionWindow(text:String):View? {
        var found:View?=null
        inst.runOnMainSync {
            fun hasAction(n:SemanticsNode):Boolean=((label(n,text) || (text=="Confirm developer operation" && confirmationAction(n))) && n.config.contains(SemanticsActions.OnClick)) || n.children.any(::hasAction)
            fun hasView(v:View):Boolean=(v is ViewRootForTest && hasAction(v.semanticsOwner.rootSemanticsNode)) ||
                (v is ViewGroup && (0 until v.childCount).any {hasView(v.getChildAt(it))})
            found=WindowInspector.getGlobalWindowViews().firstOrNull {it.isAttachedToWindow && hasView(it)}
        }
        return found
    }
    @Test fun fullSpaceNativeConfirmationAndResetStayInFullSpace()=runBlocking {
        launch()
        if(app.developerProfiles.services.value.isTest) {
            app.developerPanel.toggle();operation(DeveloperAction.ReturnPlayer);app.developerPanel.close()
        }
        click("Enter Garden");await("Full Space navigation") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {label(it,"Back to Workspace")}}
        fullTrace("entered");click("DEV");click("Safe resets");fullTrace("safe-resets")
        val menuRoot=TreePanelDiagnostics.fullMenuRoot;val treeRoot=TreePanelDiagnostics.fullRoot
        val devWindow=actionWindow("Safe resets")
        click("Use isolated test profile")
        await("Full Space confirmation created") {nodes().any(::confirmationAction)}
        assertSame("Confirmation must use the registered Stage DEV canvas",devWindow,actionWindow("Confirm developer operation"))
        assertTrue(nodes().any {label(it,"Developer reset confirmation")})
        assertFalse(nodes().any {label(it,"Reset Test Progress") && it.config.contains(SemanticsActions.OnClick)})
        fullTrace("clone-confirmation")
        assertEquals(SpaceState.FULL_SPACE,context.getSelfSpaceState())
        assertEquals(menuRoot,TreePanelDiagnostics.fullMenuRoot);assertEquals(treeRoot,TreePanelDiagnostics.fullRoot)
        click("Cancel");assertFalse(app.developerProfiles.services.value.isTest)
        click("Use isolated test profile");click("Confirm developer operation")
        await("Full Space isolated profile selected") {app.developerProfiles.services.value.isTest && !app.developerPanel.state.value.busy}
        fullTrace("clone-result")
        val task=(app.todoTasks.create("Full Space reset route") as TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(task.id)
        click("Reset Test Progress")
        await("Full reset confirmation") {nodes().any(::confirmationAction)}
        fullTrace("reset-confirmation");click("Confirm developer operation")
        await("Full reset result") {!app.developerPanel.state.value.busy && app.todoTasks.state.value.tasks.isEmpty() && app.productivityRewards.state.value.bottle?.energy==0}
        fullTrace("reset-result")
        // 5B: a full reset restarts the guide in the new generation; it opens the Magic Tree panel. Skip it
        // through the UI so the refresh checks below see the ordinary panel.
        assertEquals(com.ivory.magicgardenspatial.domain.onboarding.OnboardingFlags.Fresh,app.developerProfiles.services.value.onboarding.state.value)
        click("Skip tour");click("Confirm skip tour")
        // 5B revision: the reset profile has only the Magic Tree; its gift stays claimable after a skip.
        assertTrue(app.developerProfiles.services.value.delivery.giftPendingNow())
        click("Claim Seed");click("Confirm reward")
        assertFalse(app.developerProfiles.services.value.delivery.giftPendingNow())
        assertTrue(app.productivityRewards.state.value.claimedStageIds.isEmpty())
        click("Collapse Magic Tree")
        assertEquals(SpaceState.FULL_SPACE,context.getSelfSpaceState())
        assertEquals(menuRoot,TreePanelDiagnostics.fullMenuRoot);assertEquals(treeRoot,TreePanelDiagnostics.fullRoot)
        assertEquals(0,app.productivityRewards.state.value.ivyCapacity)
        assertFalse(app.productivityRewards.state.value.unlockedPlants.contains(PlantTypes.PomodoroPlant))
        await("Full nourishment refresh") {nodes().any {label(it,"0/1")}}
        assertTrue(app.developerPanel.state.value.message,app.developerPanel.state.value.message!!.contains("completed."))
        val tutorial=(app.todoTasks.create("Full Space tutorial refresh") as TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(tutorial.id)
        click("Magic Tree compact nourishment")
        click("Claim Seed")
        await("Full claim refresh") {PlantTypes.PomodoroPlant in app.productivityRewards.state.value.unlockedPlants && nodes().any {label(it,"0/2")}}
        val claimed=app.productivityRewards.state.value.claimedStageIds
        click("Reset Tasks");click("Confirm developer operation")
        await("Full Tasks reset preserves claims") {!app.developerPanel.state.value.busy && app.todoTasks.state.value.tasks.isEmpty()}
        assertEquals(claimed,app.productivityRewards.state.value.claimedStageIds)
        val retained=(app.todoTasks.create("Full Space retained task") as TaskResult.Success).task!!
        app.todoTasks.toggleCompletion(retained.id)
        click("Reset Tutorial & Rewards");click("Confirm developer operation")
        await("Full Rewards reset preserves tasks") {!app.developerPanel.state.value.busy && app.productivityRewards.state.value.claimedStageIds.isEmpty()}
        assertEquals(1,app.todoTasks.state.value.totalCount)
        app.todoTasks.toggleCompletion(retained.id);app.todoTasks.toggleCompletion(retained.id)
        assertEquals(0,app.productivityRewards.state.value.bottle!!.energy)
        click("Reset Test Progress");click("Confirm developer operation")
        await("Final Full reset") {!app.developerPanel.state.value.busy && app.todoTasks.state.value.tasks.isEmpty()}
        assertEquals(SpaceState.FULL_SPACE,context.getSelfSpaceState())
        assertEquals(menuRoot,TreePanelDiagnostics.fullMenuRoot);assertEquals(treeRoot,TreePanelDiagnostics.fullRoot)
        click("Close DEV");click("DEV")
        click("Back to Workspace");await("Shared restoration") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && MenuProbe.enabled}
        click("Safe resets");click("Reset Test Progress");click("Cancel")
        click("Close DEV")
        android.util.Log.i("MagicGardenQa","DEV_FULL_RESET_PASS pid=${android.os.Process.myPid()} generation=${app.developerProfiles.services.value.id}")
        Unit
    }

    @Test fun fullSpaceAccessAndConfirmationAfterSeparateProcessRestart() {
        launch();val generation=app.developerProfiles.services.value.id
        assertTrue(app.developerProfiles.services.value.isTest)
        assertTrue(app.todoTasks.state.value.tasks.isEmpty())
        assertEquals(0,app.productivityRewards.state.value.bottle!!.energy)
        assertFalse(app.developerPanel.state.value.open)
        click("Enter Garden");await("Full Space after restart") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {label(it,"Back to Workspace")}}
        click("DEV");click("Safe resets");click("Reset Test Progress")
        await("Full confirmation after restart") {nodes().any {label(it,"Developer reset confirmation")}}
        click("Cancel");assertEquals(generation,app.developerProfiles.services.value.id)
        click("Close DEV");click("DEV")
        click("Back to Workspace");await("Shared after Full restart probe") {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && MenuProbe.enabled}
        click("Close DEV")
        android.util.Log.i("MagicGardenQa","DEV_FULL_RESTART_PASS pid=${android.os.Process.myPid()} generation=$generation")
    }

    @Test fun fullSpaceConfirmationMeasuredBoundsAndCapture() {
        launch()
        if(!app.developerProfiles.services.value.isTest) {
            app.developerPanel.toggle();operation(DeveloperAction.CreateTest);app.developerPanel.close()
        }
        click("Enter Garden");await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {label(it,"Back to Workspace")}}
        click("DEV");click("Safe resets");click("Reset Tutorial & Rewards")
        await("Confirmation layout") {nodes().any {label(it,"Developer reset confirmation")}}
        SystemClock.sleep(1000)
        val card=nodes().first {label(it,"Developer reset confirmation")}.boundsInRoot
        val cancel=nodes().first {label(it,"Cancel") && it.config.contains(SemanticsActions.OnClick)}.boundsInRoot
        val confirm=nodes().first {it.config.contains(SemanticsActions.OnClick) && (label(it,"Confirm Reset") || label(it,"Confirm developer operation"))}.boundsInRoot
        val density=context.resources.displayMetrics.density
        android.util.Log.i("MagicGardenQa","DEV_CONFIRM_CAPTURE_READY pid=${android.os.Process.myPid()} density=$density card=$card cancel=$cancel confirm=$confirm")
        if(InstrumentationRegistry.getArguments().getString("devCapture")=="true") SystemClock.sleep(60_000)
        assertTrue("Compact card height: $card",card.height<=520*density+1)
        assertTrue("Compact card width: $card",card.width<=640*density+1)
        for(button in listOf(cancel,confirm)) {
            assertTrue("Button must have a visible measured area: $button",button.width>0 && button.height>0)
            assertTrue("Button outside card: $button / $card",button.left>=card.left && button.right<=card.right && button.top>=card.top && button.bottom<=card.bottom)
        }
        val profile=app.developerProfiles.services.value.id
        click("Cancel");assertEquals(profile,app.developerProfiles.services.value.id)
        click("Close DEV");click("Back to Workspace")
        android.util.Log.i("MagicGardenQa","DEV_CONFIRM_LAYOUT_PASS pid=${android.os.Process.myPid()}")
    }

    @Test fun longDescriptionKeepsBothNativeActionsInsideCompactCard() {
        launch();click("Enter Garden")
        await("Full Space") {context.getSelfSpaceState()==SpaceState.FULL_SPACE && nodes().any {label(it,"Back to Workspace")}}
        click("DEV");click("Safe resets")
        val window=checkNotNull(actionWindow("Safe resets"))
        val host=checkNotNull(window.findViewById<ViewGroup>(android.R.id.content))
        val density=host.resources.displayMetrics.density
        var holder:FrameLayout?=null;var compose:ComposeView?=null;var cancelled=0;var confirmed=0
        var fixtureOwner:FixtureOwner?=null
        try {
            inst.runOnMainSync {
                fixtureOwner=FixtureOwner().also {it.registry.currentState=Lifecycle.State.RESUMED}
                holder=FrameLayout(host.context).apply {
                    setViewTreeLifecycleOwner(fixtureOwner);setViewTreeSavedStateRegistryOwner(fixtureOwner)
                }
                compose=ComposeView(host.context).apply {setContent {com.pico.spatial.ui.design.PicoTheme {
                    Box(Modifier.fillMaxSize().padding(top=24.dp),contentAlignment=Alignment.TopCenter) {
                        com.ivory.magicgardenspatial.ui.developer.components.DeveloperConfirmationCard(
                            DeveloperAction.Rewards,onCancel={cancelled++},onConfirm={confirmed++},
                            descriptionOverride="Long preservation and reset explanation. ".repeat(120))
                    }
                }}}
                holder!!.addView(compose,FrameLayout.LayoutParams((760*density).toInt(),(900*density).toInt()))
                host.addView(holder,ViewGroup.LayoutParams((760*density).toInt(),(900*density).toInt()))
            }
            await("Long-description card") {nodes(compose).any {label(it,"Developer reset confirmation")}}
            val all=nodes(compose)
            val card=all.first {label(it,"Developer reset confirmation")}.boundsInRoot
            assertTrue(card.height<=520*density+1);assertTrue(card.width<=640*density+1)
            assertTrue(all.any {it.config.contains(SemanticsActions.ScrollBy)})
            for(text in listOf("Cancel","Confirm Reset")) {
                val action=all.first {label(it,text) && it.config.contains(SemanticsActions.OnClick)}
                val bounds=action.boundsInRoot
                assertTrue(bounds.height>=72*density-1)
                assertTrue(bounds.left>=card.left && bounds.right<=card.right && bounds.top>=card.top && bounds.bottom<=card.bottom)
                inst.runOnMainSync {assertTrue(action.config[SemanticsActions.OnClick].action!!.invoke())}
            }
            assertEquals(1,cancelled);assertEquals(1,confirmed)
            android.util.Log.i("MagicGardenQa","DEV_CONFIRM_LONG_TEXT_PASS card=$card density=$density")
        } finally {
            inst.runOnMainSync {compose?.disposeComposition();holder?.let(host::removeView);fixtureOwner?.registry?.currentState=Lifecycle.State.DESTROYED}
        }
        click("Close DEV");click("Back to Workspace")
    }
}
