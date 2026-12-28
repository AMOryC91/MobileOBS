package com.mobileobs.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import com.mobileobs.core.Warn
import com.mobileobs.domain.LayerType
import com.mobileobs.media.Status
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import com.mobileobs.core.Good
import com.mobileobs.core.Live
import com.mobileobs.media.Recorder
import com.mobileobs.media.Streamer
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.media.Mixer

/** Главный экран: предпросмотр и только самое нужное вокруг него. */
@Composable
fun StudioScreen(vm: StudioViewModel, openStreaming: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    var dialog by rememberSaveable { mutableStateOf("") }
    val controls: @Composable ColumnScope.() -> Unit = {
        RecordingPanel(vm)
        StreamButton(vm, openStreaming)
        OutlinedButton(openStreaming, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) { Text("Настройки RTMP") }
    }
    val scenes: @Composable ColumnScope.() -> Unit = {
        val list by vm.scenes.collectAsStateWithLifecycle(emptyList())
        val active by vm.activeId.collectAsStateWithLifecycle(null)
        list.forEach {
            Surface(Modifier.fillMaxWidth().clickable { vm.select(it.id) }, shape = MaterialTheme.shapes.small,
                color = if (it.id == active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant) {
                Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp, 28.dp).background(Brush.linearGradient(
                        listOf(Color(0xFF090920), Color(0xFF4327C9), Color(0xFF090920))), MaterialTheme.shapes.small))
                    Text(it.name, Modifier.weight(1f).padding(start = 8.dp), maxLines = 1)
                    IconButton({ dialog = "scenes" }) { Icon(Icons.Rounded.MoreVert, "Изменить сцены") }
                }
            }
        }
        TextButton({ vm.add("Сцена ${list.size + 1}") }) { Text("+ Сцена") }
    }
    val sources: @Composable ColumnScope.() -> Unit = {
        val layers by vm.layers.collectAsStateWithLifecycle(emptyList())
        layers.sortedByDescending { it.order }.forEach { l ->
            Row(Modifier.fillMaxWidth().clickable { selected = l.id }, verticalAlignment = Alignment.CenterVertically) {
                Icon(when (l.type) {
                    LayerType.SCREEN -> Icons.Rounded.DesktopWindows
                    LayerType.CAMERA -> Icons.Rounded.PhotoCamera
                    LayerType.TEXT -> Icons.Rounded.TextFields
                    LayerType.COLOR -> Icons.Rounded.Palette
                    else -> Icons.Rounded.Image
                }, null, Modifier.padding(end = 8.dp).size(18.dp))
                Text(l.name, Modifier.weight(1f), maxLines = 1,
                    color = if (l.id == selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface)
                IconButton({ vm.saveLayer(l.copy(visible = !l.visible)) }, Modifier.size(36.dp)) {
                    Icon(if (l.visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff, "Показать", Modifier.size(20.dp))
                }
                IconButton({ vm.saveLayer(l.copy(locked = !l.locked)) }, Modifier.size(36.dp)) {
                    Icon(if (l.locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, "Замок", Modifier.size(20.dp))
                }
            }
        }
        TextButton({ dialog = "sources" }) { Text("+ Добавить / настроить") }
    }
    val mixer: @Composable ColumnScope.() -> Unit = {
        val s by Mixer.settings.collectAsStateWithLifecycle()
        val m by Mixer.meters.collectAsStateWithLifecycle()
        Strip("Система", s.systemOn, s.systemMute, s.systemGain, m.system,
            { Mixer.settings.value = s.copy(systemOn = it) },
            { Mixer.settings.value = s.copy(systemMute = it) },
            { Mixer.settings.value = s.copy(systemGain = it) })
        Strip("Микрофон", s.micOn, s.micMute, s.micGain, m.mic,
            { Mixer.settings.value = s.copy(micOn = it) },
            { Mixer.settings.value = s.copy(micMute = it) },
            { Mixer.settings.value = s.copy(micGain = it) })
    }
    val preview: @Composable (Modifier) -> Unit = { modifier ->
        Surface(modifier, color = Color.Black, shape = MaterialTheme.shapes.medium,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            val rec by Recorder.state.collectAsStateWithLifecycle()
            val live by Streamer.state.collectAsStateWithLifecycle()
            val busy = live.active || rec.status != Status.IDLE
            Box {
                Stage(vm, selected, Modifier.fillMaxSize()) { selected = it }
                Badge("Предпросмотр", MaterialTheme.colorScheme.primary, Modifier.align(Alignment.TopStart))
                Badge(if (live.active) "Эфир" else if (rec.status == Status.PAUSED) "Пауза"
                    else if (busy) "Запись" else "Готово", if (busy) Live else Good,
                    Modifier.align(Alignment.BottomStart))
            }
        }
    }
    val gap = Arrangement.spacedBy(8.dp)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight && maxWidth >= 840.dp && maxHeight >= 480.dp) {
            val bottom = minOf(240.dp, maxHeight * 0.45f)
            Row(horizontalArrangement = gap) {
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    Row(Modifier.height(bottom), horizontalArrangement = gap) {
                        Box3("Сцены", Modifier.weight(1f), scenes)
                        Box3("Источники", Modifier.weight(1.2f), sources)
                        Box3("Звук", Modifier.weight(1.4f), mixer)
                    }
                }
                Column(Modifier.width(260.dp), verticalArrangement = gap) {
                    var side by rememberSaveable { mutableStateOf(0) }
                    Surface(Modifier.weight(1f), shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Column {
                            TabRow(side) {
                                listOf("Управление", "Источники").forEachIndexed { i, t ->
                                    Tab(side == i, { side = i }, text = { Text(t, maxLines = 1, style = MaterialTheme.typography.labelMedium) },
                                        icon = { Icon(if (i == 0) Icons.Rounded.PlayArrow else Icons.Rounded.Layers, null) })
                                }
                            }
                            key(side) {
                                Column(Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                                    verticalArrangement = gap) {
                                    if (side == 0) controls() else Sources(vm, selected) { selected = it }
                                }
                            }
                        }
                    }
                    Box3("Информация", Modifier.height(bottom)) { Info() }
                }
            }
        } else {
            var tab by rememberSaveable { mutableStateOf(0) }
            val titles = listOf("Управление", "Сцены", "Источники", "Звук")
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m) {
                    ScrollableTabRow(tab, edgePadding = 0.dp) {
                        titles.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(t, maxLines = 1) }) }
                    }
                    Box3(titles[tab], Modifier.weight(1f).fillMaxWidth(),
                        listOf(controls, scenes, sources, mixer)[tab])
                }
            }
            if (maxWidth > maxHeight) Row(horizontalArrangement = gap) {
                preview(Modifier.weight(1f).fillMaxHeight())
                panel(Modifier.width(this@BoxWithConstraints.maxWidth * 0.42f).fillMaxHeight())
            } else Column(verticalArrangement = gap) {
                preview(Modifier.fillMaxWidth().height(minOf(this@BoxWithConstraints.maxWidth * 0.62f, this@BoxWithConstraints.maxHeight * 0.45f)))
                panel(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
    if (dialog.isNotEmpty()) AlertDialog(
        onDismissRequest = { dialog = "" },
        confirmButton = { TextButton({ dialog = "" }) { Text("Готово") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (dialog == "scenes") Scenes(vm) else Sources(vm, selected) { selected = it }
            }
        },
    )
}

@Composable
private fun Box3(title: String, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxHeight(), shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(10.dp)) {
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(when (title) {
                    "Сцены" -> Icons.Rounded.Layers
                    "Источники" -> Icons.Rounded.AddBox
                    "Звук" -> Icons.Rounded.GraphicEq
                    "Информация" -> Icons.Rounded.Info
                    else -> Icons.Rounded.PlayArrow
                }, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(title, Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleSmall)
            }
            key(title) {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
            }
        }
    }
}

@Composable
private fun Strip(
    title: String, on: Boolean, mute: Boolean, gain: Float, level: Float,
    setOn: (Boolean) -> Unit, setMute: (Boolean) -> Unit, setGain: (Float) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconButton({ setOn(!on) }, Modifier.size(36.dp)) {
            Icon(if (title == "Микрофон") (if (on) Icons.Rounded.Mic else Icons.Rounded.MicOff)
                else (if (on) Icons.Rounded.PhoneAndroid else Icons.Rounded.MobileOff), "Вкл/выкл источник",
                tint = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
        }
        Text(title, Modifier.weight(1f), maxLines = 1)
        Text("${(gain * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        IconButton({ setMute(!mute) }) {
            Icon(if (mute) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp, "Mute",
                tint = if (mute) Live else MaterialTheme.colorScheme.onSurface)
        }
    }
    Slider(gain, setGain, Modifier.height(24.dp), valueRange = 0f..2f)
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val n = 24
        val step = size.width / n
        repeat(n) { i ->
            val c = if (i >= 21) Live else if (i >= 17) Warn else Good
            drawRect(if (i < level.coerceIn(0f, 1f) * n) c else c.copy(alpha = 0.15f),
                Offset(i * step, 0f), Size(step * 0.75f, size.height))
        }
    }
}

@Composable
private fun Info() {
    val rec by Recorder.state.collectAsStateWithLifecycle()
    val st by Streamer.state.collectAsStateWithLifecycle()
    listOf("FPS эфира" to "${st.fps}", "Битрейт" to "${st.encoderBps / 1000} кбит/с",
        "Потеряно кадров" to "${st.droppedVideo}",
        "Время записи" to "%02d:%02d".format(rec.seconds / 60, rec.seconds % 60)).forEach { (k, v) ->
        Row { Text(k, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Text(v, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun Badge(text: String, dot: Color, modifier: Modifier) {
    Surface(modifier.padding(8.dp), shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Row(Modifier.padding(10.dp, 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
            Text(text, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}
