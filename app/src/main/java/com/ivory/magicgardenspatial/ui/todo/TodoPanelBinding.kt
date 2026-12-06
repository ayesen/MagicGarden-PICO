package com.ivory.magicgardenspatial.ui.todo

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.ivory.magicgardenspatial.ui.todo.components.TodoPanel
import kotlinx.coroutines.launch

@Composable
internal fun TodoPanelBinding(controller: TodoPanelController, expanded: Boolean, activeHost: Boolean,
    onCollapse: ()->Unit, onExpand: ()->Unit, hint: String?=null, charmHint: String?=null,
    guideTarget: com.ivory.magicgardenspatial.ui.onboarding.GuideTarget?=null) {
    val scope=rememberCoroutineScope()
    // No invisible TextFields, pointer nodes or keyboard connection in the inactive canvas.
    if(!activeHost) { Box(Modifier.fillMaxSize()); return }
    val tasks by controller.store.state.collectAsState()
    val editor by controller.editor.collectAsState()
    val lingering by controller.lingering.collectAsState()
    TodoPanel(tasks,TodoList.visible(tasks.tasks,lingering),editor,expanded,onCollapse,onExpand,
        onDraft=controller::draft,onEdit=controller::edit,onCancel=controller::cancel,
        onSubmit={ scope.launch { controller.submit() } },
        onToggle={ scope.launch { controller.toggle(it) } },
        onDelete={ scope.launch { controller.delete(it) } },
        onReload={ scope.launch { controller.reload() } },
        onRestore={ if(editor.confirmRecovery) scope.launch { controller.restore() } else controller.confirmRecovery() },
        hint=hint,charmHint=charmHint,guideTarget=guideTarget)
}
