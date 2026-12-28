package com.mobileobs.app

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun ScreenHeader(icon: ImageVector, title: String, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        if (!isPhone()) {
            Icon(icon, null, Modifier.size(32.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, maxLines = 1)
        }
        actions()
    }
}

@Composable
fun Frame(modifier: Modifier, selected: Boolean = false, content: @Composable () -> Unit) =
    Surface(modifier, shape = MaterialTheme.shapes.large, content = content,
        border = BorderStroke(if (selected) 2.dp else 1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))

@Composable
fun RowScope.Tool(icon: ImageVector, text: String, enabled: Boolean, click: () -> Unit) {
    FilledTonalButton(click, Modifier.weight(1f).height(60.dp), enabled = enabled,
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(2.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(text, maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun ScenesScreen(vm: StudioViewModel) {
    val scenes by vm.scenes.collectAsStateWithLifecycle(emptyList())
    val active by vm.activeId.collectAsStateWithLifecycle(null)
    var renaming by remember { mutableStateOf<Long?>(null) }
    var doomed by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    val current = scenes.find { it.id == active }
    val left: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Frame(Modifier.weight(1f).fillMaxWidth()) { Stage(vm, null, Modifier.fillMaxSize()) {} }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val id = current?.id ?: 0L
                Tool(Icons.Rounded.ArrowUpward, "Выше", current != null) { vm.moveScene(scenes, id, -1) }
                Tool(Icons.Rounded.ArrowDownward, "Ниже", current != null) { vm.moveScene(scenes, id, 1) }
                Tool(Icons.Rounded.ContentCopy, "Дублировать", current != null) { current?.let { vm.duplicate(it) } }
                Tool(Icons.Rounded.Delete, "Удалить", current != null) { doomed = id }
            }
        }
    }
    val right: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(scenes, key = { it.id }) { scene ->
                    var menu by remember { mutableStateOf(false) }
                    Frame(Modifier.fillMaxWidth().clickable { vm.select(scene.id) }, scene.id == active) {
                        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(80.dp, 48.dp).background(Brush.linearGradient(
                                listOf(Color(0xFF08090B), Color(0xFF6B7080), Color(0xFF08090B))),
                                MaterialTheme.shapes.small))
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(scene.name, maxLines = 1)
                                if (scene.id == active) Text("Текущая сцена",
                                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                            }
                            Box {
                                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Меню") }
                                ObsMenu(menu, { menu = false }) {
                                    DropdownMenuItem({ Text("Переименовать") },
                                        { menu = false; name = scene.name; renaming = scene.id })
                                    DropdownMenuItem({ Text("Дублировать") }, { menu = false; vm.duplicate(scene) })
                                    DropdownMenuItem({ Text("Удалить") }, { menu = false; doomed = scene.id })
                                }
                            }
                        }
                    }
                }
            }
            Text("Всего сцен: ${scenes.size}", style = MaterialTheme.typography.bodySmall)
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader(Icons.Rounded.Movie, "Сцены") {
            Button({ vm.add("Сцена ${scenes.size + 1}") }, shape = MaterialTheme.shapes.medium) { Text("+ Добавить сцену") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) {
                val side = minOf(340.dp, maxWidth * 0.4f)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    left(Modifier.weight(1f).fillMaxHeight())
                    right(Modifier.width(side).fillMaxHeight())
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                left(Modifier.weight(1f).fillMaxWidth())
                right(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    renaming?.let { id ->
        ObsDialog(onDismissRequest = { renaming = null },
            title = { Text("Название сцены") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.rename(id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Сохранить") } },
            dismissButton = { TextButton({ renaming = null }) { Text("Отмена") } })
    }
    doomed?.let { id ->
        ObsDialog(onDismissRequest = { doomed = null },
            title = { Text("Удалить сцену и её источники?") },
            confirmButton = { TextButton({ vm.delete(id); doomed = null }) { Text("Удалить") } },
            dismissButton = { TextButton({ doomed = null }) { Text("Отмена") } })
    }
}
