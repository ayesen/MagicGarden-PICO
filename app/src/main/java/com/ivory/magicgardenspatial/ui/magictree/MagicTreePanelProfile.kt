package com.ivory.magicgardenspatial.ui.magictree

data class MagicTreePanelProfile(val expanded:Boolean,val widthDp:Int,val heightDp:Int,val widthMeters:Float) {
    val heightMeters get()=widthMeters*heightDp/widthDp
    fun id(full:Boolean)=if(full) "room-tree-nourishment-${widthDp}x${heightDp}" else "shared-magic-tree-${widthDp}x${heightDp}"
}

object MagicTreePanels {
    val Compact=MagicTreePanelProfile(false,240,80,0.18f)
    val Expanded=MagicTreePanelProfile(true,440,280,0.36f)
    val all=listOf(Compact,Expanded)
    fun profile(expanded:Boolean)=if(expanded) Expanded else Compact
    fun centerY(treeTop:Float,profile:MagicTreePanelProfile)=
        treeTop-(if(profile.expanded) .016f else .080f)-profile.heightMeters/2
}
