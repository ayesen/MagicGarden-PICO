package com.ivory.magicgardenspatial.domain.model

/** Exact glTF-space attachment metadata from the approved, unchanged TreeOnlyV3 body. */
object MagicTreeModel {
    const val SharedId="cf77966c-62b4-49a0-8941-800742b95ab3"
    const val FullId="c63d7289-e676-49a1-b06a-e185fb4f29ef"
    const val SharedHeight=1.05f
    const val FullHeight=1.05f
    val asset=SpatialAssetDefinition("magic_tree_body_v3","models/magictree/MagicTree.body-no-rim.v3.glb",
        "69386a3838568f5bda8655dc61269c75d0799ee0cb9a0a8c1c8896f90494187d",1454708,
        0.8836093544960022f,SharedHeight)
    val anchors=linkedMapOf(
        "Hollow_Center" to PotTransform(PotVector(-0.041f,0.25f,0.035f)),
        "Rune_Ring_Center" to PotTransform(PotVector(-0.041f,0.25f,0.0861768f),
            PotRotation(-0.122929536f,0.09201391f,0.011447752f,0.98807424f)),
        "UI_Anchor" to PotTransform(PotVector(-0.041f,0.39f,0.13f)),
        "Tree_Base_Center" to PotTransform(),
    )
    val fullInitial=CorePlantArrangement.pose(SpatialObjectType.MAGIC_TREE,true)
}
