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
import com.mobileobs.domain.LayerType
import com.mobileobs.media.SceneBus

@Composable
fun SourcesScreen(vm: StudioViewModel) {
    val scenes by vm.scenes.collectAsStateWithLifecycle(emptyList())
    val active by vm.activeId.collectAsStateWithLifecycle(null)
    val layers by vm.layers.collectAsStateWithLifecycle(emptyList())
    val frame by SceneBus.frameSize.collectAsStateWithLifecycle()
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var tab by rememberSaveable { mutableStateOf(0) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val l = layers.find { it.id == selected }
    val preview: @Composable (Modifier) -> Unit = { m ->
        Frame(m) {
            Box {
                Stage(vm, selected, Modifier.fillMaxSize()) { selected = it }
                Text("${frame.first} × ${frame.second}", Modifier.padding(8.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    val list: @Composable (Modifier) -> Unit = { m ->
        Frame(m) {
            LazyColumn {
                items(layers.sortedByDescending { it.order }, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth()
                        .background(if (item.id == selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { selected = item.id }.padding(start = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(when (item.type) {
                            LayerType.SCREEN -> Icons.Rounded.DesktopWindows
                            LayerType.CAMERA -> Icons.Rounded.PhotoCamera
                            LayerType.TEXT -> Icons.Rounded.TextFields
                            LayerType.COLOR -> Icons.Rounded.Palette
                            LayerType.BROWSER -> Icons.Rounded.Language
                            else -> Icons.Rounded.Image
                        }, null, Modifier.size(20.dp))
                        Text(item.name, Modifier.weight(1f).padding(start = 12.dp), maxLines = 1)
                        IconButton({ vm.saveLayer(item.copy(visible = !item.visible)) }) {
                            Icon(if (item.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, "Видимость")
                        }
                        IconButton({ vm.saveLayer(item.copy(locked = !item.locked)) }) {
                            Icon(if (item.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, "Блокировка")
                        }
                    }
                }
            }
        }
    }
    val tools: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            val free = l != null && !l.locked
            Tool(Icons.Rounded.ContentCopy, "Копия", l != null && l.type != LayerType.SCREEN) {
                l?.let { vm.saveLayer(it.copy(id = 0, name = it.name + " копия", order = layers.maxOf { x -> x.order } + 1)) }
            }
            Tool(Icons.Rounded.ArrowUpward, "Выше", free) { l?.let { vm.move(layers, it.id, 1) } }
            Tool(Icons.Rounded.ArrowDownward, "Ниже", free) { l?.let { vm.move(layers, it.id, -1) } }
            Tool(Icons.Rounded.Delete, "Удалить", free) { l?.let { vm.deleteLayer(it.id) }; selected = null }
        }
    }
    val props: @Composable (Modifier) -> Unit = { m ->
        Frame(m) {
            Column {
                TabRow(tab) {
                    listOf("Свойства", "Фильтры", "Позиция").forEachIndexed { i, t ->
                        Tab(tab == i, { tab = i }, text = { Text(t, maxLines = 1, style = MaterialTheme.typography.labelMedium) })
                    }
                }
                key(tab, selected) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
                        if (l == null) Text("Выберите источник")
                        else if (l.locked && tab != 2) Text("Источник заблокирован")
                        Sources(vm, selected, tab) { selected = it }
                    }
                }
            }
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ScreenHeader(Icons.Rounded.Layers, "Источники") {
            Box {
                OutlinedButton({ menu = true }, shape = MaterialTheme.shapes.medium) {
                    Text((scenes.find { it.id == active }?.name ?: "Сцена") + " ▾", maxLines = 1)
                }
                ObsMenu(menu, { menu = false }) {
                    scenes.forEach { s -> DropdownMenuItem({ Text(s.name) }, { menu = false; selected = null; vm.select(s.id) }) }
                }
            }
            Button({ adding = true }, enabled = active != null, shape = MaterialTheme.shapes.medium) { Text("+ Добавить") }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) {
                val side = minOf(320.dp, maxWidth * 0.38f)
                val bottom = minOf(180.dp, maxHeight * 0.35f)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        preview(Modifier.weight(1f).fillMaxWidth())
                        list(Modifier.height(bottom).fillMaxWidth())
                        tools()
                    }
                    props(Modifier.width(side).fillMaxHeight())
                }
            } else {
                val square = this@BoxWithConstraints.maxWidth * 0.75f
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    preview(Modifier.fillMaxWidth().height(square))
                    list(Modifier.fillMaxWidth().height(200.dp))
                    tools()
                    props(Modifier.fillMaxWidth().height(400.dp))
                }
            }
        }
    }
    if (adding) ObsDialog(
        onDismissRequest = { adding = false },
        confirmButton = { TextButton({ adding = false }) { Text("Готово") } },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Sources(vm, selected, -2) { selected = it } } },
    )
}
