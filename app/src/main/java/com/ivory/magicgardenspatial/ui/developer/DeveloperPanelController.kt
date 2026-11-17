package com.ivory.magicgardenspatial.ui.developer

import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.platform.DeveloperProfiles
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.util.UUID

data class DeveloperConfirmation(val token:String,val epoch:String,val action:DeveloperAction)
data class DeveloperPanelState(val open:Boolean=false,val diagnostics:Boolean=true,val busy:Boolean=false,
    val storageReady:Boolean=false,val confirmation:DeveloperConfirmation?=null,val message:String?=null)

class DeveloperPanelController(val profiles:DeveloperProfiles,private val trace:(String)->Unit={},private val safeToReset:()->Boolean={true}) {
    private val mutable=MutableStateFlow(DeveloperPanelState())
    val state=mutable.asStateFlow()
    private var host=""
    private fun report(event:String) {trace("DEV_FLOW host=$host event=$event profile=${profiles.services.value.id} busy=${mutable.value.busy}")}
    fun inputObserved(source:String,type:String) {report("pointer source=$source type=$type")}
    fun confirmationPresented(source:String,inPanel:Boolean) {report("confirmation_presented source=$source transport=${if(inPanel) "attachment" else "window"}")}
    @Synchronized fun toggle() {if(profiles.debugBuild && !mutable.value.busy) {mutable.value=mutable.value.copy(open=!mutable.value.open,confirmation=null);if(!mutable.value.open) clearRunePreview();report("toggle open=${mutable.value.open}")}}
    @Synchronized fun close() {if(!mutable.value.busy) {mutable.value=mutable.value.copy(open=false,confirmation=null);clearRunePreview();report("close")}}
    /** D8: the rune preview is visual-only and ends with the DEV session. */
    private fun clearRunePreview() {com.ivory.magicgardenspatial.ui.magictree.RuneVfxPreview.reset();com.ivory.magicgardenspatial.ui.onboarding.OnboardingPreview.reset()}
    @Synchronized fun section(diagnostics:Boolean) {if(!mutable.value.busy) {mutable.value=mutable.value.copy(diagnostics=diagnostics,confirmation=null);report("section diagnostics=$diagnostics")}}
    @Synchronized fun hostChanged(value:String) {if(host!=value) {host=value;mutable.value=mutable.value.copy(confirmation=null);report("host_changed")}}
    suspend fun refreshStorage() {val ready=profiles.storageReady();mutable.update {it.copy(storageReady=ready)}}
    @Synchronized fun request(action:DeveloperAction) {
        if(!profiles.debugBuild || !mutable.value.open || mutable.value.busy) return
        val current=profiles.services.value
        mutable.value=mutable.value.copy(confirmation=DeveloperConfirmation(UUID.randomUUID().toString(),current.epoch,action),message=null)
        report("request action=${action.name}")
    }
    @Synchronized fun cancel() {mutable.value=mutable.value.copy(confirmation=null);report("cancel")}
    suspend fun confirm(token:String) {
        val prompt=synchronized(this) {
            val prompt=mutable.value.confirmation
            if(prompt==null || prompt.token!=token || !mutable.value.open || mutable.value.busy) {report("confirm_rejected stale_or_busy");return}
            if(prompt.action!=DeveloperAction.RemoveIvy && !safeToReset()) {mutable.value=mutable.value.copy(confirmation=null,message="Exit Plant Ivy / Erase Ivy before changing test data.");report("confirm_rejected ivy_active");return}
            mutable.value=mutable.value.copy(busy=true,confirmation=null,message=null)
            report("confirm_begin action=${prompt.action.name}")
            prompt
        }
        withContext(NonCancellable) {
            try {val result=profiles.perform(prompt.action,prompt.epoch);mutable.update {it.copy(message=result)};report("result_success action=${prompt.action.name}")}
            catch(e:Exception) {mutable.update {it.copy(message="Operation failed: ${e.message}. Success not confirmed; inspect current state and preserved backups.")};report("result_failed action=${prompt.action.name} reason=${e.message}")}
            finally {mutable.update {it.copy(busy=false)};refreshStorage()}
        }
    }
}
