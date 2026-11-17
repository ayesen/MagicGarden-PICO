package com.ivory.magicgardenspatial.domain.developer

/** Developer profile changes must not erase existing scenery by lowering a renderer's budget. */
class DeveloperIvyRetention {
    private var epoch:String?=null
    var retainingExcess=false;private set
    fun limit(currentEpoch:String,configured:Int,retained:Int):Int {
        require(configured in 1..10 && retained in 0..10)
        if(epoch!=null && epoch!=currentEpoch) retainingExcess=retained>configured
        epoch=currentEpoch
        if(retained<=configured) retainingExcess=false
        return if(retainingExcess) maxOf(configured,retained) else configured
    }
}
