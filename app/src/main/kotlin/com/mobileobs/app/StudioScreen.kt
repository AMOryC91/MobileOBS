package com.mobileobs.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private class Dock(val title: String, val content: @Composable ColumnScope.() -> Unit)

/** Главный экран в стиле OBS: живой предпросмотр и панели вокруг него. */
@Composable
fun StudioScreen(vm: StudioViewModel, openStreaming: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val scenes = Dock("Сцены") { Scenes(vm) }
    val mixer = Dock("Звук") { AudioMixer(stacked = true) }
    val sources = Dock("Источники") { Sources(vm, selected) { selected = it } }
    val controls = Dock("Управление") {
        RecordingPanel(vm)
        OutlinedButton(openStreaming, Modifier.fillMaxWidth()) { Text("Трансляция (RTMP)") }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight && maxWidth >= 600.dp) {
            val side = if (maxWidth >= 840.dp) 300.dp else maxWidth * 0.4f
            val three = maxWidth - side >= 640.dp
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(Modifier.weight(3f).fillMaxWidth(), color = Color.Black,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))) {
                        Stage(vm, selected, Modifier.fillMaxSize().padding(1.dp)) { selected = it }
                    }
                    if (three) Row(Modifier.weight(2f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(scenes, sources, mixer).forEach {
                            Docks(listOf(it), Modifier.weight(if (it === mixer) 1.4f else 1f).fillMaxHeight())
                        }
                    } else Docks(listOf(scenes, mixer), Modifier.weight(2f).fillMaxWidth())
                }
                Docks(listOf(controls, sources), Modifier.width(side).fillMaxHeight())
            }
        } else Column {
            Stage(vm, selected, Modifier.weight(1f).fillMaxWidth()) { selected = it }
            Docks(listOf(controls, scenes, sources, mixer), Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
private fun Docks(docks: List<Dock>, modifier: Modifier) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val index = tab.coerceIn(0, docks.lastIndex)
    Surface(modifier, shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            if (docks.size == 1) {
                Text(docks[0].title, Modifier.padding(12.dp, 8.dp), style = MaterialTheme.typography.titleSmall)
                HorizontalDivider()
            } else TabRow(selectedTabIndex = index) {
                docks.forEachIndexed { i, d ->
                    Tab(selected = i == index, onClick = { tab = i }, text = { Text(d.title, maxLines = 1) })
                }
            }
            key(docks[index].title) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    docks[index].content(this)
                }
            }
        }
    }
}
