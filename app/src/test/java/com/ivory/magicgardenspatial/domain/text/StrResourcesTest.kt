package com.ivory.magicgardenspatial.domain.text

import com.ivory.magicgardenspatial.data.repository.LanguageSettingFile
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test

/**
 * v1.1 localization: the key list (Str.kt) and the two string resource files say the same thing. Pure JVM: the
 * XML files are read from the source tree. This proves the tables, not what a panel shows.
 */
class StrResourcesTest {
    private fun table(folder: String): Map<String, String> {
        val file = listOf(File("src/main/res/$folder/strings.xml"), File("app/src/main/res/$folder/strings.xml")).first { it.exists() }
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
        val result = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val name = nodes.item(i).attributes.getNamedItem("name").nodeValue
            assertNull("Duplicate $name in $folder", result.put(name, unescape(nodes.item(i).textContent)))
        }
        return result
    }
    /** Android string resource escapes used in these files. */
    private fun unescape(text: String) = text.replace("\\'", "'").replace("\\\"", "\"").replace("\\@", "@").replace("\\?", "?").replace("\\\\", "\\")
    private val placeholder = Regex("%(\\d+)\\$([sd])")
    private fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.sorted().toList()
    private val english = table("values"); private val chinese = table("values-zh-rCN")

    @Test fun everyKeyExistsInBothLanguagesAndNothingElseDoes() {
        val keys = Str.entries.map { it.resource }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(keys.toSet(), english.keys); assertEquals(keys.toSet(), chinese.keys)
    }
    /** 1.1.0: the two files against each other, whatever the code's key list says. */
    @Test fun theEnglishAndChineseFilesHaveExactlyTheSameKeys() {
        assertEquals("only in values/", emptySet<String>(), english.keys - chinese.keys)
        assertEquals("only in values-zh-rCN/", emptySet<String>(), chinese.keys - english.keys)
        assertEquals(english.keys, chinese.keys); assertTrue(english.size > 200)
    }
    /** 1.1.0: the Ivy tool line. Each listed status reads in English exactly as before; an unlisted one shows only the exit. */
    @Test fun theIvyToolLineIsATextKeyAndItsEnglishIsUnchanged() {
        val guide = com.ivory.magicgardenspatial.domain.ivy.IvyGuidance
        val before = Texts.source
        try {
            Texts.source = null
            assertEquals(11, guide.statuses.size)
            for (status in guide.statuses) { assertEquals(status, guide.key(status)!!.en); assertEquals("A or X exits · $status", guide.line(status)) }
            assertEquals("A or X exits", guide.line("3 unresolved, 1 parked; Saved Ivy")); assertEquals("A or X exits", guide.line("Ivy state synchronized"))
            Texts.source = { key -> chinese[key.resource] }
            for (status in guide.statuses) { assertFalse(status, guide.line(status).any { it in 'a'..'z' }); assertTrue(guide.line(status).startsWith("A / X")) }
            assertEquals("A / X 退出", guide.line("Ivy state synchronized"))
        } finally { Texts.source = before }
    }
    @Test fun englishResourceIsTheTextInStr() {
        for (key in Str.entries) assertEquals(key.name, key.en, english[key.resource])
    }
    @Test fun placeholdersAreTheSameInBothLanguagesAndEveryPercentIsOne() {
        for (key in Str.entries) {
            val en = english.getValue(key.resource); val zh = chinese.getValue(key.resource)
            assertEquals(key.name, placeholders(en), placeholders(zh))
            for (text in listOf(en, zh)) assertEquals("${key.name}: a % that is not a placeholder", placeholders(text).size, text.count { it == '%' })
        }
    }
    @Test fun noTextIsEmptyOrPaddedAndChineseIsChinese() {
        val sameInBoth = setOf(Str.LANGUAGE_ENGLISH, Str.LANGUAGE_CHINESE) // "语言：English" still has Chinese; checked below too.
        for (key in Str.entries) for ((language, map) in listOf("en" to english, "zh" to chinese)) {
            val text = map.getValue(key.resource)
            assertTrue("$language ${key.name}", text.isNotBlank() && text == text.trim() && '\n' !in text)
        }
        for (key in Str.entries) {
            val zh = chinese.getValue(key.resource)
            if (key != Str.NAME_TIMES) assertTrue("${key.name} has no Chinese: $zh", zh.any { it in '一'..'鿿' })
            if (key !in sameInBoth) assertFalse("${key.name}: Chinese text is the English text", zh == english[key.resource])
            assertFalse("English ${key.name} has CJK", key != Str.LANGUAGE_CHINESE && english.getValue(key.resource).any { it in '一'..'鿿' })
        }
    }
    /** Rough width in em: a CJK or full-width character is 1, anything else 0.55. Layouts were made for English. */
    private fun width(text: String) = text.sumOf { if (it.code >= 0x2E80) 1.0 else 0.55 }
    @Test fun chineseIsNeverWiderThanEnglishByThisEstimate() {
        val wider = Str.entries.filter { width(chinese.getValue(it.resource)) > width(english.getValue(it.resource)) + 0.01 }
        assertEquals("Chinese texts wider than their English: check their panels", ALLOWED_WIDER, wider.toSet())
    }
    @Test fun glossaryNamesAreUsedEverywhere() {
        val glossary = mapOf("Magic Tree" to "魔法树", "To-Do Tree" to "待办树", "Pomodoro Plant" to "番茄钟植物", "Magic Ivy" to "魔法藤蔓",
            "Flower Patch" to "魔法花丛", "Mushroom Cluster" to "蘑菇丛", "Moonbell Lantern" to "月铃灯", "Inventory" to "背包", "Workspace" to "工作区")
        for (key in Str.entries) {
            val en = english.getValue(key.resource); val zh = chinese.getValue(key.resource)
            for ((a, b) in glossary) if (a in en) assertTrue("${key.name}: '$a' should be '$b' in: $zh", b in zh)
            assertFalse("${key.name}: old plant name", "Potato" in en)
        }
        assertEquals("Magic Garden", english["app_name"]); assertEquals("魔法花园", chinese["app_name"])
    }
    @Test fun textsFallBackToEnglishWithoutASourceAndFormatTheirNumbers() {
        val before = Texts.source
        try {
            Texts.source = null
            assertEquals("3 tasks left", Str.TODO_TASKS_LEFT_MANY.text(3)); assertEquals("Claim Seed", Str.CLAIM_SEED.text())
            Texts.source = { key -> chinese[key.resource] }
            assertEquals("还剩 3 项任务", Str.TODO_TASKS_LEFT_MANY.text(3)); assertEquals("蘑菇丛 ×2", Str.NAME_TIMES.text(Str.MUSHROOM_CLUSTER.text(), 2))
            Texts.source = { null }; assertEquals("Claim Seed", Str.CLAIM_SEED.text())
            Texts.source = { "%1\$d %2\$d" }; assertEquals("A bad pattern falls back to English", "3 tasks left", Str.TODO_TASKS_LEFT_MANY.text(3))
        } finally { Texts.source = before }
    }
    @Test fun languageChoiceIsSavedStrictlyAndAnUnreadableFileIsKept() {
        val directory = createTempDir()
        try {
            val file = File(directory, LanguageSettingFile.FILE); val store = LanguageSettingFile(file)
            assertEquals(LanguageSettingFile.Loaded.Missing, store.load()); assertFalse(file.exists())
            for (choice in AppLanguageChoice.entries) {
                assertTrue(store.save(choice)); assertEquals(LanguageSettingFile.Loaded.Saved(choice), LanguageSettingFile(file).load())
            }
            assertEquals("version=1\nlanguage=zh\n", file.readText())
            assertEquals(listOf(AppLanguageChoice.English, AppLanguageChoice.Chinese, AppLanguageChoice.System), AppLanguageChoice.entries.map { it.next() })
            for (bad in listOf("", "version=2\nlanguage=en\n", "version=1\nlanguage=fr\n", "version=1\n", "version=1\nlanguage=en\nextra=1\n", "garbage")) {
                file.writeText(bad); val other = LanguageSettingFile(file)
                val loaded = other.load()
                assertTrue(bad, loaded is LanguageSettingFile.Loaded.Unreadable); assertEquals(AppLanguageChoice.System, loaded.choice)
                assertFalse(other.save(AppLanguageChoice.Chinese)); assertEquals("An unreadable file is kept", bad, file.readText())
            }
        } finally { directory.deleteRecursively() }
    }

    private companion object {
        /**
         * Chinese texts a little wider than their English by the estimate. Each is shown in a place with room, and
         * LocalizationInstrumentedTest lays the panels out in both languages on the emulator and fails on overflow.
         * A new entry here means: look at its panel.
         */
        val ALLOWED_WIDER: Set<Str> = setOf(Str.TODO_LEFT_SHORT, Str.TODO_TASK_LEFT_ONE, Str.TODO_TASKS_LEFT_MANY, Str.TODO_ADD_PLACEHOLDER,
            Str.TODO_ERROR_TOO_MANY, Str.POMODORO_5_MIN, Str.POMODORO_15_MIN, Str.SEED_ONE, Str.SEEDS_MANY,
            // 2026-12-06, the owner's translation: "No patches" and the skip question are longer now; "1 patch" is shorter.
            Str.NO_PATCHES, Str.GUIDE_SKIP_TITLE,
            Str.GUIDE_NEXT, Str.GUIDE_COMPLETE_TITLE)
    }
}
