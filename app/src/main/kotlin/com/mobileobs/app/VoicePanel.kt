package com.mobileobs.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import com.mobileobs.core.ObsGradient
import com.mobileobs.media.RecordingService
import com.mobileobs.media.VoiceMonitor
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.VoicePreset
import com.mobileobs.domain.VoiceSettings
import com.mobileobs.media.Mixer
import com.mobileobs.media.Voice

private fun prefs(context: Context) = context.getSharedPreferences("voice", 0)

fun loadVoice(context: Context): VoiceSettings {
    val p = prefs(context)
    return VoiceSettings(
        p.getBoolean("on", false),
        VoicePreset.entries.firstOrNull { it.name == p.getString("preset", null) } ?: VoicePreset.ROBOT,
        p.getFloat("intensity", 0.7f), p.getFloat("pitch", 0f), p.getFloat("balance", 1f),
    )
}

fun saveVoice(context: Context, s: VoiceSettings) {
    prefs(context).edit().putBoolean("on", s.on).putString("preset", s.preset.name)
        .putFloat("intensity", s.intensity).putFloat("pitch", s.pitch).putFloat("balance", s.balance).apply()
}

@Composable
fun VoiceDialog(close: () -> Unit) {
    val s by Voice.settings.collectAsStateWithLifecycle()
    val mixer by Mixer.settings.collectAsStateWithLifecycle()
    val meters by Mixer.meters.collectAsStateWithLifecycle()
    fun set(value: VoiceSettings) { Voice.settings.value = value }
    Dialog(close) {
        Surface(Modifier.clip(MaterialTheme.shapes.large).background(ObsGradient), color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface, shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Войсченджер", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(s.on, { set(s.copy(on = it)) })
                }
                VoicePreset.entries.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { preset ->
                            val selected = preset == s.preset
                            Surface(onClick = { set(s.copy(preset = preset)) },
                                modifier = Modifier.weight(1f).height(48.dp), shape = MaterialTheme.shapes.medium,
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.outlineVariant)) {
                                Box(contentAlignment = Alignment.Center) { Text(preset.title) }
                            }
                        }
                    }
                }
                VoiceCheck()
                Text("Интенсивность ${(s.intensity * 100).toInt()}%")
                Slider(s.intensity, { set(s.copy(intensity = it)) })
                Text("Pitch: %+.1f полутона".format(s.pitch))
                Slider(s.pitch, { set(s.copy(pitch = it)) }, valueRange = -12f..12f)
                Text("Original ${((1 - s.balance) * 100).toInt()}% / Effect ${(s.balance * 100).toInt()}%")
                Slider(s.balance, { set(s.copy(balance = it)) })
                Text("Уровень микрофона")
                LinearProgressIndicator(progress = { meters.mic.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp))
                Text(when {
                    !mixer.micOn -> "Микрофон выключен в микшере"
                    mixer.micMute -> "Микрофон заглушён (Mute)"
                    else -> "Микрофон: ${meters.micState}. Уровень виден только во время захвата."
                }, style = MaterialTheme.typography.bodySmall)
                Row {
                    TextButton({ set(VoiceSettings(on = s.on, preset = s.preset)) }) { Text("Сбросить настройки") }
                    Spacer(Modifier.weight(1f))
                    TextButton(close) { Text("Готово") }
                }
            }
        }
    }
}

/** Прослушать себя: записать фразу или слушать в наушниках вживую. */
@Composable
private fun VoiceCheck() {
    val context = LocalContext.current
    val mode by VoiceMonitor.mode.collectAsStateWithLifecycle()
    val level by VoiceMonitor.level.collectAsStateWithLifecycle()
    val error by VoiceMonitor.error.collectAsStateWithLifecycle()
    val hasSample by VoiceMonitor.hasSample.collectAsStateWithLifecycle()
    // Во время записи или эфира микрофон и динамик попали бы в передачу
    val busy by RecordingService.running.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var denied by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        denied = !granted
        if (granted) pending?.invoke()
        pending = null
    }
    fun withMic(action: () -> Unit) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pending = action; ask.launch(Manifest.permission.RECORD_AUDIO) }
    }
    // Закрыли окно или свернули приложение: микрофон освобождаем
    LifecycleStartEffect(Unit) { onStopOrDispose { VoiceMonitor.stop() } }
    LaunchedEffect(busy) { if (busy) VoiceMonitor.stop() }

    Text("Проверить голос", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            when (mode) {
                VoiceMonitor.Mode.RECORDING -> VoiceMonitor.finishRecording()
                VoiceMonitor.Mode.PLAYING -> VoiceMonitor.stop()
                else -> withMic { VoiceMonitor.record() }
            }
        }, Modifier.weight(1f), enabled = !busy) {
            Text(when (mode) {
                VoiceMonitor.Mode.RECORDING -> "Готово, слушать"
                VoiceMonitor.Mode.PLAYING -> "Остановить"
                else -> "Записать фразу"
            }, maxLines = 1)
        }
        OutlinedButton({ VoiceMonitor.play() }, enabled = !busy && hasSample && mode == VoiceMonitor.Mode.IDLE) {
            Text("Ещё раз", maxLines = 1)
        }
    }
    OutlinedButton({
        if (mode == VoiceMonitor.Mode.LIVE) VoiceMonitor.stop() else withMic { VoiceMonitor.live(context) }
    }, Modifier.fillMaxWidth(), enabled = !busy) {
        Text(if (mode == VoiceMonitor.Mode.LIVE) "Выключить прослушку" else "Слушать вживую (в наушниках)")
    }
    if (mode != VoiceMonitor.Mode.IDLE) LinearProgressIndicator(progress = { level },
        modifier = Modifier.fillMaxWidth().height(6.dp))
    val note = when {
        busy -> "Идёт захват экрана. Проверка голоса доступна после остановки."
        denied -> "Нет доступа к микрофону. Разрешите его в настройках приложения."
        error.isNotEmpty() -> error
        mode == VoiceMonitor.Mode.RECORDING -> "Говорите, до 7 секунд"
        else -> "Пресет и ползунки можно менять во время прослушивания"
    }
    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
