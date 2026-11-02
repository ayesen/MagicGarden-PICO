package com.ivory.magicgardenspatial.domain.ivy

enum class IvyPointerDecision { Ignore,Hover,Begin,Move,Miss,Release,Restart }

/** One native pointer owns a hold. Hover/UP from another device cannot release that hold. */
class IvyPointerGate {
    var owner:Long?=null; private set
    private var enteredAt=Long.MAX_VALUE
    private val timestamps=linkedMapOf<Long,Long>()
    fun enter(time:Long) { owner=null; enteredAt=time; timestamps.clear() }
    fun exit() { owner=null; enteredAt=Long.MAX_VALUE; timestamps.clear() }
    fun isFresh(id:Long,time:Long,allowSameTimeRelease:Boolean=false)=time>=enteredAt && (owner==null || owner==id) &&
        (time>(timestamps[id] ?: Long.MIN_VALUE) || (allowSameTimeRelease && owner==id && time==timestamps[id]))
    fun accept(id:Long,pressed:Boolean,down:Boolean,time:Long,validStart:Boolean,up:Boolean=!pressed):IvyPointerDecision {
        if(!isFresh(id,time,allowSameTimeRelease=up)) return IvyPointerDecision.Ignore
        timestamps[id]=time
        if(timestamps.size>16) timestamps.remove(timestamps.keys.first())
        if(owner==null) {
            if(down && pressed && validStart) { owner=id; return IvyPointerDecision.Begin }
            return if(!pressed) IvyPointerDecision.Hover else IvyPointerDecision.Ignore
        }
        if(up) { owner=null; return IvyPointerDecision.Release }
        if(!pressed) return IvyPointerDecision.Miss
        return if(down) IvyPointerDecision.Restart else IvyPointerDecision.Move
    }
}
