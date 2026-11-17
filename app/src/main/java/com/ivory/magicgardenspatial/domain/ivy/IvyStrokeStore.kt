package com.ivory.magicgardenspatial.domain.ivy

import com.ivory.magicgardenspatial.data.repository.FileIvyRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class IvyStorageState(val ready:Boolean=false,val snapshot:IvySnapshot=IvySnapshot(),val error:String?=null,
    val readNanos:Long=0,val validationNanos:Long=0)
/** Process/profile owned serial IO. Closing a Stage never cancels an accepted persistence event. */
class IvyStrokeStore(private val repository:FileIvyRepository,private val readOnly:Boolean=false) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val mutex=Mutex()
    private val mutable=MutableStateFlow(IvyStorageState())
    val state=mutable.asStateFlow()
    private data class Command(val change:(IvySnapshot)->IvySnapshot,val done:CompletableDeferred<Unit>,val recovery:Boolean=false,val persist:Boolean=true)
    private val commands=Channel<Command>(Channel.UNLIMITED)
    private val initialized=CompletableDeferred<Unit>()
    @Volatile private var retired=false
    @Volatile var generation=0L;private set
    @Volatile var clearing=false;private set
    @Volatile var clearBackup:java.io.File?=null;private set
    private val deleted=java.util.concurrent.ConcurrentHashMap.newKeySet<Long>()
    fun allowsBinding(id:Long)=!retired && !clearing && id !in deleted && mutable.value.snapshot.strokes.any {it.path.id==id}
    fun allowsRestoration(id:Long)=mutable.value.error==null && allowsBinding(id)
    fun allowsAdmission(id:Long,lease:Long)=!retired && !clearing && mutable.value.error==null && lease==generation && id !in deleted &&
        (allowsRestoration(id) || id>=mutable.value.snapshot.nextId)
    init {scope.launch {
        try {
            val loaded=repository.load()
            mutable.value=IvyStorageState(true,loaded.snapshot,loaded.error ?: if(readOnly) "Profile is read-only" else null,
                repository.readNanos,repository.validationNanos)
        } catch(e:Exception) {mutable.value=IvyStorageState(true,error="Ivy load failed: ${e.message}")}
        initialized.complete(Unit)
        for(c in commands) mutex.withLock {
            try {
                check(!retired && !readOnly && (c.recovery || mutable.value.error==null)) {mutable.value.error ?: "Read-only/retired Ivy"}
                val next=c.change(mutable.value.snapshot).validate()
                if(c.persist && next!=mutable.value.snapshot) repository.save(next)
                mutable.value=IvyStorageState(true,next);c.done.complete(Unit)
            } catch(e:Exception) {
                mutable.value=mutable.value.copy(error="Ivy save blocked: ${e.message}")
                c.done.completeExceptionally(e)
            }
        }
    }}
    private fun submit(recovery:Boolean=false,persist:Boolean=true,change:(IvySnapshot)->IvySnapshot):Deferred<Unit> {
        val done=CompletableDeferred<Unit>()
        if(retired || commands.trySend(Command(change,done,recovery,persist)).isFailure) done.completeExceptionally(IllegalStateException("Ivy profile retired"))
        return done
    }
    fun accept(s:IvySavedStroke,lease:Long=generation)=submit {old ->
        if(!allowsAdmission(s.path.id,lease) || old.strokes.any {it.path.id==s.path.id} || s.path.id<old.nextId) old else
            IvySnapshot(maxOf(old.nextId,s.path.id+1),(old.strokes+s).sortedBy {it.order})
    }
    fun remove(id:Long,lease:Long=generation):Deferred<Unit> {
        require(id in 1 until Long.MAX_VALUE)
        if(lease!=generation) return CompletableDeferred(Unit)
        deleted.add(id)
        return submit {if(lease!=generation) it else it.copy(nextId=maxOf(it.nextId,id+1),strokes=it.strokes.filterNot {s->s.path.id==id})}
    }
    suspend fun clearAll(backups:java.io.File,profile:String) {
        check(!clearing) {"Ivy clear already running"}
        clearing=true;clearBackup=null
        try {
            submit(recovery=true,persist=false) {
                val result=com.ivory.magicgardenspatial.data.repository.IvyClearService.clear(repository,backups,profile) {
                    clearBackup=it;generation++ // Native invalidation is allowed only after verified evidence exists.
                }
                clearBackup=result.backup;result.snapshot
            }.await()
        } finally {clearing=false}
    }
    /** Loss of spatial support may release a native slot, but must not erase unresolved source data. */
    fun retire(id:Long,resolved:Boolean)=if(resolved) remove(id) else submit {it}
    fun anchor(id:Long,uuid:String,pose:IvyWallPose)=submit {old ->old.copy(strokes=old.strokes.map {
        if(it.path.id==id) it.copy(anchorId=uuid,anchorPose=pose) else it})}
    suspend fun initialize() {initialized.await()}
    suspend fun flush() {initialized.await();submit {it}.await()}
    /** Clone/reset reads a durable, quiescent source; queued later callbacks stay on the old owner. */
    suspend fun <T> snapshot(block:suspend ()->T):T {flush();return mutex.withLock {block()}}
    fun retire() {retired=true}
}
