package com.ivory.magicgardenspatial

import android.accessibilityservice.AccessibilityServiceInfo
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.timer.*
import com.ivory.magicgardenspatial.ui.timer.*
import com.ivory.magicgardenspatial.ui.timer.components.*
import com.pico.spatial.ui.design.PicoTheme
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.data.repository.FileTodoTaskRepository
import com.ivory.magicgardenspatial.ui.todo.*
import kotlinx.coroutines.runBlocking
import java.util.UUID
import android.os.Bundle

/** Native SpatialUI control integration fixture, isolated from player tasks and transforms. */
@RunWith(AndroidJUnit4::class)
class TodoPanelInstrumentedTest {
    @Test fun nativeTextEntryCrudCompactAndInactiveHosts() {
        val inst=InstrumentationRegistry.getInstrumentation()
        val app=inst.targetContext
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        inst.waitForIdleSync()
        var host: ViewGroup?=null
        val until=SystemClock.uptimeMillis()+30_000
        while(host==null && SystemClock.uptimeMillis()<until) {
            inst.runOnMainSync {
                host=WindowInspector.getGlobalWindowViews().filter { it.isShown && it.isAttachedToWindow && it.width>=1520 && it.height>=1040 }
                    .mapNotNull { it.findViewById<ViewGroup>(android.R.id.content) }.firstOrNull()
            }
            if(host==null) SystemClock.sleep(50)
        }
        assertNotNull(host)

        val directory=java.io.File(app.cacheDir,"todo-ui-${UUID.randomUUID()}").apply { mkdirs() }
        val store=TodoTaskStore(FileTodoTaskRepository(java.io.File(directory,"tasks")))
        runBlocking { store.initialize() }
        val controller=TodoPanelController(store)
        val expanded=mutableStateOf(true)
        val active=mutableStateOf(true)
        var holder: FrameLayout?=null; var view: ComposeView?=null
        try {
            inst.runOnMainSync {
                val density=host!!.resources.displayMetrics.density
                holder=FrameLayout(host!!.context).apply {
                    contentDescription="To-Do UI fixture"
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                }
                view=ComposeView(host!!.context).apply {
                    setContent { PicoTheme {
                        TodoPanelBinding(controller,expanded.value,active.value,
                            onCollapse={expanded.value=false},onExpand={expanded.value=true})
                    } }
                }
                holder!!.addView(view,FrameLayout.LayoutParams((760*density).toInt(),(640*density).toInt()))
                host!!.addView(holder,ViewGroup.LayoutParams((760*density).toInt(),(640*density).toInt()))
            }
            val automation=inst.uiAutomation
            automation.serviceInfo=automation.serviceInfo.apply {
                flags=flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo)->Boolean): AccessibilityNodeInfo? {
                node ?: return null
                if(matches(node)) return node
                for(i in 0 until node.childCount) find(node.getChild(i),matches)?.let { return it }
                return null
            }
            fun fixture(): AccessibilityNodeInfo {
                inst.waitForIdleSync(); SystemClock.sleep(120)
                val deadline=SystemClock.uptimeMillis()+3000
                while(SystemClock.uptimeMillis()<deadline) {
                    // PICO virtual-display accessibility events may leave old nodes cached.
                    // Public API 34+, project minSdk 35; this only refreshes test-side inspection.
                    automation.clearCache()
                    val displays=automation.windowsOnAllDisplays
                    for(i in 0 until displays.size()) for(window in displays.valueAt(i))
                        find(window.root) { it.contentDescription?.toString()=="To-Do UI fixture" }?.let { return it }
                    SystemClock.sleep(100)
                }
                throw AssertionError("Fixture missing")
            }
            fun label(text: String): AccessibilityNodeInfo {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    val root=fixture()
                    // Clickable compact charm merges caption/countdown into one accessibility node.
                    val node=find(root) {
                        val value=it.text?.toString() ?: ""
                        value==text || it.contentDescription?.toString()==text ||
                            ((text.contains(":") || text=="Complete") && value.contains(text))
                    }
                    if(node!=null) {
                        val bounds=Rect().also { node.getBoundsInScreen(it) }
                        val frame=Rect().also { root.getBoundsInScreen(it) }
                        assertTrue("Clipped/empty "+text,bounds.width()>0 && bounds.height()>0 && frame.contains(bounds))
                        return node
                    }
                    SystemClock.sleep(100)
                }
                val dump=StringBuilder()
                fun dumpNode(node: AccessibilityNodeInfo?, depth: Int) {
                    if(node==null) return
                    dump.append(" ".repeat(depth)).append("text=").append(node.text)
                        .append(" description=").append(node.contentDescription).append(" clickable=").append(node.isClickable).append("\n")
                    for(i in 0 until node.childCount) dumpNode(node.getChild(i),depth+1)
                }
                dumpNode(fixture(),0)
                java.io.File(app.getExternalFilesDir(null),"2d2-session-hierarchy.txt").writeText(dump.toString())
                throw AssertionError("Missing: "+text+" snapshot="+store.state.value+" expanded="+expanded.value+" hierarchy="+dump)
            }
            fun click(text: String) {
                val deadline=SystemClock.uptimeMillis()+6000
                while(SystemClock.uptimeMillis()<deadline) {
                    var node=label(text)
                    while(!node.isClickable && node.parent!=null) node=node.parent
                    if(node.isClickable && node.isEnabled) {
                        assertTrue(text+" click failed",node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        inst.waitForIdleSync()
                        return
                    }
                    SystemClock.sleep(100)
                }
                throw AssertionError(text+" must be enabled; snapshot="+store.state.value)
            }

            fun enter(text: String) {
                val field=find(label("Task title")) { it.isEditable } ?: find(fixture()) { it.isEditable } ?: error("No native editor descendant")
                assertTrue("Native editable field missing",field.isEditable)
                val args=Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text) }
                assertTrue("Native text entry rejected",field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,args))
                inst.waitForIdleSync()
                val until=SystemClock.uptimeMillis()+3000
                while(controller.editor.value.draft!=text && SystemClock.uptimeMillis()<until) SystemClock.sleep(50)
                assertEquals(text,controller.editor.value.draft)
            }
            fun awaitTasks(count: Int) {
                val until=SystemClock.uptimeMillis()+4000
                while((store.state.value.totalCount!=count || controller.editor.value.busy) && SystemClock.uptimeMillis()<until) SystemClock.sleep(50)
                assertEquals(count,store.state.value.totalCount)
                inst.waitForIdleSync()
            }
            // QA round 2: measure the field as actually drawn. Returns (dominant fill, darkest pixel) inside the field.
            fun luminance(c: Int): Double {
                fun lin(v: Int): Double { val f=v/255.0; return if(f<=0.04045) f/12.92 else Math.pow((f+0.055)/1.055,2.4) }
                return 0.2126*lin(android.graphics.Color.red(c))+0.7152*lin(android.graphics.Color.green(c))+0.0722*lin(android.graphics.Color.blue(c))
            }
            fun contrast(a: Int,b: Int): Double { val x=luminance(a); val y=luminance(b); return (maxOf(x,y)+0.05)/(minOf(x,y)+0.05) }
            fun fieldPixels(tag: String): Pair<Int,Int> {
                inst.waitForIdleSync(); SystemClock.sleep(400)
                val bounds=Rect().also { label("Task title").getBoundsInScreen(it) }
                var fill=0; var darkest=0
                inst.runOnMainSync {
                    val origin=IntArray(2).also { view!!.getLocationOnScreen(it) }
                    val bitmap=android.graphics.Bitmap.createBitmap(view!!.width,view!!.height,android.graphics.Bitmap.Config.ARGB_8888)
                    view!!.draw(android.graphics.Canvas(bitmap))
                    val counts=HashMap<Int,Int>(); var dark=android.graphics.Color.WHITE
                    val inset=10
                    for(y in (bounds.top-origin[1]+inset) until (bounds.bottom-origin[1]-inset) step 2)
                        for(x in (bounds.left-origin[0]+inset) until (bounds.right-origin[0]-inset) step 2) {
                            if(x<0 || y<0 || x>=bitmap.width || y>=bitmap.height) continue
                            val c=bitmap.getPixel(x,y)
                            val key=c and 0xFFF8F8F8.toInt()
                            counts[key]=(counts[key] ?: 0)+1
                            if(android.graphics.Color.alpha(c)==255 && luminance(c)<luminance(dark)) dark=c
                        }
                    fill=counts.maxByOrNull { it.value }?.key ?: 0; darkest=dark
                    bitmap.recycle()
                }
                android.util.Log.i("MagicGardenQa","TODO_FIELD_PIXELS state=$tag fill=#${Integer.toHexString(fill)} darkest=#${Integer.toHexString(darkest)} contrast=${contrast(fill,darkest)}")
                return fill to darkest
            }
            fun assertYellow(tag: String,fill: Int) {
                assertEquals("$tag field fill is opaque",255,android.graphics.Color.alpha(fill))
                val gold=0xFFEFCB80.toInt()
                assertTrue("$tag field fill #${Integer.toHexString(fill)} must be the yellow field colour",
                    Math.abs(android.graphics.Color.red(fill)-android.graphics.Color.red(gold))<=24 &&
                    Math.abs(android.graphics.Color.green(fill)-android.graphics.Color.green(gold))<=24 &&
                    Math.abs(android.graphics.Color.blue(fill)-android.graphics.Color.blue(gold))<=24)
            }
            label("To-Do Tree"); label("0 tasks left")
            // Resting field with its placeholder: yellow fill, dark placeholder.
            fieldPixels("rest-placeholder").let { (fill,darkest) -> assertYellow("rest",fill)
                assertTrue("placeholder must be dark on the yellow field",contrast(fill,darkest)>=3.0 && luminance(darkest)<luminance(fill)) }
            label("A little space for what matters. Try one:")
            enter(" "); click("Add task"); label("Title must contain 1–200 nonblank characters")
            enter("")
            val nativeEditor=find(fixture()) { it.isEditable }!!
            assertTrue(nativeEditor.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            nativeEditor.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            inst.waitForIdleSync()
            automation.executeShellCommand("input -d ${host!!.display.displayId} text EmulatorInput").use { descriptor ->
                java.io.FileInputStream(descriptor.fileDescriptor).use { it.readBytes() }
            }
            val typingUntil=SystemClock.uptimeMillis()+4000
            while(controller.editor.value.draft!="EmulatorInput" && SystemClock.uptimeMillis()<typingUntil) SystemClock.sleep(100)
            assertEquals("Android emulator keyboard text entry", "EmulatorInput",controller.editor.value.draft)
            // Focused field with typed text: still yellow, text dark with at least 4.5:1 against the drawn fill.
            fieldPixels("focused-text").let { (fill,darkest) -> assertYellow("focused",fill)
                assertTrue("typed text contrast ${contrast(fill,darkest)} on the drawn field must be >=4.5",contrast(fill,darkest)>=4.5) }
            enter("First task"); click("Add task"); awaitTasks(1)
            val first=store.state.value.tasks.single()
            label("1 task left")
            click("Edit task ${first.id}"); enter("Edited task"); click("Save title"); label("Edited task")
            assertEquals(first.createdAtMillis,store.state.value.tasks.single().createdAtMillis)
            val treeGate=TomatoTapGate()
            fun treeClick() { inst.runOnMainSync {
                treeGate.begin(); expanded.value=TodoTreeTapPolicy.treeTap(expanded.value,treeGate)
            } }
            repeat(3) {
                treeClick(); label("1 left")
                treeClick(); label("Edited task")
            }
            inst.runOnMainSync {
                treeGate.begin(); treeGate.dragRecognized()
                expanded.value=TodoTreeTapPolicy.treeTap(expanded.value,treeGate)
            }
            label("Edited task")
            enter("Pending draft")
            click("Collapse To-Do Tree"); label("1 left"); click("Open To-Do Tree")
            assertEquals("Pending draft",controller.editor.value.draft)
            label("Edited task")
            inst.runOnMainSync { active.value=false }
            inst.waitForIdleSync(); SystemClock.sleep(300)
            val hiddenUntil=SystemClock.uptimeMillis()+6000
            while(find(fixture()) { it.isEditable }!=null && SystemClock.uptimeMillis()<hiddenUntil) SystemClock.sleep(150)
            assertNull("Inactive host retained its editor",find(fixture()) { it.isEditable })
            inst.runOnMainSync {
                val bitmap=android.graphics.Bitmap.createBitmap(view!!.width,view!!.height,android.graphics.Bitmap.Config.ARGB_8888)
                view!!.draw(android.graphics.Canvas(bitmap))
                for(y in 0 until bitmap.height step 16) for(x in 0 until bitmap.width step 16)
                    assertEquals("Inactive host painted pixels",0,android.graphics.Color.alpha(bitmap.getPixel(x,y)))
                bitmap.recycle()
            }
            inst.runOnMainSync { active.value=true }
            // QA round 2: a ticked task is struck through, then leaves the list. It stays in the store and the file.
            enter(""); label("Edited task"); click("Complete task ${first.id}")
            val until=SystemClock.uptimeMillis()+4000
            while(store.state.value.completedCount!=1 && SystemClock.uptimeMillis()<until) SystemClock.sleep(50)
            label("0 tasks left")
            val goneUntil=SystemClock.uptimeMillis()+6000
            fun listed()=find(fixture()) { it.text?.toString()=="Edited task" }!=null
            while(listed() && SystemClock.uptimeMillis()<goneUntil) SystemClock.sleep(100)
            assertFalse("Finished task must leave the list",listed())
            label("A little space for what matters. Try one:")
            assertEquals(1,store.state.value.totalCount);assertTrue(store.state.value.tasks.single().completed)
            // Open tasks can still be deleted; the finished one is untouched.
            enter("Second task"); click("Add task"); awaitTasks(2); label("1 task left")
            val second=store.state.value.tasks.first { !it.completed }
            click("Delete task ${second.id}"); awaitTasks(1)
            label("0 tasks left")
            val saved=runBlocking { TodoTaskStore(FileTodoTaskRepository(java.io.File(directory,"tasks"))).also { it.initialize() }.state.value.tasks }
            assertEquals(listOf(first.id),saved.map { it.id });assertTrue(saved.single().completed)
        } finally {
            inst.runOnMainSync { holder?.let { host?.removeView(it) }; view?.disposeComposition() }
            directory.deleteRecursively()
        }
    }
}
