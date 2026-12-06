package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.content.RuneVfxDiagnostics
import com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
import com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
import com.ivory.magicgardenspatial.domain.ivy.IvyPlayerHint
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * V4 Polish Quick Wins tour: opens the player-facing panels in Shared and Full Space through semantics
 * actions (no pointer, mouse or camera input) and asks the host for a capture at each stop. Also records
 * the Ivy toolbar state and the DEV hint preview. Run only under an isolated ui-qa profile runner.
 */
@RunWith(AndroidJUnit4::class)
class PolishQuickWinsInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val tag = "MagicGardenPolishQa"
    private val out = JSONObject()
    private val errors = JSONArray()
    private val captures = InstrumentationRegistry.getArguments().getString("captures") == "true"

    @Test fun polishTour() {
        check(app.applicationContext.filesDir.name.startsWith("ui-qa-")) { "Run only under an isolated ui-qa profile runner" }
        out.put("label", app.packageManager.getApplicationLabel(app.applicationInfo).toString())
        app.startActivity(app.packageManager.getLaunchIntentForPackage(app.packageName)!!)
        try {
            await("Shared Magic Tree", 120_000) { main { RuneVfxDiagnostics.rigs["Shared"]?.get()?.isClosed == false } }
            SystemClock.sleep(2500)
            capture("Shared", "S01-default")
            if (tryClick("Open To-Do Tree", description = true, timeout = 20_000)) {
                SystemClock.sleep(9000); capture("Shared", "S02-todo-expanded")
                out.put("todoTexts", JSONArray(texts().filter { it.isNotBlank() }.take(40)))
                tryClick("Collapse", timeout = 10_000)
            } else out.put("todoExpanded", "not available")
            if (tryClick("Magic Tree compact nourishment", description = true, timeout = 10_000)) {
                SystemClock.sleep(4000); capture("Shared", "S03-magic-expanded"); tryClick("Close", timeout = 10_000)
            } else out.put("magicExpanded", "not available")
            if (tryClick("DEV", timeout = 10_000)) {
                SystemClock.sleep(4000); capture("Shared", "S04-dev-panel"); tryClick("Close DEV", timeout = 10_000)
            } else out.put("dev", "not available")

            click("Enter Garden")
            await("Full Magic Tree", 150_000) { main { RuneVfxDiagnostics.rigs["Full"]?.get()?.isClosed == false } }
            SystemClock.sleep(4000) // Includes the bounded head-height sample.
            capture("Full", "F01-default")
            out.put("ivyIdle", ivy())
            val plantable = tryClick("Inventory", timeout = 8_000) && tryClick("Draw", timeout = 8_000) // v1.1: via the Inventory
            out.put("plantIvyClickable", plantable)
            if (plantable) {
                SystemClock.sleep(IvyPlayerHint.WALL_GRACE_MS + 1500)
                out.put("ivyPlanting", ivy()); SystemClock.sleep(2500); capture("Full", "F02-planting")
                tryClick("Exit Planting", timeout = 10_000)
            } else { SystemClock.sleep(500); capture("Full", "F02-plant-locked") }
            // DEV-only display preview of each blocking hint (no Ivy state is changed).
            // v1.1: the bar shows them only when it is shown (Inventory unlocked, or strokes exist).
            SystemClock.sleep(1500) // the bar leaves with the mode on the next composition; sample it at rest
            val barShown = main { com.ivory.magicgardenspatial.ui.inventory.GardenDecorDiagnostics.toolsShown } // review round 2: the tool bar exists only inside a mode
            out.put("barShown", barShown)
            val shown = JSONObject()
            for (hint in IvyPlayerHint.values()) {
                main { RoomIvySession.hintPreview = hint }
                await("hint ${hint.name} published", 10_000) { main { RoomIvySession.current?.state?.value?.hint == hint.text } }
                SystemClock.sleep(3500)
                shown.put(hint.name, texts().any { it == hint.text })
                if (hint == IvyPlayerHint.NoWall || hint == IvyPlayerHint.NoController) capture("Full", "F1${hint.ordinal}-hint-${hint.name}")
            }
            main { RoomIvySession.hintPreview = null }
            out.put("hintsShownInToolbar", shown)
            if (barShown) for (name in shown.keys()) if (!shown.getBoolean(name)) errors.put("hint $name not composed in the toolbar")
            await("hint cleared", 10_000) { main { RoomIvySession.current?.state?.value?.hint == null } }
            click("Back to Workspace")
            await("Back in Shared", 120_000) { main { RoomGardenScene.liveRoots.get() == 0 } }
            SystemClock.sleep(1500)
            capture("Shared", "S09-after-return")
        } finally {
            main { RoomIvySession.hintPreview = null }
            out.put("errors", errors)
            val target = File(app.getExternalFilesDir(null), "polish-quick-wins-result.json")
            target.writeText(out.toString(2))
            Log.i(tag, "POLISH_QA_DONE result=$target errors=${errors.length()}")
        }
        assertTrue("Polish QA recorded errors: $errors", errors.length() == 0)
    }

    private fun ivy(): JSONObject = main {
        val s = RoomIvySession.current?.state?.value
        JSONObject().put("planting", s?.planting).put("status", s?.status).put("hint", s?.hint ?: JSONObject.NULL)
            .put("walls", RoomIvySession.current?.trackedWalls()?.size ?: -1)
    }

    private fun capture(space: String, name: String, settleMs: Long = 300) {
        if (!captures) return
        SystemClock.sleep(settleMs)
        val id = "$space-$name"
        val dir = File(app.cacheDir, "rune-phase-c").apply { mkdirs() }
        File(dir, "ack.txt").delete()
        File(dir, "request.txt").writeText(id)
        Log.i(tag, "POLISH_QA_CAPTURE id=$id")
        val end = SystemClock.elapsedRealtime() + 300_000
        while (SystemClock.elapsedRealtime() < end) {
            if (File(dir, "ack.txt").let { it.exists() && it.readText().trim() == id }) return
            SystemClock.sleep(150)
        }
        errors.put("capture ack timeout $id")
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        inst.runOnMainSync { result = runCatching(block) }
        return result!!.getOrElse { e -> errors.put(e.toString()); Log.e(tag, "POLISH_QA_ERROR", e); throw e }
    }

    private fun await(message: String, timeout: Long, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) { if (condition()) return; SystemClock.sleep(100) }
        errors.put("timeout: $message"); fail(message)
    }

    private fun <T> eachNode(block: (SemanticsNode) -> T?): T? {
        var found: T? = null
        inst.runOnMainSync {
            fun node(n: SemanticsNode): T? = block(n) ?: n.children.firstNotNullOfOrNull(::node)
            fun view(v: View): T? {
                if (v is ViewRootForTest) node(v.semanticsOwner.rootSemanticsNode)?.let { return it }
                return if (v is ViewGroup) (0 until v.childCount).firstNotNullOfOrNull { view(v.getChildAt(it)) } else null
            }
            found = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull(::view)
        }
        return found
    }

    private fun texts(): List<String> {
        val all = ArrayList<String>()
        eachNode<Unit> { n -> (n.config.getOrElseNullable(SemanticsProperties.Text) { null } ?: emptyList()).forEach { all.add(it.text) }; null }
        return all
    }

    /** Semantics OnClick only (same route as the earlier lifecycle tests). */
    private fun tryClick(label: String, description: Boolean = false, timeout: Long = 90_000): Boolean {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            val clicked = eachNode { n ->
                val match = if (description) (n.config.getOrElseNullable(SemanticsProperties.ContentDescription) { null } ?: emptyList()).any { it == label }
                else (n.config.getOrElseNullable(SemanticsProperties.Text) { null } ?: emptyList()).any { it.text == label }
                if (match && !n.config.contains(SemanticsProperties.Disabled) && n.config.contains(SemanticsActions.OnClick) &&
                    n.config[SemanticsActions.OnClick].action?.invoke() == true) true else null
            }
            if (clicked == true) return true
            SystemClock.sleep(150)
        }
        return false
    }

    private fun click(label: String) { if (!tryClick(label)) { errors.put("timeout: Navigation $label"); fail("Navigation $label") } }
}
