package com.ivory.magicgardenspatial.domain.ivy

/** A deletion frees a slot; it must not silently promote an older parked source into that slot. */
class IvyRestoreWindow {
    private var initialized=false
    private var highWater=1L
    private var capacity=0
    private val selected=mutableSetOf<Long>()
    fun select(snapshot:IvySnapshot,limit:Int,owned:Set<Long>):List<IvySavedStroke> {
        if(!initialized || limit>capacity) selected.addAll(IvySpatialBinding.eligible(snapshot,limit).map {it.path.id})
        if(initialized) selected.addAll(snapshot.strokes.filter {it.path.id>=highWater}.map {it.path.id})
        highWater=maxOf(highWater,snapshot.nextId);capacity=limit;initialized=true
        return snapshot.strokes.filter {it.path.id in selected || it.path.id in owned}
    }
}
