package com.ivory.magicgardenspatial.platform

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ivory.magicgardenspatial.data.repository.LanguageSettingFile
import com.ivory.magicgardenspatial.domain.text.AppLanguageChoice
import com.ivory.magicgardenspatial.domain.text.Str
import com.ivory.magicgardenspatial.domain.text.Texts
import java.io.File
import java.util.Locale

/**
 * v1.1 localization: the app's language. Texts come from the string resources of the chosen language
 * (English `values/`, Simplified Chinese `values-zh-rCN/`); Follow system uses the device language.
 *
 * A change applies at once, without a restart: every text read while a panel is drawn reads [revision], so
 * the panels are drawn again with the new language. A text that was already stored (a hint or an error that is
 * on screen, the title of a typed task) stays as it is until it is made again.
 */
object AppLanguage {
    private const val TAG = "MagicGardenLanguage"
    /** Changes with every language change; reading it makes a composition follow the language. */
    var revision by mutableIntStateOf(0); private set
    var choice by mutableStateOf(AppLanguageChoice.System); private set
    @Volatile private var application: Context? = null
    @Volatile private var store: LanguageSettingFile? = null
    @Volatile private var resources: Resources? = null
    @Volatile private var ids: Map<Str, Int> = emptyMap()
    /** The language tag in use ("en" or "zh-CN"). */
    @Volatile var active: String = "en"; private set

    /** Main thread, once, before any UI. */
    fun install(context: Context) {
        val app = context.applicationContext
        application = app
        ids = Str.entries.associateWith { app.resources.getIdentifier(it.resource, "string", app.packageName) }
        val missing = ids.filterValues { it == 0 }.keys
        if (missing.isNotEmpty()) Log.w(TAG, "LANGUAGE_KEYS_MISSING $missing")
        val file = LanguageSettingFile(File(context.filesDir, LanguageSettingFile.FILE))
        val loaded = file.load()
        store = file
        choice = loaded.choice
        apply("install")
        Log.i(TAG, "LANGUAGE_LOADED source=${loaded.javaClass.simpleName} choice=${choice.id} writable=${loaded.writable}" +
            if (loaded is LanguageSettingFile.Loaded.Unreadable) " reason=${loaded.reason}" else "")
        Texts.source = { key ->
            revision // Read inside a composition: the composition follows the language.
            val id = ids[key] ?: 0
            if (id == 0) null else try { resources?.getString(id) } catch (e: Resources.NotFoundException) { null }
        }
    }

    /** The player's choice. Applies at once; saved when the file can be written. @return whether it was saved. */
    fun set(next: AppLanguageChoice): Boolean {
        if (next == choice) return true
        choice = next
        val saved = store?.save(next) == true
        apply("choice")
        Log.i(TAG, "LANGUAGE_SET choice=${next.id} saved=$saved")
        return saved
    }

    /** The device language changed (Application.onConfigurationChanged): Follow system follows it. */
    fun systemChanged() { if (choice == AppLanguageChoice.System) apply("system") }

    /** Simplified Chinese when the device language is Chinese that is not written in traditional characters. */
    fun systemIsChinese(locale: Locale): Boolean =
        locale.language == "zh" && locale.script != "Hant" && (locale.script == "Hans" || locale.country !in setOf("TW", "HK", "MO"))

    private fun apply(reason: String) {
        val app = application ?: return
        val system = Resources.getSystem().configuration.locales[0]
        val locale = when (choice) {
            AppLanguageChoice.English -> Locale.ENGLISH
            AppLanguageChoice.Chinese -> Locale.SIMPLIFIED_CHINESE
            AppLanguageChoice.System -> if (systemIsChinese(system)) Locale.SIMPLIFIED_CHINESE else Locale.ENGLISH
        }
        val configuration = Configuration(app.resources.configuration).apply { setLocale(locale) }
        resources = app.createConfigurationContext(configuration).resources
        active = if (locale.language == "zh") "zh-CN" else "en"
        revision++
        Log.i(TAG, "LANGUAGE_APPLIED reason=$reason choice=${choice.id} system=${system.toLanguageTag()} active=$active revision=$revision")
    }
}
