package com.ivory.magicgardenspatial.ui.developer.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ivory.magicgardenspatial.domain.developer.DeveloperAction
import com.ivory.magicgardenspatial.ui.developer.DeveloperPanelController
import com.ivory.magicgardenspatial.ui.developer.DeveloperConfirmation
import com.ivory.magicgardenspatial.ui.magictree.RuneSeedCelebrations
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxStatus
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxPreview
import com.ivory.magicgardenspatial.ui.magictree.RuneVfxStyle
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.pico.spatial.ui.design.*
import com.pico.spatial.ui.design.windows.AlertDialog
import kotlinx.coroutines.launch

@Composable
internal fun DeveloperAccess(controller:DeveloperPanelController) {
    if(!controller.profiles.debugBuild) return
    val state by controller.state.collectAsState()
    Button(onClick=controller::toggle,enabled=!state.busy) {Text(if(state.open) "DEV - close" else "DEV")}
}

/** The same content/controller is hosted by mutually exclusive Shared/Full attachment canvases. */
@Composable
internal fun DeveloperPanel(controller:DeveloperPanelController,host:String,confirmationInPanel:Boolean=false,diagnostics:@Composable ()->Unit) {
    if(!controller.profiles.debugBuild) return
    val state by controller.state.collectAsState()
    val services by controller.profiles.services.collectAsState()
    val tasks by services.tasks.state.collectAsState()
    val rewards by services.rewards.state.collectAsState()
    val ivy by services.ivy.state.collectAsState()
    val scope=rememberCoroutineScope()
    LaunchedEffect(host) {controller.hostChanged(host)}
    LaunchedEffect(state.open,services.epoch) {if(state.open) controller.refreshStorage()}
    if(!state.open) {Box(Modifier.fillMaxSize());return}
    val prompt=state.confirmation
    LaunchedEffect(prompt?.token) {if(prompt!=null) controller.confirmationPresented(host,confirmationInPanel)}
    val input=Modifier.fillMaxSize().semantics {contentDescription="Unified Developer Debug Panel"}
        .pointerInput(controller,host) {awaitPointerEventScope {while(true) {
            val event=awaitPointerEvent(PointerEventPass.Initial)
            if(event.changes.any {it.pressed!=it.previousPressed}) controller.inputObserved(host,event.type.toString())
        }}}
    if(confirmationInPanel && prompt!=null) {
        // Keep the canvas/owner stable, but paint only the compact card near its top.
        Box(input.padding(top=24.dp),contentAlignment=Alignment.TopCenter) {
            DeveloperConfirmationCard(prompt.action,controller::cancel,{scope.launch {controller.confirm(prompt.token)}})
        }
    } else {
        EnchantedPanel(input,GardenPalette.MagicGold) {
            Column(Modifier.fillMaxSize().padding(20.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("Developer tools",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold,modifier=Modifier.weight(1f))
                    Button(onClick=controller::close,enabled=!state.busy) {Text("Close DEV")}
                }
                Text(if(services.isTest) "CURRENT TEST PROFILE: ${services.id}" else "PROTECTED PLAYER PROFILE - reset unavailable",color=GardenPalette.Parchment)
                services.blocked?.let {Text(it,color=GardenPalette.TomatoCoral)}
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Button(onClick={controller.section(true)}) {Text("Diagnostics")}
                    Button(onClick={controller.section(false)}) {Text("Safe resets")}
                }
                if(state.diagnostics) {
                    diagnostics()
                    RunePreviewControls(services.isTest,services.epoch)
                    OnboardingControls(services)
                    VolumeSpikeControls()
                    AudioControls()
                    RoomDimControls()
                    Text("Ivy Diagnostics",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
                    Text("Saved Ivy: ${ivy.snapshot.strokes.size} (includes unresolved records)",color=GardenPalette.Parchment)
                    Button(onClick={controller.request(DeveloperAction.RemoveIvy)},
                        enabled=ivy.ready && state.storageReady && !state.busy && services.blocked==null) {Text("Remove All Ivy")}
                    var hintPreview by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.hintPreview) }
                    Text("Ivy hint preview (Full Space toolbar, display only): ${hintPreview?.name ?: "off"}",color=GardenText.Supporting)
                    Button(onClick={com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.cycleHintPreview();hintPreview=com.ivory.magicgardenspatial.content.roomgarden.RoomIvySession.hintPreview}) {Text("Next Ivy hint")}
                } else {
                    Text("Verified backups are required. Placements and historical backups are preserved. Reset Test Progress also clears all test Ivy; Tasks and Rewards alone retain it.",color=GardenPalette.Parchment)
                    Text("Tasks: ${tasks.totalCount}; nourishment: ${rewards.bottle?.let {"${it.energy}/${it.requiredEnergy}"} ?: "complete"}; Ivy unlocked capacity: ${rewards.ivyCapacity}",color=GardenPalette.SageGreen)
                    Button(onClick={controller.request(if(services.isTest) DeveloperAction.ReturnPlayer else DeveloperAction.CreateTest)},
                        enabled=state.storageReady && !state.busy && services.blocked==null) {
                        Text(if(services.isTest) "Return to protected player" else "Use isolated test profile")
                    }
                    for(action in listOf(DeveloperAction.Tasks,DeveloperAction.Rewards,DeveloperAction.All)) {
                        Button(onClick={controller.request(action)},enabled=services.isTest && state.storageReady && !state.busy && services.blocked==null) {Text(action.title)}
                    }
                    if(!state.storageReady) Text("Reset disabled: insufficient storage for verified backup, or storage check pending.",color=GardenPalette.TomatoCoral)
                    Button(onClick={scope.launch {controller.refreshStorage()}},enabled=!state.busy) {Text("Recheck storage")}
                }
                if(state.busy) Text("Preparing and verifying backup; do not close the app...",color=GardenPalette.MagicGold)
                state.message?.let {Text(it,color=GardenPalette.Parchment)}
            }
        }
    }
    if(!confirmationInPanel) prompt?.let {
        AlertDialog(onDismissRequest=controller::cancel,title={Text("Confirm ${prompt.action.title}")},
            content={ConfirmationBody(prompt,services.isTest,services.id)},
            buttons={ConfirmationButtons(controller) {scope.launch {controller.confirm(prompt.token)}}})
    }
}

@Composable
private fun ConfirmationBody(prompt:DeveloperConfirmation,isTest:Boolean,id:String) {
    val message=prompt.action.affected+"\nA verified backup will be retained. Designer JSON, spatial layouts and HUD poses are preserved. "+
        (if(prompt.action==DeveloperAction.RemoveIvy) "Timers are unchanged. " else "A running timer is paused without a reward. ")+
        (if(prompt.action.clearsIvy) "All current-profile Ivy will be removed. " else "Drawn Ivy is preserved. ")+"Target: "+
        (if(isTest) "CURRENT TEST $id" else if(prompt.action==DeveloperAction.RemoveIvy) "CURRENT PLAYER (Ivy only)" else "protected player (copy only; no reset)")
    Text(message)
}

@Composable
private fun ConfirmationButtons(controller:DeveloperPanelController,onConfirm:()->Unit) {
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        Button(onClick=controller::cancel,modifier=Modifier.confirmationBounds("cancel")) {Text("Cancel")}
        Button(onClick=onConfirm,modifier=Modifier.confirmationBounds("confirm")) {Text("Confirm developer operation")}
    }
}

/**
 * D8: DEV-only, visual-only Magic Tree rune preview. Hidden for the protected player profile; it only
 * changes what the ring draws and never calls rewards, claims or persistence.
 */
@Composable
private fun RunePreviewControls(isTest:Boolean,epoch:String) {
    Text("Rune ring preview (visual only)",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
    if(!isTest) {Text("Available in an isolated test profile only.",color=GardenPalette.Parchment);return}
    val preview by RuneVfxPreview.state.collectAsState()
    val active=preview.epoch==epoch
    Text("Showing: ${if(active) preview.mode.name else "Live"}${if(active && preview.mode==RuneVfxPreview.Mode.Partial) " ${(preview.fraction*100).toInt()}%" else ""}; dormant: ${if(active) preview.dormant.label else RuneVfxStyle.DefaultDormant.label}",
        color=GardenPalette.Parchment)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={RuneVfxPreview.set(RuneVfxPreview.Mode.Live,epoch)}) {Text("Live")}
        Button(onClick={RuneVfxPreview.set(RuneVfxPreview.Mode.Dormant,epoch)}) {Text("Dormant")}
        Button(onClick={RuneVfxPreview.setPartial(0.35,epoch)}) {Text("35%")}
        Button(onClick={RuneVfxPreview.stepSegment(epoch)}) {Text("+1 segment")}
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={RuneVfxPreview.set(RuneVfxPreview.Mode.Ready,epoch)}) {Text("Ready")}
        Button(onClick={RuneVfxPreview.set(RuneVfxPreview.Mode.Complete,epoch)}) {Text("Complete")}
        Button(onClick={RuneVfxPreview.set(RuneVfxPreview.Mode.Unavailable,epoch)}) {Text("Unavailable")}
        Button(onClick={RuneVfxPreview.cycleDormant(epoch)}) {Text("Dormant style")}
    }
    // Phase D QA tuning: Ready halo strength / breathing amplitude (visual only, this test epoch only).
    // Halo/Breath buttons also switch the preview to Ready, because the halo only exists at Ready.
    val status by RuneVfxStatus.ready.collectAsState()
    val ready=status.values.any {it}
    Text(if(status.isEmpty()) "当前状态：树未显示" else if(ready) "当前状态：Ready" else "当前状态：未 Ready",
        style=PicoTheme.typography.titleMedium,color=if(ready) GardenPalette.MagicGold else GardenPalette.Parchment)
    val halo=RuneVfxPreview.halo(preview,true,epoch)
    Text("Ready halo: %.2f, breathing ±%.2f (range %.2f–%.2f; halo 0–1.0, breathing 0–0.4).".format(halo.opacity,halo.breath,halo.low,halo.high),
        color=GardenPalette.Parchment)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={RuneVfxPreview.adjustHalo(-RuneVfxPreview.HALO_STEP,0f,epoch)}) {Text("Halo -")}
        Button(onClick={RuneVfxPreview.adjustHalo(RuneVfxPreview.HALO_STEP,0f,epoch)}) {Text("Halo +")}
        Button(onClick={RuneVfxPreview.adjustHalo(0f,-RuneVfxPreview.BREATH_STEP,epoch)}) {Text("Breath -")}
        Button(onClick={RuneVfxPreview.adjustHalo(0f,RuneVfxPreview.BREATH_STEP,epoch)}) {Text("Breath +")}
    }
    // Seed celebration QA pacing (test profile only; the Player always plays at 1×, no hold).
    val pacing=RuneVfxPreview.pacing(preview,true,epoch)
    Text("At Ready the seed hovers in the hollow; the replay starts from the hover (outside Ready, from inside the hollow). " +
        "Visual only; nothing is granted. Slow motion: ${if(pacing.slow>1f) "${pacing.slow.toInt()}×" else "off"}; hold at top: ${if(pacing.holdMs>0) "${pacing.holdMs/1000} s" else "off"}.",
        color=GardenPalette.Parchment)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={RuneSeedCelebrations.preview(epoch)}) {Text("Replay seed rise")}
        Button(onClick={RuneVfxPreview.toggleSlow(epoch)}) {Text(if(pacing.slow>1f) "Slow motion: on" else "Slow motion: off")}
        Button(onClick={RuneVfxPreview.toggleHold(epoch)}) {Text(if(pacing.holdMs>0) "Hold at top: on" else "Hold at top: off")}
    }
}

/**
 * 5B: DEV-only onboarding tools. The preview is display only; "Restart" rewrites only the guide flags of
 * the CURRENT isolated test profile. Neither touches tasks, rewards or the protected player profile.
 */
/** v1.1 audio layer: the global setting (in memory until a player setting exists) and how often each event fired. */
/** v1.1 DEV spike: dim the real room behind the garden. In memory only; applies to the next Enter Garden. */
@Composable
private fun RoomDimControls() {
    val spike=com.ivory.magicgardenspatial.ui.developer.RoomDimSpike
    val context=androidx.compose.ui.platform.LocalContext.current
    var chosen by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(spike.read(context)) }
    Text("Room dim spike (garden)",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
    Text("Garden brightness in this run: ${spike.applied.label}. After the app is closed and opened again: ${chosen.label}. "+
        "What it does to the real room is not documented; look on the headset.",color=GardenPalette.Parchment)
    Button(onClick={chosen=spike.next(context)}) {Text("Room dim: next (needs app restart)")}
}

@Composable
private fun AudioControls() {
    val player=com.ivory.magicgardenspatial.domain.audio.GardenAudio.player
    val settings by player.settings.collectAsState()
    var counts by remember {mutableStateOf("")}
    Text("Audio",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
    Text("Sound: ${if(settings.muted) "muted" else "on"}, volume ${(settings.volume*100).toInt()}%. "+
        "Engine: ${if(player.engine===com.ivory.magicgardenspatial.domain.audio.SilentAudioEngine) "silent (no files in assets/audio)" else "sound files"}. "+
        "Music: ${if(settings.music) "on" else "off"} (plays in the garden only).",color=GardenPalette.Parchment)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={player.setMuted(!settings.muted)}) {Text(if(settings.muted) "Unmute sound" else "Mute sound")}
        Button(onClick={player.stepVolume(-1)}) {Text("Volume -")}
        Button(onClick={player.stepVolume(1)}) {Text("Volume +")}
        Button(onClick={counts=com.ivory.magicgardenspatial.domain.audio.GardenSound.entries.joinToString {"${it.name} ${player.firedCount(it)}"}}) {Text("Show sound events")}
    }
    if(counts.isNotEmpty()) Text(counts,color=GardenText.Supporting)
}
/** v1.1 feasibility spike: display only, in memory only; resets to off when the app restarts. */
@Composable
private fun VolumeSpikeControls() {
    val spike=com.ivory.magicgardenspatial.ui.developer.VolumeSizeSpike
    val preset=spike.selected.value
    val context=androidx.compose.ui.platform.LocalContext.current
    var report by androidx.compose.runtime.remember {androidx.compose.runtime.mutableStateOf("")}
    Text("Volume size spike (Workspace)",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
    Text("Size: ${preset?.let {"${it.name} ${it.widthDp} x ${it.heightDp} x ${it.depthDp} dp"} ?: "off (shipped)"}. Plants and saves are not moved.",color=GardenPalette.Parchment)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={spike.next()}) {Text("Volume spike: next size")}
        Button(onClick={report=spike.report("dev")}) {Text("Volume spike: measure")}
    }
    if(preset!=null) Button(onClick={spike.forceResize(context,preset)}) {Text("Volume spike: force resize")}
    if(report.isNotEmpty()) Text(report,color=GardenText.Supporting)
}
@Composable
private fun OnboardingControls(services:com.ivory.magicgardenspatial.platform.GardenDataServices) {
    Text("Onboarding guide",style=PicoTheme.typography.titleMedium,color=GardenPalette.MagicGold)
    val flags by services.onboarding.state.collectAsState()
    val preview=com.ivory.magicgardenspatial.ui.onboarding.OnboardingPreview.step.value
    Text("Guide: ${flags?.let {"${it.origin.name.lowercase()}, finished=${it.finished.name.lowercase()}, welcome=${it.welcomeSeen}, seed=${it.todoSeedPlanted}, otherSpace=${it.otherSpaceSeen}, pomodoro=${it.pomodoroIntroSeen}"} ?: "unavailable (off)"}; preview: ${preview?.name ?: "off"}",
        color=GardenPalette.Parchment)
    if(!services.isTest) {Text("Available in an isolated test profile only.",color=GardenPalette.Parchment);return}
    val scope=rememberCoroutineScope()
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Button(onClick={com.ivory.magicgardenspatial.ui.onboarding.OnboardingPreview.next()}) {Text("Guide preview: next step")}
        Button(onClick={com.ivory.magicgardenspatial.ui.onboarding.OnboardingPreview.reset();scope.launch {services.onboarding.restart()}}) {Text("Restart onboarding guide")}
    }
    // v1.1 attention cues (display only). Each preview step pulses the Magic Tree panel and highlights that
    // step's target: a gold border on the control, or stars around the plant to open. Values: GuideAttentionTuning.
    val tuning=com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionTuning
    Text("Attention cues: panel pulse ${tuning.PULSE_COUNT} x ${tuning.PULSE_PERIOD_MS} ms, strength ${tuning.PULSE_BORDER_ALPHA}; "+
        "button glow strength ${tuning.TARGET_GLOW_ALPHA}; ${tuning.SPARKLE_COUNT} stars of ${(tuning.SPARKLE_SIZE_M*1000).toInt()} mm "+
        "(Full x${tuning.SPARKLE_FULL_SCALE}). Each 'Guide preview: next step' shows that step's cues.",
        color=GardenPalette.Parchment)
    Button(onClick={com.ivory.magicgardenspatial.ui.onboarding.GuideAttentionPreview.replayPulse()}) {Text("Replay guide pulse")}
}
