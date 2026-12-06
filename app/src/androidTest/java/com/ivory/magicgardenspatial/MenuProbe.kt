package com.ivory.magicgardenspatial

import com.ivory.magicgardenspatial.domain.model.PotVector
import com.ivory.magicgardenspatial.ui.hud.SystemMenuDiagnostics
import kotlin.math.abs

/**
 * v1.1: the Workspace menu panel was replaced by the system button and its compact menu. Tests written for the
 * menu panel asked "is the native menu there" through the old panel's diagnostics, which nothing fills any more.
 * This is the same question for the system button. The runners keep the menu open, so its entries are found.
 */
internal object MenuProbe {
    val entry get() = SystemMenuDiagnostics.entries["Shared"]
    /** The Workspace system button exists. */
    val created get() = entry != null
    /** The Workspace system button and its menu are shown. */
    val enabled get() = entry?.let { it.shown() && it.menuShown() } == true
    /** Where the button is (owner coordinates), or null before it is placed. */
    val position: PotVector? get() = entry?.position()
    fun at(expected: PotVector?): Boolean {
        val p = position ?: return false
        return expected != null && abs(p.x - expected.x) < 1e-4f && abs(p.y - expected.y) < 1e-4f && abs(p.z - expected.z) < 1e-4f
    }
}
