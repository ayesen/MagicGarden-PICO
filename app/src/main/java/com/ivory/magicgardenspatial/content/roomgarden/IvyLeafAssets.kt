package com.ivory.magicgardenspatial.content.roomgarden

import com.ivory.magicgardenspatial.domain.model.SpatialAssetDefinition

/** Blender 4.3 quality-gated derivatives. Original GLBs and previous LODs remain untouched. */
internal object IvyLeafAssets {
    const val RUNTIME_LOD = 0
    val lods = listOf(
        listOf(
            SpatialAssetDefinition("heartleaf_dense_long_pink_lod0", "models/ivy/leaves/dense/HeartLeaf_Long_Pink_LOD0.glb", "6220c6dca8c9886cab7a2582762c7d490857b38d7d24e6114e559f1dc85d23c1", 173652L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_long_variegated_lod0", "models/ivy/leaves/dense/HeartLeaf_Long_Variegated_LOD0.glb", "71b10757e55b8c39d0d68261fa27489710596d05d11b96cd620a62d28eee2934", 204252L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_pink_lod0", "models/ivy/leaves/dense/HeartLeaf_Round_Pink_LOD0.glb", "89efd3f6167d6a84988686e51d423213d0e274a31defa70c1f9dce8ba99306a3", 142176L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_variegated_lod0", "models/ivy/leaves/dense/HeartLeaf_Round_Variegated_LOD0.glb", "86be3348701877ead1ef93f033df7a3cea990389fff856d84bbac8266c9aa5d2", 165828L, 0.08f, 0.16f),
        ),
        listOf(
            SpatialAssetDefinition("heartleaf_dense_long_pink_lod1", "models/ivy/leaves/dense/HeartLeaf_Long_Pink_LOD1.glb", "a954de86a7c68d50653c5bbdc6ae4e57f670dbf2ed1e022cdefa3bf028a93e2e", 150672L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_long_variegated_lod1", "models/ivy/leaves/dense/HeartLeaf_Long_Variegated_LOD1.glb", "8cc20aa9d9ed3483f94834e5852c7b80dc8dd98f9395e473746265aed58f034b", 181272L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_pink_lod1", "models/ivy/leaves/dense/HeartLeaf_Round_Pink_LOD1.glb", "4ce5208926f7b6001dd4094cfd7afd447ecf0598a497d70e9ae7d0e549525904", 122864L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_variegated_lod1", "models/ivy/leaves/dense/HeartLeaf_Round_Variegated_LOD1.glb", "3ee668e776929af372cabcd468bf79f040b604270d01972bf285dc520adce293", 146512L, 0.08f, 0.16f),
        ),
        listOf(
            SpatialAssetDefinition("heartleaf_dense_long_pink_lod2", "models/ivy/leaves/dense/HeartLeaf_Long_Pink_LOD2.glb", "a954de86a7c68d50653c5bbdc6ae4e57f670dbf2ed1e022cdefa3bf028a93e2e", 150672L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_long_variegated_lod2", "models/ivy/leaves/dense/HeartLeaf_Long_Variegated_LOD2.glb", "8cc20aa9d9ed3483f94834e5852c7b80dc8dd98f9395e473746265aed58f034b", 181272L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_pink_lod2", "models/ivy/leaves/dense/HeartLeaf_Round_Pink_LOD2.glb", "28e5bdd13ba9d52a636df469100587ab1d712c161fa4b00526cb7e3e71e25935", 115748L, 0.08f, 0.16f),
            SpatialAssetDefinition("heartleaf_dense_round_variegated_lod2", "models/ivy/leaves/dense/HeartLeaf_Round_Variegated_LOD2.glb", "8474fb71c8b7657898704d0d610d856c849dc2c94016d1d65d6042a4087a90c9", 139396L, 0.08f, 0.16f),
        ),
    )
    val triangles = listOf(listOf(1498,1498,1500,1500),listOf(980,980,980,980),listOf(980,980,808,808))
    val all get() = lods[RUNTIME_LOD]
}
