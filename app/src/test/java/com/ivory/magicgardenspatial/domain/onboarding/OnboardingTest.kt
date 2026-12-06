package com.ivory.magicgardenspatial.domain.onboarding

import com.ivory.magicgardenspatial.data.developer.DeveloperProfileFiles
import com.ivory.magicgardenspatial.data.repository.*
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.domain.progression.*
import com.ivory.magicgardenspatial.domain.todo.TodoTask
import com.ivory.magicgardenspatial.ui.onboarding.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OnboardingTest {
    private fun temp(block: (File) -> Unit) {
        val root = Files.createTempDirectory("onboarding").toFile()
        try { block(root) } finally { root.deleteRecursively() }
    }
    private fun facts(tutorial: Boolean = false, ready: Boolean = false, tasks: Int = 0, open: Int = tasks,
        panel: Boolean = false, available: Boolean = true, tasksReady: Boolean = true) =
        OnboardingFacts(tutorial, ready, tasks, open, panel, available, tasksReady)
    private val started = OnboardingFlags.Fresh.copy(welcomeSeen = true, todoSeedPlanted = true)

    // ---------- projection

    @Test fun freshProfileWalksEveryStepInOrder() {
        val step = OnboardingProjection::step
        assertEquals(OnboardingStep.Welcome, step(OnboardingFlags.Fresh, facts()))
        assertEquals(OnboardingStep.GiftSeed, step(OnboardingFlags.Fresh.copy(welcomeSeen = true), facts()))
        assertEquals(OnboardingStep.MeetTodo, step(started, facts()))
        assertEquals(OnboardingStep.AddTask, step(started, facts(panel = true)))
        // MVP B3: the task step follows the added task directly, whether or not the garden was visited.
        assertEquals(OnboardingStep.CompleteTask, step(started, facts(tasks = 1)))
        assertEquals(OnboardingStep.CompleteTask, step(started.copy(otherSpaceSeen = true), facts(tasks = 1)))
        assertFalse(OnboardingStep.entries.any { it.name == "TakeItWithYou" })
        assertEquals(OnboardingStep.Claim, step(started, facts(ready = true, tasks = 1, open = 0)))
        assertEquals(OnboardingStep.MeetPomodoro, step(started, facts(tutorial = true, tasks = 1, open = 0)))
        assertEquals(OnboardingStep.WhatsNext, step(started.copy(pomodoroIntroSeen = true), facts(tutorial = true)))
        assertEquals(OnboardingStep.Done, step(started.copy(finished = OnboardingFinish.Completed), facts(tutorial = true)))
    }

    @Test fun stepFollowsDurableStateNotHistory() {
        // Deleting the only task returns to "add a task"; the space step never blocks a full bottle.
        assertEquals(OnboardingStep.AddTask, OnboardingProjection.step(started.copy(otherSpaceSeen = true), facts(panel = true)))
        assertEquals(OnboardingStep.Claim, OnboardingProjection.step(started, facts(ready = true, tasks = 1, open = 0)))
        // The same inputs always give the same step (restart, space switch, recreation).
        for (flags in listOf(OnboardingFlags.Fresh, started, started.copy(otherSpaceSeen = true)))
            for (f in listOf(facts(), facts(tasks = 2), facts(ready = true, tasks = 1), facts(tutorial = true)))
                assertEquals(OnboardingProjection.step(flags, f), OnboardingProjection.step(flags.copy(), f.copy()))
    }

    @Test fun legacySkippedUnreadableAndUnavailableNeverShowTheGuide() {
        val everyFact = listOf(facts(), facts(panel = true), facts(tasks = 1), facts(ready = true, tasks = 1), facts(tutorial = true))
        for (f in everyFact) {
            assertEquals(OnboardingStep.Done, OnboardingProjection.step(OnboardingFlags.Legacy, f))
            assertEquals(OnboardingStep.Done, OnboardingProjection.step(started.copy(finished = OnboardingFinish.Skipped), f))
            assertEquals(OnboardingStep.Done, OnboardingProjection.step(null, f))
            assertEquals(OnboardingStep.Done, OnboardingProjection.step(started, f.copy(progressionAvailable = false)))
        }
        // Task-dependent steps wait for the task store instead of guessing "no tasks".
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(started, facts(tasksReady = false)))
        assertEquals(OnboardingStep.Welcome, OnboardingProjection.step(OnboardingFlags.Fresh, facts(tasksReady = false)))
    }

    // ---------- codec and store

    @Test fun codecRoundTripsEveryCombinationAndRejectsDamage() {
        for (origin in OnboardingOrigin.entries) for (finish in OnboardingFinish.entries) for (bits in 0 until 16) {
            val flags = OnboardingFlags(origin, bits and 1 != 0, bits and 2 != 0, bits and 4 != 0, bits and 8 != 0, finish)
            assertEquals(flags, OnboardingCodec.decode(OnboardingCodec.encode(flags)))
        }
        val good = String(OnboardingCodec.encode(OnboardingFlags.Fresh))
        for (bad in listOf(good.replace("origin=fresh", "origin=legacy"), good.replace("false", "maybe"), good.dropLast(1), good + "x\n",
            good.replace(OnboardingCodec.HEADER, "magic-garden-onboarding-v2"), ""))
            assertThrows(IllegalArgumentException::class.java) { OnboardingCodec.decode(bad.toByteArray()) }
    }

    @Test fun missingFileIsClassifiedOnceFromPlayEvidence() = temp { root ->
        val file = File(root, FileOnboardingRepository.NAME)
        val fresh = OnboardingStore(FileOnboardingRepository(file), io = Dispatchers.Unconfined) { false }
        assertEquals(OnboardingFlags.Fresh, fresh.state.value)
        assertEquals(OnboardingFlags.Fresh, FileOnboardingRepository(file).load())
        // The decision is stored: later evidence (the player now has tasks) does not reclassify.
        assertEquals(OnboardingFlags.Fresh, OnboardingStore(FileOnboardingRepository(file)) { true }.state.value)

        val other = File(root, "legacy.properties")
        assertEquals(OnboardingFlags.Legacy, OnboardingStore(FileOnboardingRepository(other)) { true }.state.value)
        // Deleting every task later must not turn an existing player into a new one.
        assertEquals(OnboardingFlags.Legacy, OnboardingStore(FileOnboardingRepository(other)) { false }.state.value)
        // Doubt (evidence cannot be read) counts as an existing player.
        assertEquals(OnboardingFlags.Legacy, OnboardingStore(FileOnboardingRepository(File(root, "doubt.properties"))) { error("unreadable tasks") }.state.value)
    }

    @Test fun updatesAreDurableBeforePublicationAndSurviveANewStore() = temp { root ->
        val file = File(root, FileOnboardingRepository.NAME)
        val store = OnboardingStore(FileOnboardingRepository(file), io = Dispatchers.Unconfined) { false }
        runBlocking { store.update { it.copy(welcomeSeen = true) }; store.update { it.copy(todoSeedPlanted = true) } }
        assertEquals(started, store.state.value)
        assertEquals(started, OnboardingStore(FileOnboardingRepository(file)) { true }.state.value)
        runBlocking { store.update { it.copy(finished = OnboardingFinish.Skipped) } }
        assertEquals(OnboardingFinish.Skipped, FileOnboardingRepository(file).load()!!.finished)
        runBlocking { store.restart() }
        assertEquals(OnboardingFlags.Fresh, FileOnboardingRepository(file).load())
    }

    @Test fun corruptFileFailsOpenAndIsPreserved() = temp { root ->
        val file = File(root, FileOnboardingRepository.NAME).apply { writeText("not an onboarding file") }
        val before = file.readBytes()
        val store = OnboardingStore(FileOnboardingRepository(file), io = Dispatchers.Unconfined) { false }
        assertNull(store.state.value); assertNotNull(store.error)
        assertEquals(OnboardingStep.Done, OnboardingProjection.step(store.state.value, facts()))
        runBlocking { store.update { it.copy(welcomeSeen = true) }; store.restart() }
        assertArrayEquals(before, file.readBytes())
    }

    @Test fun readOnlyAndRetiredStoresNeverWrite() = temp { root ->
        val file = File(root, FileOnboardingRepository.NAME)
        val blocked = OnboardingStore(FileOnboardingRepository(file), readOnly = true, io = Dispatchers.Unconfined) { false }
        assertNull(blocked.state.value); assertFalse(file.exists())
        val store = OnboardingStore(FileOnboardingRepository(file), io = Dispatchers.Unconfined) { false }
        store.retire()
        runBlocking { store.update { it.copy(welcomeSeen = true) } }
        assertEquals(OnboardingFlags.Fresh, FileOnboardingRepository(file).load())
    }

    @Test fun failedSaveDoesNotTrapThePlayerOnAStep() {
        var fail = false
        val repository = object : OnboardingRepository {
            var saved: OnboardingFlags? = null
            override fun load() = saved
            override fun save(flags: OnboardingFlags) { if (fail) throw java.io.IOException("disk full"); saved = flags }
        }
        val store = OnboardingStore(repository, io = Dispatchers.Unconfined) { false }
        fail = true
        runBlocking { store.update { it.copy(welcomeSeen = true) } }
        assertTrue(store.state.value!!.welcomeSeen); assertEquals("disk full", store.error)
        assertFalse(repository.saved!!.welcomeSeen) // shown again after a restart; nothing else is affected
    }

    // ---------- developer generations

    @Test fun resetsRestartTheGuideAndOldBackupsStayValid() = temp { root ->
        val config = PlantRewardConfiguration()
        val files = DeveloperProfileFiles(root, space = { Long.MAX_VALUE })
        val checkpoint = progressionState(emptyList(), config.stages.first(), 0, RewardGrants.initial()).checkpoint(config, emptySet(), emptySet())
        val tasks = listOf(TodoTask(UUID.randomUUID().toString(), "Existing task", false, 1L))
        FileTodoTaskRepository(File(root, "todo-tasks-v1.txt")).save(tasks)
        FileProgressionRepository(File(root, "progression-v1.bin"), config).save(checkpoint)
        FileOnboardingRepository(File(root, FileOnboardingRepository.NAME)).save(OnboardingFlags.Legacy)

        // A test copy keeps the player's guide state (an existing player stays "legacy").
        val copy = files.stage(DeveloperAction.CreateTest, "player", tasks, checkpoint, config)
        assertTrue(files.verifyBackup(copy.backup))
        assertEquals(OnboardingFlags.Legacy, FileOnboardingRepository(File(copy.directory, FileOnboardingRepository.NAME)).load())
        files.commit(copy)
        // Tasks-only reset keeps it; tutorial resets restart the guide.
        val tasksOnly = files.stage(DeveloperAction.Tasks, copy.id, tasks, checkpoint, config)
        assertEquals(OnboardingFlags.Legacy, FileOnboardingRepository(File(tasksOnly.directory, FileOnboardingRepository.NAME)).load())
        for (action in listOf(DeveloperAction.Rewards, DeveloperAction.All)) {
            val reset = files.stage(action, copy.id, tasks, checkpoint, config)
            assertEquals(OnboardingFlags.Fresh, FileOnboardingRepository(File(reset.directory, FileOnboardingRepository.NAME)).load())
        }
        // The protected player file was never rewritten.
        assertEquals(OnboardingFlags.Legacy, FileOnboardingRepository(File(root, FileOnboardingRepository.NAME)).load())

        // A backup written before the guide file existed (no onboarding key) still verifies.
        val manifest = File(copy.backup, "manifest-v1.txt")
        val lines = manifest.readLines()
        assertTrue(lines.any { it.startsWith(FileOnboardingRepository.NAME + "=") })
        File(copy.backup, FileOnboardingRepository.NAME).delete()
        // (Such a backup is also older than the v1.1 decorations file, so it lists neither.)
        manifest.writeText(lines.filterNot { it.startsWith(FileOnboardingRepository.NAME + "=") || it.startsWith(FileDecorRepository.NAME) }.joinToString("\n") + "\n")
        assertTrue(files.verifyBackup(copy.backup))
        // An unknown key set is still rejected.
        manifest.writeText((lines + "surprise.txt=-").joinToString("\n") + "\n")
        assertFalse(files.verifyBackup(copy.backup))
    }

    // ---------- copy

    @Test fun welcomeIsTheProductDocumentTextWordForWord() {
        val expected = "Welcome to Magic Garden! A mysterious magic has found its way to you. This enchanted tree can turn your " +
            "everyday accomplishments into wonderful new life. Nurture it with your achievements, and watch your very own magical garden grow."
        assertEquals(expected, (listOf(GuideCopy.WELCOME_TITLE) + GuideCopy.welcomePages).joinToString(" "))
        val pages = GuideCopy.welcomePages.indices.map { GuideCopy.card(OnboardingStep.Welcome, GuideSpace.Shared, it)!! }
        assertEquals(listOf(GuideAction.NextPage, GuideAction.NextPage, GuideAction.Begin), pages.map { it.action })
        assertEquals(GuideCopy.welcomePages, pages.map { it.body })
    }

    @Test fun everyCardFitsTheGuideLayout() {
        for (step in OnboardingStep.entries) for (space in GuideSpace.entries) for (page in 0..2)
            for (ticked in listOf(false, true)) for (seen in listOf(false, true)) {
                val card = GuideCopy.card(step, space, page, ticked, seen)
                if (step == OnboardingStep.Done) { assertNull(card); continue }
                card!!
                assertTrue("${card.title} too long", card.title.length <= GuideCopy.MAX_TITLE)
                assertTrue("${card.body} too long", card.body.length <= GuideCopy.MAX_BODY)
                assertTrue(card.title.isNotBlank() && card.body.isNotBlank())
                assertEquals(card.action !in setOf(GuideAction.None, GuideAction.Claim), card.actionLabel != null)
            }
        assertTrue(GuideCopy.SKIP_TITLE.length <= GuideCopy.MAX_TITLE && GuideCopy.SKIP_BODY.length <= GuideCopy.MAX_BODY)
        assertEquals(3, GuideCopy.taskSuggestions.size)
        assertTrue(GuideCopy.taskSuggestions.all { it.isNotBlank() && it.length <= 28 && it == it.trim() })
    }

    @Test fun guideNeverOffersAButtonThatCouldReplaceARealAction() {
        // Steps completed by real state (task, claim, space) have no "next" button to skip them.
        for (step in listOf(OnboardingStep.MeetTodo, OnboardingStep.AddTask, OnboardingStep.CompleteTask))
            assertEquals(GuideAction.None, GuideCopy.card(step, GuideSpace.Shared)!!.action)
        assertEquals(GuideAction.Claim, GuideCopy.card(OnboardingStep.Claim, GuideSpace.Full)!!.action)
        // MVP B3: no card before the claim sends the player to the other space.
        for (step in listOf(OnboardingStep.Welcome, OnboardingStep.GiftSeed, OnboardingStep.MeetTodo, OnboardingStep.AddTask,
            OnboardingStep.CompleteTask, OnboardingStep.Claim)) for (space in GuideSpace.entries) {
            val body = GuideCopy.card(step, space)!!.body
            assertFalse("$step $space", body.contains("Enter Garden") || body.contains("Back to Workspace"))
        }
        assertEquals("Select me", GuideCopy.todoCharm(OnboardingStep.MeetTodo)); assertNull(GuideCopy.todoCharm(OnboardingStep.AddTask))
        assertNull(GuideCopy.todoHint(OnboardingStep.Done))
        assertEquals("Add one more small task and finish it.", GuideCopy.todoHint(OnboardingStep.CompleteTask, allTasksTicked = true))
    }

    @Test fun previewCyclesEveryStepThenTurnsOff() {
        OnboardingPreview.reset()
        val seen = mutableListOf<OnboardingStep?>()
        repeat(OnboardingStep.entries.size) { OnboardingPreview.next(); seen += OnboardingPreview.step.value }
        assertEquals(OnboardingStep.entries.filter { it != OnboardingStep.Done } + listOf<OnboardingStep?>(null), seen)
    }
}
