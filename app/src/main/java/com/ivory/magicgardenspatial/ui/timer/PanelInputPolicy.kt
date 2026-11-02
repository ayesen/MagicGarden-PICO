package com.ivory.magicgardenspatial.ui.timer

/** Visual alpha and Entity.enabled alone do not remove a Compose node from hit testing. */
object PanelInputPolicy {
    fun exposeContent(visible: Boolean, activeHost: Boolean, opacity: Float) =
        visible && activeHost && opacity > 0f
}
