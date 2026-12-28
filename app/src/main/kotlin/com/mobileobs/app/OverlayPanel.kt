package com.mobileobs.app

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.mobileobs.media.AppGate
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.core.Good
import com.mobileobs.core.Live
import com.mobileobs.core.Warn
import com.mobileobs.domain.SceneRepository
import com.mobileobs.domain.VoicePreset
import com.mobileobs.media.Voice
import com.mobileobs.domain.orderByIds
import com.mobileobs.media.Mixer
import com.mobileobs.media.Recorder
import com.mobileobs.media.RecordingService
import com.mobileobs.media.SceneBus
import com.mobileobs.media.Status
import com.mobileobs.media.Streamer

@Composable
fun OverlayPanel(repo: SceneRepository, select: (Long) -> Unit, startCapture: () -> Unit, hide: () -> Unit) {
    val context = LocalContext.current
    val rec by Recorder.state.collectAsStateWithLifecycle()
    val stream by Streamer.state.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val finishing by RecordingService.finishing.collectAsStateWithLifecycle()
    val privacy by SceneBus.privacy.collectAsStateWithLifecycle()
    val direct by SceneBus.directSession.collectAsStateWithLifecycle()
    val audio by Mixer.settings.collectAsStateWithLifecycle()
    val meters by Mixer.meters.collectAsStateWithLifecycle()
    val list by repo.scenes.collectAsStateWithLifecycle(emptyList())
    val active by repo.activeSceneId.collectAsStateWithLifecycle(null)
    val order = remember {
        context.getSharedPreferences("scene_order", 0).getString("ids", "").orEmpty()
            .split(",").mapNotNull { it.toLongOrNull() }
    }
    val mayRecordAudio = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    fun send(action: String) { context.startService(RecordingService.command(context, action)) }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Mobile OBS", style = MaterialTheme.typography.titleMedium, color = Color.White)
                Text("RTMP: " + when {
                    stream.live -> "в эфире, ${stream.networkBps / 1000} кбит/с"
                    stream.active -> stream.status
                    else -> "не подключено"
                }, style = MaterialTheme.typography.labelMedium,
                    color = if (stream.live) Good else if (stream.active) Warn else Color.LightGray)
                if (stream.error.isNotEmpty()) Text(stream.error, color = Live,
                    style = MaterialTheme.typography.labelSmall)
            }
            IconButton(hide) { Icon(Icons.Rounded.Close, "Скрыть панель", tint = Color.White) }
        }

        Card {
            val time = "%02d:%02d".format(rec.seconds / 60, rec.seconds % 60)
            Text(when (rec.status) {
                Status.RECORDING -> "● Запись $time"
                Status.PAUSED -> "Пауза $time"
                Status.SAVING -> "Сохранение…"
                Status.IDLE -> rec.message.ifEmpty { "Запись не идёт" }
            }, color = if (rec.status == Status.RECORDING) Live else Color.White)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rec.status == Status.IDLE) Tile(Icons.Rounded.FiberManualRecord, "Запись", false, !finishing) {
                    if (running) send(RecordingService.RECORD) else startCapture()
                } else {
                    val paused = rec.status == Status.PAUSED
                    Tile(if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                        if (paused) "Дальше" else "Пауза", paused, rec.status != Status.SAVING) {
                        send(RecordingService.PAUSE)
                    }
                    Tile(Icons.Rounded.Stop, "Стоп", false, rec.status != Status.SAVING) { send(RecordingService.STOP) }
                }
                Tile(Icons.Rounded.BlurOn, if (privacy) "Скрыто" else "Приватность", privacy, running && !direct) {
                    SceneBus.privacy.value = !privacy
                }
            }
            if (direct) Text("Прямой захват: приватность и сцены недоступны", color = Warn,
                style = MaterialTheme.typography.labelSmall)
            else if (!running) Text("Приватность доступна после запуска захвата", color = Color.LightGray,
                style = MaterialTheme.typography.labelSmall)
        }

        Card {
            val micOn = audio.micOn && !audio.micMute
            Channel(if (micOn) Icons.Rounded.Mic else Icons.Rounded.MicOff, "Микрофон", micOn, audio.micGain,
                if (!mayRecordAudio) "нет разрешения на звук" else meters.micState,
                { Mixer.settings.value = audio.copy(micOn = true, micMute = micOn) },
                { Mixer.settings.value = audio.copy(micGain = it) })
            val systemOn = audio.systemOn && !audio.systemMute
            Channel(if (systemOn) Icons.Rounded.VolumeUp else Icons.Rounded.VolumeOff, "Система", systemOn,
                audio.systemGain, if (!mayRecordAudio) "нет разрешения на звук" else meters.systemState,
                { Mixer.settings.value = audio.copy(systemOn = true, systemMute = systemOn) },
                { Mixer.settings.value = audio.copy(systemGain = it) })
        }

        VoiceCard()

        AppCard(direct)

        Card {
            Text("Сцены", color = Color.White)
            if (list.isEmpty()) Text("Сцен пока нет: создайте их в приложении", color = Color.LightGray)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                orderByIds(list, order) { it.id }.forEach {
                    FilterChip(it.id == active, { select(it.id) }, { Text(it.name, maxLines = 1) }, enabled = !direct)
                }
            }
        }
    }
}

/** Список прямо в панели: диалоги из оверлея открыть нельзя. */
@Composable
private fun AppCard(direct: Boolean) {
    val context = LocalContext.current
    val choice = currentApp(context)
    var open by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppInfo>>(emptyList()) }
    LaunchedEffect(open) {
        if (open && apps.isEmpty()) apps = withContext(Dispatchers.IO) { launchable(context) }
    }
    fun pick(id: String, label: String) {
        chooseApp(context, id, label)
        open = false
    }
    Card {
        Text("Захват", color = Color.White)
        OutlinedButton({ open = !open }, Modifier.fillMaxWidth(), enabled = !direct) {
            Text(if (choice.first.isEmpty()) "Весь экран ▾" else "${choice.second} ▾", maxLines = 1)
        }
        if (direct) Text("Для смены приложения выберите его до запуска захвата", color = Warn,
            style = MaterialTheme.typography.labelSmall)
        else if (choice.first.isNotEmpty()) Text(
            if (AppGate.allowed(context)) "В кадре старая картинка, пока не откроете приложение"
            else "Дайте доступ к использованию в приложении, иначе кадр не обновится",
            color = Color.LightGray, style = MaterialTheme.typography.labelSmall)
        if (open && !direct) LazyColumn(Modifier.heightIn(max = 240.dp)) {
            item { TextButton({ pick("", "") }) { Text("Весь экран") } }
            items(apps, key = { it.id }) { app ->
                Row(Modifier.fillMaxWidth().clickable { pick(app.id, app.label) }.padding(6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Image(app.icon, null, Modifier.size(32.dp))
                    Text(app.label, Modifier.padding(start = 10.dp), color = Color.White, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun VoiceCard() {
    val voice by Voice.settings.collectAsStateWithLifecycle()
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Войсченджер", color = Color.White)
                Text(if (voice.on) voice.preset.title else "Выкл", color = Color.LightGray,
                    style = MaterialTheme.typography.labelSmall)
            }
            Switch(voice.on, { Voice.settings.value = voice.copy(on = it) })
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VoicePreset.entries.forEach {
                // Нажатие на пресет сразу включает эффект
                FilterChip(voice.on && voice.preset == it,
                    { Voice.settings.value = voice.copy(on = true, preset = it) }, { Text(it.title) })
            }
        }
        if (voice.on) {
            Text("Интенсивность ${(voice.intensity * 100).toInt()}%", color = Color.White,
                style = MaterialTheme.typography.labelMedium)
            Slider(voice.intensity, { Voice.settings.value = voice.copy(intensity = it) }, Modifier.height(28.dp))
            Text("Pitch %+.1f".format(voice.pitch), color = Color.White, style = MaterialTheme.typography.labelMedium)
            Slider(voice.pitch, { Voice.settings.value = voice.copy(pitch = it) }, Modifier.height(28.dp),
                valueRange = -12f..12f)
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.08f))
        .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp), content = content,
)

@Composable
private fun RowScope.Tile(icon: ImageVector, label: String, on: Boolean, enabled: Boolean, click: () -> Unit) {
    FilledTonalButton(click, Modifier.weight(1f).height(60.dp), enabled = enabled,
        shape = RoundedCornerShape(18.dp), contentPadding = PaddingValues(4.dp),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = if (on) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.1f),
            contentColor = Color.White)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null)
            Text(label, maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun Channel(icon: ImageVector, title: String, on: Boolean, gain: Float, state: String,
    toggle: () -> Unit, setGain: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledIconToggleButton(on, { toggle() }) { Icon(icon, "$title: включить или выключить") }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text("$title ${(gain * 100).toInt()}%", color = Color.White)
            Text(state, color = Color.LightGray, style = MaterialTheme.typography.labelSmall, maxLines = 2)
        }
    }
    Slider(gain, setGain, Modifier.height(28.dp), valueRange = 0f..2f)
}
