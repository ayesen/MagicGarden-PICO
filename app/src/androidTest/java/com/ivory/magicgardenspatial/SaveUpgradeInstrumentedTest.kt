package com.ivory.magicgardenspatial

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ivory.magicgardenspatial.domain.todo.TaskStatus
import com.ivory.magicgardenspatial.platform.SpatialApplication
import com.pico.spatial.core.container.*
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Save upgrade check (v1.1.0, 2026-12-06). Reads an isolated profile through the app's own stores and logs what it
 * holds as `UPGRADE_DUMP` lines: tasks, the reward ledger, Ivy strokes, the timer and every file's hash. Run on a
 * profile written by an older build, then again after the new build is installed over it; the lines are compared
 * on the host. It uses only what the stores had in 1.0.0, so the same source builds against that tag. It writes
 * nothing itself and refuses the player's files.
 */
@RunWith(AndroidJUnit4::class)
class SaveUpgradeInstrumentedTest {
    private fun log(key: String, value: Any?) = Log.i("MagicGardenUpgrade", "UPGRADE_DUMP $key=$value")

    @Test fun dumpIsolatedProfile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as SpatialApplication
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath + "/ui-qa-")) { "Refuse to read player saves" }
        val s = app.developerProfiles.services.value
        // The task store reads its file when a screen first asks; here no screen is open.
        kotlinx.coroutines.runBlocking { s.tasks.initialize() }
        val until = SystemClock.uptimeMillis() + 60_000
        while (SystemClock.uptimeMillis() < until && (!s.ivy.state.value.ready || s.tasks.state.value.status == TaskStatus.Loading)) SystemClock.sleep(100)
        log("profile", "id=${s.id} blocked=${s.blocked}")
        assertNull("the profile is writable", s.blocked)
        assertNull("the reward ledger is readable", s.rewards.storageError.value)
        assertTrue("the Ivy file was read", s.ivy.state.value.ready)
        assertNull("the Ivy file is readable", s.ivy.state.value.error)
        assertEquals("the task file is readable", TaskStatus.Ready, s.tasks.state.value.status)
        assertNull("the timer file is readable", s.timer.error.value)
        val tasks = s.tasks.state.value.tasks
        log("tasks.count", "${tasks.size} done=${tasks.count { it.completed }}")
        tasks.sortedBy { it.id }.forEach { log("task", "${it.id}|${it.completed}|${it.createdAtMillis}|${it.title}") }
        val p = s.rewards.state.value
        log("rewards.claimed", p.claimedStageIds.sorted())
        log("rewards.claimedOrder", p.claimedRewards.map { it.id })
        log("rewards.plants", p.unlockedPlants.map { it.value }.sorted())
        log("rewards.features", p.unlockedFeatures.map { it.value }.sorted())
        log("rewards.seeds", p.seedQuantities.map { "${it.key.value}:${it.value}" }.sorted())
        log("rewards.ivyCapacity", p.ivyCapacity)
        log("rewards.open", "stage=${p.currentStage?.id} needs=${p.currentStage?.requiredEnergy} energy=${p.bottle?.energy} completed=${p.completed}")
        val strokes = s.ivy.state.value.snapshot
        log("ivy.count", "${strokes.strokes.size} nextId=${strokes.nextId}")
        strokes.strokes.forEach { k ->
            val sum = k.path.points.fold(0.0) { a, q -> a + q.x + 2 * q.y + 3 * q.z }
            log("ivy.stroke", "${k.path.id}|order=${k.order}|plane=${k.path.planeId}|points=${k.path.points.size}|sum=${"%.5f".format(sum)}|anchor=${k.anchorId}|style=${k.style}")
        }
        log("timer", s.timer.state.value)
        for (f in app.filesDir.listFiles()!!.filter { it.isFile }.sortedBy { it.name })
            log("file", "${f.name}|${f.length()}|${MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }}")
        log("end", "ok")
    }
}

/**
 * The second half of the save upgrade check, for the new build only: the profile an older build wrote opens in
 * both spaces, its plants and Ivy are there, and play goes on: the open reward stage is finished and claimed and
 * the next stage of the current table is offered. Run it after [SaveUpgradeInstrumentedTest.dumpIsolatedProfile]
 * has recorded the profile, because this one adds to it.
 */
@RunWith(AndroidJUnit4::class)
class SaveUpgradePlayOnInstrumentedTest {
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private fun log(key: String, value: Any?) = Log.i("MagicGardenUpgrade", "UPGRADE_PLAY $key=$value")
    private fun await(label: String, ms: Long = 120_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (condition()) return; SystemClock.sleep(100) }
        org.junit.Assert.fail(label)
    }
    private fun click(label: String) = await("Missing control $label") {
        var done = false
        inst.runOnMainSync {
            fun node(n: androidx.compose.ui.semantics.SemanticsNode): Boolean {
                val text = n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text }
                if (label in text && !n.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled) &&
                    n.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) &&
                    n.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action?.invoke() == true) return true
                return n.children.any { node(it) }
            }
            fun view(v: android.view.View): Boolean {
                if (v is androidx.compose.ui.platform.ViewRootForTest && node(v.semanticsOwner.rootSemanticsNode)) return true
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) if (view(v.getChildAt(i))) return true
                return false
            }
            done = android.view.inspector.WindowInspector.getGlobalWindowViews().any { view(it) }
        }
        done
    }

    @Test fun upgradedProfileOpensBothSpacesAndPlaysOn() {
        val context = inst.targetContext
        val app = context.applicationContext as SpatialApplication
        check(app.filesDir.canonicalPath.startsWith(context.cacheDir.canonicalPath + "/ui-qa-")) { "Refuse to use player saves" }
        val s = app.developerProfiles.services.value
        assertNull(s.blocked); assertNull(s.rewards.storageError.value)
        val scene = com.ivory.magicgardenspatial.content.roomgarden.RoomGardenScene
        val ivy = com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession
        context.startActivity(context.packageManager.getLaunchIntentForPackage(context.packageName)!!)
        await("Workspace") { context.getSelfSpaceState() == SpaceState.SHARED_SPACE }
        val saved = s.ivy.state.value.snapshot.strokes.map { it.path.id }
        click("Enter Garden")
        try {
            await("Room garden with the three plants", 180_000) { (context.getSelfSpaceState() == SpaceState.FULL_SPACE) && scene.livePlants.get() >= 3 && ivy.current != null }
            val session = ivy.current!!
            var shown = emptyList<Long>()
            // Strokes come back once their wall is found again; the emulator may leave some unresolved (they stay saved).
            val end = SystemClock.uptimeMillis() + 60_000
            while (SystemClock.uptimeMillis() < end && shown.size < saved.size) { inst.runOnMainSync { shown = session.retainedStrokeIds() }; SystemClock.sleep(250) }
            log("garden", "plants=${scene.livePlants.get()} savedStrokes=$saved shownStrokes=$shown")
            assertEquals("the saved strokes are still saved", saved, s.ivy.state.value.snapshot.strokes.map { it.path.id })
            assertNull(s.ivy.state.value.error)
            click("Back to Workspace")
            await("Back in the Workspace") { !(context.getSelfSpaceState() == SpaceState.FULL_SPACE) && scene.liveRoots.get() == 0 }
        } finally { if ((context.getSelfSpaceState() == SpaceState.FULL_SPACE)) runCatching { click("Back to Workspace") } }
        // Play on: finish and claim the open stage; the next one comes from the current table.
        val rewards = s.rewards
        val before = rewards.state.value
        val open = checkNotNull(before.currentStage) { "the older save has an open stage" }
        var n = 0
        while (rewards.state.value.bottle!!.energy < open.requiredEnergy)
            assertTrue(rewards.accept(com.ivory.magicgardenspatial.domain.bottle.ProductivityRewardEvent.TaskCompleted("upgrade-check-${n++}")))
        assertTrue(rewards.claimReward(open.id) is com.ivory.magicgardenspatial.domain.progression.PlantRewardClaimResult.Granted)
        val after = rewards.state.value
        log("claimed", "stage=${open.id} before=${before.claimedStageIds.sorted()} after=${after.claimedStageIds.sorted()} next=${after.currentStage?.id} capacity=${before.ivyCapacity}->${after.ivyCapacity}")
        assertEquals(before.claimedStageIds + open.id, after.claimedStageIds)
        assertTrue("earlier claims and plants are kept", after.unlockedPlants.containsAll(before.unlockedPlants) && after.ivyCapacity >= before.ivyCapacity)
        org.junit.Assert.assertNotNull("a new stage is offered after the old table's last one", after.currentStage)
        log("end", "ok")
    }
}
