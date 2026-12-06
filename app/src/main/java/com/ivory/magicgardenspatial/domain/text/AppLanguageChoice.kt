package com.ivory.magicgardenspatial.domain.text

/**
 * v1.1: the player's language choice in the system menu. [System] follows the device language (Simplified
 * Chinese when the device is set to it, otherwise English). [id] is what is saved.
 */
enum class AppLanguageChoice(val id: String) {
    System("system"), English("en"), Chinese("zh");

    /** The next choice when the menu button is pressed: Follow system, English, 中文, and round again. */
    fun next(): AppLanguageChoice = entries[(ordinal + 1) % entries.size]
    /** The menu button's text for this choice. "English" and "中文" are written the same in both languages. */
    val label: Str get() = when (this) { System -> Str.LANGUAGE_SYSTEM; English -> Str.LANGUAGE_ENGLISH; Chinese -> Str.LANGUAGE_CHINESE }

    companion object {
        fun of(id: String?): AppLanguageChoice? = entries.firstOrNull { it.id == id }
    }
}
