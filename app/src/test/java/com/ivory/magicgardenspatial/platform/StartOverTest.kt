package com.ivory.magicgardenspatial.platform

import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.bottle.*
import com.ivory.magicgardenspatial.domain.onboarding.*
import com.ivory.magicgardenspatial.domain.todo.TaskResult
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 1.1.0 "Welcome back" and "Start over": the card rule, the backup and the fresh garden. */
class StartOverTest {
    @get:Rule val temp = TemporaryFolder()
    private fun config() = RewardTableCodec().decode(listOf(File("src/main/assets/config/magic-tree-rewards.json"), File("app/src/main/assets/config/magic-tree-rewards.json")).first { it.exists() }.readText())
    private fun hashes(folder: File) = folder.listFiles().orEmpty().filter { it.isFile }.associate { it.name to PlayerGardens.sha256(it.readBytes()) }

    @Test fun theCardIsForAProfileWhoseIntroWasStartedOrFinished() {
        assertFalse("a fresh install", WelcomeBack.hasProgress(OnboardingFlags.Fresh))
        assertFalse("state that cannot be read", WelcomeBack.hasProgress(null))
        assertTrue(WelcomeBack.hasProgress(OnboardingFlags.Fresh.copy(welcomeSeen = true)))
        assertTrue(WelcomeBack.hasProgress(OnboardingFlags.Fresh.copy(todoSeedPlanted = true)))
        assertTrue(WelcomeBack.hasProgress(OnboardingFlags.Fresh.copy(finished = OnboardingFinish.Skipped)))
        assertTrue(WelcomeBack.hasProgress(OnboardingFlags.Fresh.copy(welcomeSeen = true, finished = OnboardingFinish.Completed)))
        assertTrue("a player from before the intro", WelcomeBack.hasProgress(OnboardingFlags.Legacy))
    }

    @Test fun theCardStepsAreAskConfirmAndBack() {
        val w = WelcomeBack
        w.done(); assertEquals(WelcomeBack.Stage.Hidden, w.state.value.stage)
        // From the settings page: Cancel hides it.
        w.askStartOver(); assertEquals(WelcomeBack.State(WelcomeBack.Stage.Confirm), w.state.value)
        w.cancel(); assertEquals(WelcomeBack.Stage.Hidden, w.state.value.stage)
        w.keepGarden(); w.cancel(); assertEquals(WelcomeBack.Stage.Hidden, w.state.value.stage)
        // A failure goes back to the confirm step with its line; success hides everything.
        w.askStartOver(); w.working(); assertEquals(WelcomeBack.Stage.Working, w.state.value.stage)
        w.askStartOver(); assertEquals("no second request while it works", WelcomeBack.Stage.Working, w.state.value.stage)
        w.failed(); assertEquals(WelcomeBack.Stage.Confirm, w.state.value.stage); assertTrue(w.state.value.failed)
        w.working(); w.done(); assertEquals(WelcomeBack.State(), w.state.value)
    }

    @Test fun aBackupIsACheckedCopyAndEveryStartOverMakesItsOwn() {
        val root = temp.newFolder()
        File(root, "progression-v1.bin").writeBytes(ByteArray(300) { it.toByte() }); File(root, "todo-tasks-v1.txt").writeText("tasks")
        File(root, "app-language-v1.properties").writeText("zh"); File(root, "developer-active-profile-v1.txt").writeText("x")
        File(root, "developer-profiles-v1").mkdir()
        var time = 1_800_000_000_000L
        val gardens = PlayerGardens(root) { time }
        assertEquals("no pointer: the first garden", root, gardens.current())
        val before = hashes(root)
        val first = gardens.backup(gardens.current())
        assertEquals("the garden is untouched", before, hashes(root))
        assertEquals(before - "developer-active-profile-v1.txt", first.files)
        assertEquals(first.files, hashes(first.folder) - PlayerGardens.MANIFEST)
        assertEquals(gardens.backups.canonicalFile, first.folder.canonicalFile.parentFile)
        assertTrue(File(first.folder, PlayerGardens.MANIFEST).readLines().let { it.first() == "garden-backup-v1" && it.size == 1 + first.files.size })
        val one = gardens.fresh()
        assertEquals(one, gardens.current()); assertTrue(one.listFiles()!!.isEmpty()); assertEquals(gardens.gardens.canonicalFile, one.parentFile)
        assertEquals("the first garden's files stay where they were", before, hashes(root) - PlayerGardens.POINTER)
        // A second start over in the same second: separate folders, the first backup unchanged.
        File(one, "todo-tasks-v1.txt").writeText("second garden")
        val second = gardens.backup(gardens.current()); val two = gardens.fresh()
        assertNotEquals(first.folder, second.folder); assertNotEquals(one, two)
        assertEquals(mapOf("todo-tasks-v1.txt" to PlayerGardens.sha256("second garden".toByteArray())), second.files)
        assertEquals(first.files, hashes(first.folder) - PlayerGardens.MANIFEST)
        assertEquals("second garden", File(one, "todo-tasks-v1.txt").readText())
        time += 5_000
        assertNotEquals(second.folder.name, gardens.backup(two).folder.name)
        // A new process reads the same choice.
        assertEquals(two, PlayerGardens(root).current())
        // A pointer that cannot be trusted, or names a folder that is not there: the first garden, pointer kept.
        val pointer = File(root, PlayerGardens.POINTER); val good = pointer.readText()
        for (bad in listOf("", "active-garden-v1\n../x\n", "active-garden-v1\ng-20990101-000000\n", "other\n${two.name}\n", good + "x")) {
            pointer.writeText(bad); assertEquals(bad, root, PlayerGardens(root).current()); assertEquals(bad, pointer.readText())
        }
        pointer.writeText(good); assertEquals(two, PlayerGardens(root).current())
    }

    @Test fun startOverPublishesAFreshGardenAndKeepsTheOldOneAsItWas() = runBlocking {
        val c = config(); val root = temp.newFolder()
        val owner = DeveloperProfiles(root, false, c, files = DeveloperProfileFiles(root, { Long.MAX_VALUE }), activateTimers = false)
        val old = owner.services.value
        assertEquals(root, old.directory); assertFalse(old.isTest)
        assertTrue(old.tasks.initialize() is TaskResult.Success)
        assertTrue(old.tasks.create("Water the plants") is TaskResult.Success)
        old.onboarding.update { it.copy(welcomeSeen = true, todoSeedPlanted = true) }
        assertTrue(old.rewards.accept(ProductivityRewardEvent.TaskCompleted("t-1")))
        assertTrue(WelcomeBack.hasProgress(old.onboarding.state.value))
        File(root, "garden-layout-v1.properties").writeText("poses"); File(root, "room-frame-v1.properties").writeText("anchor")
        File(root, "ivy-strokes-v1.bin").writeBytes(byteArrayOf(1, 2, 3)); File(root, "app-language-v1.properties").writeText("language")
        val before = hashes(root)
        var flushed: GardenDataServices? = null
        val backup = owner.startOver { flushed = it }
        assertSame(old, flushed)
        val fresh = owner.services.value
        assertNotEquals(old.epoch, fresh.epoch); assertEquals("player", fresh.id); assertNull(fresh.blocked)
        assertEquals(owner.gardens.current(), fresh.directory); assertNotEquals(root, fresh.directory)
        // The backup holds every file, identical; the old garden's own files are as they were.
        assertEquals(before, hashes(backup) - PlayerGardens.MANIFEST)
        assertEquals(before, hashes(root) - PlayerGardens.POINTER)
        // The new garden starts from nothing: the intro from the beginning, no task, no progress, no saved place.
        assertEquals(OnboardingFlags.Fresh, fresh.onboarding.state.value); assertFalse(WelcomeBack.hasProgress(fresh.onboarding.state.value))
        assertTrue(fresh.tasks.initialize() is TaskResult.Success); assertTrue(fresh.tasks.state.value.tasks.isEmpty())
        assertEquals(0, fresh.rewards.state.value.bottle?.energy ?: 0)
        for (name in listOf("garden-layout-v1.properties", "room-frame-v1.properties", "ivy-strokes-v1.bin", "todo-tasks-v1.txt")) assertFalse(name, File(fresh.directory, name).exists() && File(fresh.directory, name).length() > 0 && name != "todo-tasks-v1.txt")
        // The retired garden takes no more writes; the new one does, in its own folder.
        old.onboarding.update { it.copy(pomodoroIntroSeen = true) }
        assertEquals(before, hashes(root) - PlayerGardens.POINTER)
        assertTrue(fresh.tasks.create("New garden task") is TaskResult.Success)
        assertEquals(before, hashes(root) - PlayerGardens.POINTER)
        // Again: a separate backup of the second garden, a third garden.
        val second = owner.startOver()
        assertNotEquals(backup, second); assertEquals(hashes(fresh.directory), hashes(second) - PlayerGardens.MANIFEST)
        assertNotEquals(fresh.directory, owner.services.value.directory)
        assertEquals(before, hashes(backup) - PlayerGardens.MANIFEST)
        // The next app start opens the newest garden.
        val restarted = DeveloperProfiles(root, false, c, files = DeveloperProfileFiles(root, { Long.MAX_VALUE }), activateTimers = false)
        assertEquals(owner.services.value.directory, restarted.services.value.directory)
        assertEquals(OnboardingFlags.Fresh, restarted.services.value.onboarding.state.value)
    }
}
