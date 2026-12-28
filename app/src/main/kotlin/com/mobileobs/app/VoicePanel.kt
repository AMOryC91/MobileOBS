package com.mobileobs.app

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
        Surface(shape = MaterialTheme.shapes.large,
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
