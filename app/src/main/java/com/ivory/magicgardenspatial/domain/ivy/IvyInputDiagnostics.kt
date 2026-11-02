package com.ivory.magicgardenspatial.domain.ivy

/** Temporary observer only. No reference to drawing, filters, geometry generation or pointer mutation. */
class IvyInputDiagnostics(private val emit:(String)->Unit) {
    private data class Stroke(val id:Long,val eventStart:Long,val receivedStart:Long,
        var downCount:Int=0,var upCount:Int=0,var missStart:Long?=null,var maxMissMs:Long=0,
        var lastHit:Boolean?=null)
    private var stroke:Stroke?=null
    private var endedId:Long?=null
    private var endedAt=Long.MIN_VALUE
    private var tracking:Boolean?=null
    private var rawLastMove=Long.MIN_VALUE
    private var hardwareLast:Boolean?=null
    private var hardwareRight:Boolean?=null

    companion object {
        const val POST_END_CORRELATION_MS=750L
        const val RAW_MOVE_LOG_INTERVAL_MS=500L
        const val ACTION_EDGE_CAPACITY=64
    }
    private fun id(now:Long)=stroke?.id ?: endedId?.takeIf { now-endedAt in 0..POST_END_CORRELATION_MS }
    fun begin(id:Long,eventMs:Long,receivedMs:Long,pointer:Long) {
        stroke=Stroke(id,eventMs,receivedMs,downCount=1)
        emit("IVY_DIAG_BEGIN stroke=$id pointer=$pointer eventMs=$eventMs receiveMs=$receivedMs")
    }
    fun native(pointer:Long,pressed:Boolean,down:Boolean,up:Boolean,eventMs:Long,receiveMs:Long,
               before:Long?,after:Long?,hit:Boolean?,effectiveHit:Boolean?,tracking:Boolean,outcome:String,detail:String) {
        val current=stroke
        if(down && current!=null) current.downCount++
        if(up && current!=null) current.upCount++
        if(down || up || before!=after || outcome=="unpressedSnapshot") {
            emit("IVY_DIAG_NATIVE stroke=${id(receiveMs)} pointer=$pointer eventMs=$eventMs receiveMs=$receiveMs pressed=$pressed down=$down up=$up ownerBefore=$before ownerAfter=$after triangleHit=$hit outcome=$outcome hardwareLeft=$hardwareLast hardwareRight=$hardwareRight $detail")
        }
        if(before!=after) emit("IVY_DIAG_OWNER stroke=${id(receiveMs)} timeMs=$receiveMs from=$before to=$after cause=$outcome")
        if(outcome!="ignoredForeignOrStale" && !up && (before==pointer || after==pointer)) {
            availability(effectiveHit,tracking,receiveMs,detail)
        }
    }
    fun availability(hit:Boolean?,isTracking:Boolean,now:Long,detail:String="") {
        if(tracking!=isTracking) {
            tracking=isTracking
            emit("IVY_DIAG_TRACKING stroke=${id(now)} timeMs=$now running=$isTracking")
        }
        val current=stroke ?: return
        val effective=if(!isTracking) false else hit
        if(effective==null) return // Silence is not fabricated hit loss.
        if(current.lastHit!=effective) {
            emit("IVY_DIAG_HIT stroke=${current.id} timeMs=$now hit=$effective tracking=$isTracking consecutiveMissMs=${current.missStart?.let { now-it } ?: 0} $detail")
            current.lastHit=effective
        }
        if(effective) {
            current.missStart?.let { current.maxMissMs=maxOf(current.maxMissMs,now-it) }
            current.missStart=null
        } else if(current.missStart==null) current.missStart=now
    }
    fun hardware(now:Long,left:Boolean,right:Boolean,leftValue:Float,rightValue:Float) {
        hardwareLast=left; hardwareRight=right
        emit("IVY_DIAG_TRIGGER stroke=${id(now)} receiveMs=$now leftHeld=$left rightHeld=$right leftValue=$leftValue rightValue=$rightValue physicalMouse=unobserved authoritative=false")
    }
    fun platform(action:String,eventMs:Long,receiveMs:Long,source:Int,buttons:Int,device:Int,flags:Int) {
        if(action=="MOVE" && rawLastMove!=Long.MIN_VALUE && receiveMs-rawLastMove<RAW_MOVE_LOG_INTERVAL_MS) return
        if(action=="MOVE") rawLastMove=receiveMs
        emit("IVY_DIAG_ANDROID stroke=${id(receiveMs)} eventMs=$eventMs receiveMs=$receiveMs action=$action source=$source buttons=$buttons device=$device flags=$flags")
    }
    fun lifecycle(now:Long,event:String) {
        emit("IVY_DIAG_LIFECYCLE stroke=${id(now)} timeMs=$now event=$event")
    }
    fun compose(now:Long,type:String,edges:String) {
        emit("IVY_DIAG_COMPOSE stroke=${id(now)} receiveMs=$now type=$type changes=$edges")
    }
    fun end(id:Long,eventMs:Long,receiveMs:Long,reason:String,owner:Long?,detail:String) {
        val current=stroke?.takeIf { it.id==id }
        val miss=current?.missStart?.let { (receiveMs-it).coerceAtLeast(0) } ?: 0L
        emit("IVY_DIAG_END stroke=$id reason=$reason eventMs=$eventMs receiveMs=$receiveMs eventDurationMs=${current?.let { eventMs-it.eventStart }} receiveDurationMs=${current?.let { receiveMs-it.receivedStart }} nativeDowns=${current?.downCount} nativeUps=${current?.upCount} owner=$owner consecutiveMissMs=$miss maxMissMs=${maxOf(current?.maxMissMs ?: 0,miss)} lastEdgeLeft=$hardwareLast lastEdgeRight=$hardwareRight $detail")
        stroke=null; endedId=id; endedAt=receiveMs
    }
}
