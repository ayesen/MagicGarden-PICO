package com.ivory.magicgardenspatial.ui.todo.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ivory.magicgardenspatial.domain.todo.*
import com.ivory.magicgardenspatial.ui.designsystem.*
import com.ivory.magicgardenspatial.ui.todo.*
import com.pico.spatial.ui.design.Checkbox
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.hover.spatialHoverEffect

@Composable
internal fun TodoPanel(tasks: TodoTaskState, visible: List<TodoTask>, editor: TodoEditorState, expanded: Boolean,
    onCollapse: ()->Unit,onExpand: ()->Unit,onDraft: (String)->Unit,onEdit: (TodoTask)->Unit,
    onCancel: ()->Unit,onSubmit: ()->Unit,onToggle: (String)->Unit,onDelete: (String)->Unit,
    onReload: ()->Unit,onRestore: ()->Unit,hint: String?=null,charmHint: String?=null) {
    if(!expanded) {
        FloatingCharm(if(tasks.status==TaskStatus.Loading) "…" else "${tasks.incompleteCount} left",
            charmHint ?: "To-Do Tree",GardenPalette.SageGreen,captionColor=if(charmHint!=null) GardenText.Title else GardenPalette.SageGreen,modifier=
            Modifier.fillMaxSize().clip(RoundedCornerShape(GardenSpace.PanelRadius))
                .spatialHoverEffect().semantics { contentDescription="Open To-Do Tree" }.clickable(onClickLabel="Open To-Do Tree",role=Role.Button,onClick=onExpand))
        return
    }
    val enabled=tasks.status==TaskStatus.Ready && !editor.busy
    EnchantedPanel(Modifier.fillMaxSize(),GardenPalette.SageGreen) {
        Column(Modifier.fillMaxSize().padding(GardenSpace.Medium),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(56.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("To-Do Tree",Modifier.weight(1f),color=GardenPalette.MagicGold,fontSize=32.sp,fontFamily=FontFamily.Serif)
                MagicButton("Collapse",onCollapse,compact=true,style=MagicButtonStyle.Quiet,accessibilityLabel="Collapse To-Do Tree")
            }
            Text(TodoList.leftLabel(tasks.incompleteCount),color=GardenPalette.SageGreen,fontSize=GardenType.Body)
            when(tasks.status) {
                TaskStatus.Loading -> Text("Loading your tasks…",color=GardenPalette.Parchment,fontSize=GardenType.Body)
                TaskStatus.Error -> {
                    Text("Tasks could not load. Saved files are preserved.",color=GardenPalette.Parchment,fontSize=GardenType.Body)
                    MagicButton("Retry",onReload,enabled=!editor.busy,compact=true)
                }
                TaskStatus.RecoveryRequired -> {
                    Text("The saved list needs recovery. The backup may be one revision older. The damaged file will be kept.",
                        color=GardenPalette.Parchment,fontSize=GardenType.Caption)
                    MagicButton(if(editor.confirmRecovery) "Confirm restore" else "Restore backup",onRestore,enabled=!editor.busy,compact=true)
                }
                TaskStatus.Ready -> Unit
            }
            if(tasks.status==TaskStatus.Ready) {
                // Yellow field with the same dark ink as the Add task button (GardenField pairs).
                GardenTextField(editor.draft,onDraft,if(editor.editingId==null) "Add a task" else "Edit task title",
                    Modifier.fillMaxWidth().height(72.dp).semantics { contentDescription="Task title" },enabled=enabled)
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    MagicButton(if(editor.editingId==null) "Add task" else "Save title",onSubmit,
                        enabled=enabled,compact=true)
                    if(editor.editingId!=null) MagicButton("Cancel",onCancel,enabled=enabled,compact=true,style=MagicButtonStyle.Quiet)
                }
            }
            val error=editor.error ?: tasks.error
            if(error!=null && tasks.status!=TaskStatus.RecoveryRequired)
                Text(error,color=GardenPalette.TomatoCoral,fontSize=GardenType.Caption,maxLines=2)
            if(visible.isEmpty() && tasks.status==TaskStatus.Ready) {
                // 5B: suggestions fill the draft only; the player still presses Add task. No typing needed.
                Column(Modifier.fillMaxWidth().weight(1f),horizontalAlignment=Alignment.CenterHorizontally,
                    verticalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterVertically)) {
                    Text("A little space for what matters. Try one:",color=GardenPalette.Parchment,fontSize=GardenType.Body,maxLines=1)
                    for(suggestion in com.ivory.magicgardenspatial.ui.onboarding.GuideCopy.taskSuggestions)
                        MagicButton(suggestion,{onDraft(suggestion)},enabled=enabled,compact=true,style=MagicButtonStyle.Quiet,
                            accessibilityLabel="Suggestion: $suggestion",widthOverride=520.dp)
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    items(visible,key={it.id}) { task ->
                        // A ticked task keeps its strike-through, fades, then leaves the list (it stays in the file).
                        val alpha by animateFloatAsState(if(task.completed) 0f else 1f,
                            tween(TodoList.FADE_MS,delayMillis=if(task.completed) (TodoList.LINGER_MS-TodoList.FADE_MS).toInt() else 0),label="task-leave")
                        Row(Modifier.fillMaxWidth().heightIn(min=80.dp).alpha(alpha),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            Checkbox(checked=task.completed,onCheckedChange={onToggle(task.id)},enabled=enabled,
                                modifier=Modifier.semantics { contentDescription="Complete task ${task.id}" })
                            Text(task.title,Modifier.weight(1f),color=if(task.completed) GardenPalette.SageGreen else GardenPalette.Parchment,
                                fontSize=GardenType.Body,maxLines=2,
                                textDecoration=if(task.completed) TextDecoration.LineThrough else TextDecoration.None)
                            MagicButton("Edit",{onEdit(task)},enabled=enabled,compact=true,style=MagicButtonStyle.Quiet,
                                accessibilityLabel="Edit task ${task.id}")
                            MagicButton("Delete",{onDelete(task.id)},enabled=enabled,compact=true,style=MagicButtonStyle.Quiet,
                                accessibilityLabel="Delete task ${task.id}")
                        }
                    }
                }
            }
            // Role line for every player; a guide step replaces it with the next action.
            Text(if(editor.busy) "Saving…" else hint ?: "Finished tasks nourish the Magic Tree.",
                color=if(hint!=null && !editor.busy) GardenText.Title else GardenPalette.SageGreen,fontSize=GardenType.Caption,maxLines=1)
        }
    }
}
