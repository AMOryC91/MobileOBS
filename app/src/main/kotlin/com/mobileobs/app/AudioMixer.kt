package com.mobileobs.app

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.media.Mixer

@Composable
fun AudioMixer(stacked: Boolean = false) {
    val s by Mixer.settings.collectAsStateWithLifecycle()
    val m by Mixer.meters.collectAsStateWithLifecycle()
    val system: @Composable (Modifier) -> Unit = { modifier ->
        Channel(modifier, "Системный звук", s.systemOn, s.systemMute, s.systemGain, m.system, m.systemState,
            { Mixer.settings.value = s.copy(systemOn = it) },
            { Mixer.settings.value = s.copy(systemMute = it) },
            { Mixer.settings.value = s.copy(systemGain = it) })
    }
    val mic: @Composable (Modifier) -> Unit = { modifier ->
        Channel(modifier, "Микрофон", s.micOn, s.micMute, s.micGain, m.mic, m.micState,
            { Mixer.settings.value = s.copy(micOn = it) },
            { Mixer.settings.value = s.copy(micMute = it) },
            { Mixer.settings.value = s.copy(micGain = it) })
    }
    if (!stacked && LocalConfiguration.current.screenWidthDp >= 600) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            system(Modifier.weight(1f))
            mic(Modifier.weight(1f))
        }
    } else {
        system(Modifier.fillMaxWidth())
        mic(Modifier.fillMaxWidth())
    }
    Text("Общая громкость: ${(s.master * 100).toInt()}%")
    Slider(s.master, { Mixer.settings.value = s.copy(master = it) }, valueRange = 0f..2f)
    Text("Обработка микрофона")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(s.ns, { Mixer.settings.value = s.copy(ns = !s.ns) }, { Text("Шум") })
        FilterChip(s.aec, { Mixer.settings.value = s.copy(aec = !s.aec) }, { Text("Эхо") })
        FilterChip(s.agc, { Mixer.settings.value = s.copy(agc = !s.agc) }, { Text("АРУ") })
    }
    Text(m.effects.ifEmpty { "Уровни и фактическое состояние эффектов видны во время записи со звуком." })
    Text("Если при старте выключены оба источника, MP4 создаётся без аудиодорожки.")
}

@Composable
private fun Channel(
    modifier: Modifier, title: String, on: Boolean, mute: Boolean, gain: Float, level: Float, state: String,
    setOn: (Boolean) -> Unit, setMute: (Boolean) -> Unit, setGain: (Float) -> Unit,
) {
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(on, setOn)
            Text("$title ${(gain * 100).toInt()}%", Modifier.weight(1f))
            FilterChip(mute, { setMute(!mute) }, { Text("Mute") })
        }
        LinearProgressIndicator(progress = { level.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(6.dp),
            color = if (level > 0.9f) com.mobileobs.core.Live else if (level > 0.7f) com.mobileobs.core.Warn
            else com.mobileobs.core.Good)
        Slider(gain, setGain, valueRange = 0f..2f)
        Text(state)
    }
}
