package com.ivory.magicgardenspatial.domain.onboarding

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v1.1 (2026-12-05): the one guide card of the room garden that introduces the Inventory and the Magic Door, and
 * the cue on the star button that stays until the Inventory has been opened once. Presentation only.
 *
 * [cardSeen]: the player pressed Got it. [inventoryOpened]: the Inventory was opened after this build arrived.
 */
data class InventoryGuideFlags(val cardSeen: Boolean = false, val inventoryOpened: Boolean = false)

object InventoryGuide {
    /**
     * The card is for every profile once, new or existing, on its first visit to the room garden. Not after the
     * tour was skipped, not before a new player has seen the welcome, and never when either file is unreadable.
     */
    fun allowed(tour: OnboardingFlags?, own: InventoryGuideFlags?): Boolean =
        tour != null && own != null && tour.finished != OnboardingFinish.Skipped &&
            !(tour.origin == OnboardingOrigin.Fresh && !tour.welcomeSeen)
    fun cardDue(tour: OnboardingFlags?, own: InventoryGuideFlags?): Boolean = allowed(tour, own) && !own!!.cardSeen
    /** The star button is highlighted from the card's first showing until the Inventory is opened once. */
    fun starCue(tour: OnboardingFlags?, own: InventoryGuideFlags?): Boolean = allowed(tour, own) && !own!!.inventoryOpened
}

/**
 * `inventory-guide-v1.properties`, per profile directory. A new, separate file (the tour's own file is strict and
 * is not changed). Missing: nothing seen; first written when a flag changes. Unreadable, unsupported or future:
 * state null (no card, no cue) and the file is kept as it is. Written atomically. Read-only profile: never written.
 */
class InventoryGuideStore(private val file: File, readOnly: Boolean = false) {
    private val mutable = MutableStateFlow<InventoryGuideFlags?>(null)
    val state: StateFlow<InventoryGuideFlags?> = mutable.asStateFlow()
    @Volatile private var writable = !readOnly
    @Volatile var error: String? = null; private set

    init {
        try { mutable.value = if (file.exists()) decode(file.readText(Charsets.UTF_8)) else InventoryGuideFlags() }
        catch (e: Exception) { writable = false; error = e.message ?: e.javaClass.simpleName }
    }

    /** The new state is published even when the save fails: the card is then shown again after a restart, never stuck. */
    @Synchronized fun update(transform: (InventoryGuideFlags) -> InventoryGuideFlags) {
        val current = mutable.value ?: return
        val next = transform(current)
        if (next == current) return
        if (writable) try {
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(encode(next), Charsets.UTF_8)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            error = null
        } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
        mutable.value = next
    }

    companion object {
        const val NAME = "inventory-guide-v1.properties"
        private const val VERSION = "1"
        fun encode(flags: InventoryGuideFlags) = "version=$VERSION\ncardSeen=${flags.cardSeen}\ninventoryOpened=${flags.inventoryOpened}\n"
        /** Strict: exactly `version` (1), `cardSeen` and `inventoryOpened` (true or false). Throws otherwise. */
        fun decode(text: String): InventoryGuideFlags {
            val lines = text.lines().filter { it.isNotEmpty() }
            val map = lines.associate { line -> val at = line.indexOf('='); require(at > 0) { "malformed line" }; line.substring(0, at) to line.substring(at + 1) }
            require(map.size == lines.size && map.keys == setOf("version", "cardSeen", "inventoryOpened")) { "unexpected keys" }
            require(map["version"] == VERSION) { "unsupported version" }
            fun bool(key: String) = when (map[key]) { "true" -> true; "false" -> false; else -> throw IllegalArgumentException(key) }
            return InventoryGuideFlags(bool("cardSeen"), bool("inventoryOpened"))
        }
    }
}
