package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.PanelGrabBar
import com.ivory.magicgardenspatial.content.SharedArrivalSeen
import com.ivory.magicgardenspatial.domain.model.PanelHover
import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.domain.model.SpatialObjectType
import com.ivory.magicgardenspatial.domain.progression.PlantReward
import com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult
import com.ivory.magicgardenspatial.domain.progression.PlantTypes
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.ivory.magicgardenspatial.ui.hud.MainHudLayout
import com.ivory.magicgardenspatial.ui.hud.SystemMenuCopy
import com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics
import com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics
import com.pico.spatial.core.container.*
import com.ivory.magicgardenspatial.content.GardenArrivalDiagnostics

import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * v1.1 review round 2, on an isolated new profile: one system button per space in place of the menu, its
 * compact menu, saved position and Reset layout; drag bars shown only with their panel and faded by hover;
 * the red dot after a confirmed Inventory reward; the Workspace grow-in. Semantics and native state only:
 * nothing here proves how it looks.
 */
@RunWith(AndroidJUnit4::class)
class SystemMenuInstrumentedTest {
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
    private fun matches(node:SemanticsNode,label:String)=node.config.getOrElse(SemanticsProperties.Text) {emptyList()}.any {it.text==label} ||
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label)==true
    private fun shown(label:String)=nodes().any {matches(it,label)}
    private fun enabled(label:String)=nodes().any {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
    private fun state()="entries=${SystemMenuDiagnostics.entries.mapValues {(_,e) -> "shown=${e.shown()} open=${e.open()} menu=${e.menuShown()} at=${e.position()} dot=${e.dot()}"}} " +
        "bars=${main {PanelGrabBar.bars().mapValues {(_,b) -> "${b.shown}:${b.revealed}"}}} hover=${PanelHover.proven}"
    private fun await(message:String,timeoutMs:Long=60_000,condition:()->Boolean) {
        val until=SystemClock.uptimeMillis()+timeoutMs
        while(SystemClock.uptimeMillis()<until) {if(condition()) return;SystemClock.sleep(50)}
        fail("$message; ${state()}")
    }
    private fun click(label:String)=await("Missing enabled $label") {
        var clicked=false
        val node=nodes().firstOrNull {matches(it,label) && it.config.contains(SemanticsActions.OnClick) && !it.config.contains(SemanticsProperties.Disabled)}
        if(node!=null) inst.runOnMainSync {clicked=node.config[SemanticsActions.OnClick].action?.invoke()==true}
        clicked
    }
    /** The buttons (clickable nodes) whose label or description is one of [labels]: label to (width, height) in pixels. */
    private fun buttons(labels:List<String>)=labels.associateWith {label ->
        nodes().first {matches(it,label) && it.config.contains(SemanticsActions.OnClick)}.size.let {it.width to it.height}}
    /** Every button label in the open windows is laid out on one line and fits the width it may use. */
    private fun oneLine(labels:List<String>) {
        val seen=mutableSetOf<String>()
        main {
            for(node in nodesOnMain()) {
                val results=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
                val r=results.firstOrNull() ?: continue
                val text=r.layoutInput.text.text
                if(text !in labels) continue
                seen+=text
                assertEquals("'$text' is on one line",1,r.lineCount)
                assertFalse("'$text' may not wrap",r.layoutInput.softWrap)
                assertTrue("'$text' fits: needs ${r.multiParagraph.maxIntrinsicWidth} of ${r.layoutInput.constraints.maxWidth}",r.multiParagraph.maxIntrinsicWidth<=r.layoutInput.constraints.maxWidth+0.5f)
            }
        }
        assertEquals("labels measured",labels.toSet(),seen)
    }
    private fun nodesOnMain():List<SemanticsNode> {
        val result=mutableListOf<SemanticsNode>()
        fun tree(node:SemanticsNode) {result+=node;node.children.forEach(::tree)}
        fun view(v:View) {
            if(v is ViewRootForTest) tree(v.semanticsOwner.unmergedRootSemanticsNode)
            if(v is ViewGroup) for(i in 0 until v.childCount) view(v.getChildAt(i))
        }
        WindowInspector.getGlobalWindowViews().filter {it.isAttachedToWindow}.forEach(::view)
        return result
    }
    private fun openSettings() {
        if(!shown(SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION)) click(SystemMenuCopy.SETTINGS_DESCRIPTION)
        await("The settings page did not open") {enabled(SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION) && enabled(MainHudLayout.RESET_DESCRIPTION)}
    }
    private fun closeSettings() {
        click(SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION)
        await("The settings page did not close") {!shown(SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION) && shown(SystemMenuCopy.SETTINGS_DESCRIPTION)}
    }
    private fun <T> main(block:()->T):T {var value:T?=null;inst.runOnMainSync {value=block()};@Suppress("UNCHECKED_CAST") return value as T}
    private fun log(text:String)=android.util.Log.i("MagicGardenQa","SYSTEM_MENU_TEST $text")
    private fun entry(space:String)=SystemMenuDiagnostics.entries[space]
    /** A tap on the button's native target, as the controller ray makes it. */
    private fun tap(space:String) {SystemClock.sleep(450);main {entry(space)!!.tap()}}

    @Before fun unpin() {SystemMenuDiagnostics.pinOpen=false;PanelHover.reset()}
    @After fun restore() {PanelHover.reset()}

    @Test fun systemButtonOpensTheMenuMovesIsSavedAndBarsFollowTheirPanels() {
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath+"/ui-qa-new-")) {"Refuse to test against player saves"}
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)

        // ---- Workspace: only the button; no menu, no separate DEV button.
        await("No Workspace system button",120_000) {entry("Shared")?.let {it.shown() && it.native() && it.position()!=null}==true}
        val shared=entry("Shared")!!
        assertFalse("The menu is closed at rest",shared.open() || shared.menuShown())
        assertFalse(shown("Enter Garden"));assertFalse(shown("Magic Garden Main Menu"));assertFalse(shown(SystemMenuCopy.DEV_OPEN))
        assertTrue(shown(SystemMenuCopy.OPEN_DESCRIPTION))
        assertFalse("No red dot without a new item",shared.dot() || shown(SystemMenuCopy.NEW_ITEM_DESCRIPTION))

        // ---- Workspace grow-in: the Magic Tree (the only plant of a new profile) grew in once and rests at full size.
        val arrival=GardenArrivalDiagnostics
        val magic="Shared:"+SpatialObjectType.MAGIC_TREE.name
        await("The Workspace Magic Tree did not grow in") {arrival.prepared.containsKey(magic) && arrival.finished.containsKey(magic) && magic !in arrival.arriving}
        assertEquals(1f,arrival.restScale[magic]!!,0.0001f)
        assertEquals(1,arrival.prepared[magic]!!.get())
        assertTrue(SharedArrivalSeen.count>=1)
        log("sharedArrival finished=${arrival.finished[magic]} confirmed=${arrival.confirmed[magic]?.get()}")

        // ---- A tap opens the compact menu; a second tap closes it.
        tap("Shared")
        await("The menu did not open") {shared.open() && shared.menuShown() && enabled("Enter Garden")}
        assertTrue(shown("Magic Garden Main Menu"))
        // ---- v1.1 main page: two primary buttons of exactly one size side by side, a gear, nothing else. No On/Off toggle.
        assertTrue(enabled("Immersive Garden"));assertTrue(enabled(SystemMenuCopy.SETTINGS_DESCRIPTION))
        assertFalse(shown("Reset layout"));assertFalse(shown("Immersive Garden: Off") || shown("Immersive Garden: On"))
        assertFalse(nodes().any {n -> listOf("Sound: On","Sound: Off","Music: On","Music: Off").any {matches(n,it)}})
        assertFalse("No Inventory entry in the Workspace",shown(SystemMenuCopy.INVENTORY))
        fun places(labels:List<String>)=labels.map {label -> nodes().first {matches(it,label) && it.config.contains(SemanticsActions.OnClick)}.positionInRoot}
        buttons(listOf("Enter Garden","Immersive Garden")).let {sizes ->
            log("main page sizes=$sizes");assertEquals("one size",1,sizes.values.toSet().size)}
        places(listOf("Enter Garden","Immersive Garden")).let {(a,b) -> assertEquals("side by side",a.y,b.y,0.5f);assertTrue(a.x<b.x)}
        oneLine(listOf("Enter Garden","Immersive Garden"))
        assertFalse("The choice is not saved",File(app.filesDir,"immersive-garden-v1.properties").exists())
        // ---- The settings page behind the gear: Sound, Music, Language, Reset layout, DEV (debug), Close; one size, one line.
        openSettings()
        assertFalse("The settings page replaces the main page",shown("Enter Garden"))
        assertEquals("DEV entry only in debug builds",app.developerProfiles.debugBuild,enabled(SystemMenuCopy.DEV_OPEN))
        fun soundLabel()=listOf("Sound: On","Sound: Off","音效：开","音效：关").first(::shown)
        fun musicLabel()=listOf("Music: On","Music: Off","音乐：开","音乐：关").first(::shown)
        fun settingsLabels()=listOf(soundLabel(),musicLabel(),com.ivory.magicgardenspatial.platform.AppLanguage.choice.label.text(),MainHudLayout.RESET_LABEL,SystemMenuCopy.CLOSE)+
            (if(app.developerProfiles.debugBuild) listOf(SystemMenuCopy.DEV_OPEN) else emptyList())
        for(choice in listOf(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.English,com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.Chinese,com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.System)) {
            main {com.ivory.magicgardenspatial.platform.AppLanguage.set(choice)}
            await("Language $choice not shown") {shown(choice.label.text())}
            SystemClock.sleep(300)
            val labels=settingsLabels()
            val sizes=buttons(labels)
            log("settings $choice sizes=$sizes")
            assertEquals("every settings button has one size: $sizes",1,sizes.values.toSet().size)
            oneLine(labels)
        }
        // The main page's labels in Chinese, then back.
        closeSettings()
        main {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.Chinese)}
        await("Chinese main page") {shown("进入花园") && shown("沉浸花园") && shown("魔法花园")}
        SystemClock.sleep(300)
        oneLine(listOf("进入花园","沉浸花园"));assertEquals(1,buttons(listOf("进入花园","沉浸花园")).values.toSet().size)
        main {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.System)}
        await("English main page") {enabled("Enter Garden")}
        val button=shared.position()!!;val menu=shared.menuCentre()!!
        assertTrue("The menu must not cover its button",kotlin.math.abs(menu.y-button.y)>0.05f)
        tap("Shared")
        await("The menu did not close") {!shared.open() && !shared.menuShown() && !shown("Enter Garden")}

        // ---- A grab moves the button; the place is saved in its own new file. The old menu file is not written.
        val oldMenu=File(app.filesDir,"main-hud-layout-v1.properties");val oldBytes=oldMenu.takeIf {it.exists()}?.readBytes()
        val before=shared.position()!!
        main {shared.dragBy(PotVector(-0.06f,-0.04f,0f))}
        val moved=shared.position()!!
        assertNotEquals(before,moved)
        await("The button position was not saved") {app.systemButtonShared.state.value.transform?.position==moved}
        await("No position file") {File(app.filesDir,"system-button-shared-v1.properties").exists()}
        assertArrayEquals(oldBytes,oldMenu.takeIf {it.exists()}?.readBytes())
        log("moved from=$before to=$moved")

        // ---- Drag bars: there only with their panel; all visible until the device proves it reports hover.
        SystemClock.sleep(600)
        val bars=main {PanelGrabBar.bars()}
        val live=bars.filterValues {main {it.shown}}
        log("bars shown=${live.keys} all=${bars.keys}")
        // 1.1.0 last round: plant panels have no drag bar in the Workspace either (it was "the open Magic Tree panel has
        // its bar"). The hover rule below is checked on a bar only when one is shown here (the reward popup's); the
        // rule itself is covered by the JVM tests of PanelHover.
        assertTrue("A plant panel has a drag bar in the Workspace: ${live.keys}",live.keys.none {"Magic" in it || "Todo" in it || "Timer" in it})
        assertTrue("A hidden panel has no bar: ${live.keys}",live.keys.none {"Popup" in it})
        if(live.isNotEmpty()) {
            for((name,bar) in bars) assertEquals("mark of $name",if(name in live) 1f else 0f,main {bar.revealed},0.001f)
            // Once a hover is seen, a bar shows only while its own panel is pointed at.
            val key=live.values.first().hoverKey
            PanelHover.moved("Shared:Elsewhere",false,SystemClock.uptimeMillis())
            await("The bar did not fade out without the ray on its panel") {live.values.all {main {it.revealed}==0f}}
            assertTrue("The bar itself stays a grab target",live.values.all {main {it.shown}})
            PanelHover.moved(key,false,SystemClock.uptimeMillis())
            await("The bar did not fade in under the ray") {live.values.first {it.hoverKey==key}.let {main {it.revealed}}==1f}
            PanelHover.left(key,SystemClock.uptimeMillis())
            await("The bar did not fade out after the ray left",PanelHover.LINGER_MS+5_000) {live.values.first {it.hoverKey==key}.let {main {it.revealed}}==0f}
            PanelHover.reset()
            await("Bars did not return without hover reports") {live.values.all {main {it.revealed}==1f}}
        } else log("no drag bar is shown in the Workspace: the hover fade is not exercised here")

        // ---- Reset layout returns the button to its default place and saves that.
        tap("Shared");await("Menu for reset") {shared.menuShown() && (enabled(SystemMenuCopy.SETTINGS_DESCRIPTION) || enabled("Reset layout"))}
        openSettings()
        click("Reset layout")
        await("The button did not return") {shared.position()==before && app.systemButtonShared.state.value.transform?.position==before}

        // ---- The garden: its own button; the menu holds Back to Workspace. No tool bar at rest.
        if(shown(SystemMenuCopy.SETTINGS_CLOSE_DESCRIPTION)) closeSettings()
        click("Enter Garden")
        await("Full Space navigation",120_000) {context.getSelfSpaceState()==SpaceState.FULL_SPACE && entry("Full")?.let {it.shown() && it.native()}==true}
        val full=entry("Full")!!
        assertFalse(full.open() || full.menuShown());assertFalse(shown("Back to Workspace"))
        await("Plants did not arrive",150_000) {arrival.prepared.containsKey(SpatialObjectType.MAGIC_TREE.name) && arrival.arriving.none {name -> ":" !in name}}
        assertFalse("No tool bar at rest",GardenDecorDiagnostics.toolsShown || shown("Garden tools"))
        tap("Full")
        await("The garden menu did not open") {full.open() && full.menuShown() && enabled("Back to Workspace")}
        assertEquals("The Inventory entry follows its rule",GardenDecorDiagnostics.barShown,shown(SystemMenuCopy.INVENTORY))
        // v1.1 garden menu: Back to Workspace and the switch to the other garden, one size; the same gear.
        assertTrue(enabled(SystemMenuCopy.SWITCH_DESCRIPTION));assertTrue(shown("Immersive Garden"));assertFalse(shown("Room Garden"))
        assertEquals(1,buttons(listOf("Back to Workspace",SystemMenuCopy.SWITCH_DESCRIPTION)).values.toSet().size)
        oneLine(listOf("Back to Workspace","Immersive Garden"))
        main {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.Chinese)}
        await("Chinese garden menu") {shown("返回工作区") && shown("沉浸花园")}
        SystemClock.sleep(300);oneLine(listOf("返回工作区","沉浸花园"))
        main {com.ivory.magicgardenspatial.platform.AppLanguage.set(com.ivory.magicgardenspatial.domain.text.AppLanguageChoice.System)}
        await("English garden menu") {enabled("Back to Workspace")}
        openSettings()
        assertEquals(app.developerProfiles.debugBuild,enabled(SystemMenuCopy.DEV_OPEN))
        closeSettings()
        val fullBefore=full.position()!!
        tap("Full");await("Garden menu did not close") {!full.menuShown()}
        main {full.dragBy(PotVector(0.10f,0.05f,0f))}
        await("Garden button position was not saved") {full.position()!=fullBefore && app.systemButtonFull.state.value.transform?.position==full.position()}
        assertEquals("Each space keeps its own place",before,app.systemButtonShared.state.value.transform?.position)

        // ---- Red dot: after the popup of an Inventory reward is confirmed, until the Inventory is opened.
        // A display-only notice: the ledger is not written and nothing is unlocked by it.
        val delivery=app.developerProfiles.services.value.delivery
        val ledger=app.developerProfiles.services.value.rewards.state.value
        delivery.finish(PlantRewardClaimResult.Granted("system-menu-test",listOf(PlantReward.UnlockPlant(PlantTypes.MushroomCluster),PlantReward.GrantSeeds(PlantTypes.MushroomCluster,2))),0)
        val notice=delivery.state.value.notices.last()
        assertFalse("No dot before Confirm",full.dot())
        delivery.confirm(notice.id)
        await("No red dot on the button") {full.dot() && shown(SystemMenuCopy.NEW_ITEM_DESCRIPTION)}
        delivery.inventoryOpened()
        // A decoration's dot stays until its slot is opened (only marked when the profile has the Inventory).
        delivery.slotOpened(com.ivory.magicgardenspatial.domain.decor.DecorType.MushroomCluster)
        await("The dot stayed after the Inventory and the slot were opened") {!full.dot()}
        delivery.inventoryClosed()
        assertSame(ledger,app.developerProfiles.services.value.rewards.state.value)

        tap("Full");await("Menu for leaving") {enabled("Back to Workspace")}
        click("Back to Workspace")
        await("Shared restoration",120_000) {context.getSelfSpaceState()==SpaceState.SHARED_SPACE && entry("Shared")?.shown()==true}
        assertEquals("The Workspace button kept its place",before,entry("Shared")!!.position())
        assertEquals("A plant grows in once per app run",1,arrival.prepared[magic]!!.get())
        log("done ${state()}")
    }
}
