package com.ivory.magicgardenspatial.ui.roomgarden

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class VisualSpace { Shared, Full }
data class SpaceVisibility(val shared:Boolean=false,val full:Boolean=false)

/** Main-thread presentation ownership. No layouts, progression, SDK objects or import jobs. */
class SpacePresentation {
    private var requested:VisualSpace?=VisualSpace.Shared
    private var observed:VisualSpace?=null
    private val mutable=MutableStateFlow(SpaceVisibility())
    val state=mutable.asStateFlow()
    private val owners=linkedMapOf<Long,Lease>()
    private var serial=0L
    /**
     * v1.1 switch between the gardens: while the curtain is down nothing of the Shared Space (the Workspace) is
     * shown, whatever is requested or observed. Only the switch portal is drawn then. It is lowered before the
     * Workspace window is restored and raised when the other garden has opened or the switch has failed.
     */
    private val mutableCurtain=MutableStateFlow(false)
    val curtain=mutableCurtain.asStateFlow()
    fun curtain(down:Boolean) {if(mutableCurtain.value!=down) {mutableCurtain.value=down;refresh()}}
    data class Ticket(val owner:Long,val generation:Long)
    inner class Lease internal constructor(val id:Long,val space:VisualSpace,val role:String,private val apply:(Boolean)->Unit) {
        var visible=false;private set
        var generation=0L;private set
        private var closed=false
        val registered get()=!closed
        fun ticket():Ticket?=if(visible && !closed) Ticket(id,generation) else null
        fun accepts(ticket:Ticket?)=ticket!=null && !closed && visible && ticket.owner==id && ticket.generation==generation
        internal fun sync(value:Boolean) {
            if(visible && !value) generation++
            visible=value;apply(value)
        }
        fun close() {
            if(closed) return
            sync(false);closed=true;owners.remove(id)
        }
    }
    fun register(space:VisualSpace,role:String="",apply:(Boolean)->Unit):Lease {
        if(role.isNotEmpty()) owners.values.filter {it.space==space && it.role==role}.toList().forEach {it.close()}
        val owner=Lease(++serial,space,role,apply);owners[owner.id]=owner
        owner.sync(allowed(space));return owner
    }
    fun allowed(space:VisualSpace)=when(space) {VisualSpace.Shared->mutable.value.shared;VisualSpace.Full->mutable.value.full}
    /** null is the intentional blank interval before opening/restoring a spatial container. */
    fun request(space:VisualSpace?) {requested=space;refresh()}
    /** Unknown SDK observations cannot turn on a different mode or undo a transition barrier. */
    fun observe(space:VisualSpace?) {if(space!=null) observed=space;refresh()}
    private fun refresh() {
        val next=SpaceVisibility(requested==VisualSpace.Shared && observed==VisualSpace.Shared && !mutableCurtain.value,
            requested==VisualSpace.Full && observed==VisualSpace.Full)
        // Disable old owners before enabling the new mode, even when it registered earlier.
        val snapshot=owners.values.toList()
        snapshot.filterNot {if(it.space==VisualSpace.Shared) next.shared else next.full}.forEach {it.sync(false)}
        snapshot.filter {if(it.space==VisualSpace.Shared) next.shared else next.full}.forEach {it.sync(true)}
        mutable.value=next
    }
}
