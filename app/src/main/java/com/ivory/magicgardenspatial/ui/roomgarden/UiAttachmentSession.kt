package com.ivory.magicgardenspatial.ui.roomgarden

import java.util.UUID

/** SDK canvas identity belongs to one scene lifetime, never to a data profile or saved pose. */
internal class UiAttachmentSession(space:VisualSpace,token:String=UUID.randomUUID().toString()) {
    private val prefix="${space.name}-$token/"
    fun id(role:String)=prefix+role
}
