package com.mobileobs.app

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.Backdrop
import com.mobileobs.domain.Orientation
import com.mobileobs.domain.OutputSettings
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.canvasSize
import com.mobileobs.media.RecordingService
import com.mobileobs.media.SceneBus
import com.mobileobs.media.ScenePreviewView

private fun prefs(context: Context) = context.getSharedPreferences("output", 0)

fun loadOutput(context: Context) {
    val p = prefs(context)
    val d = OutputSettings()
    SceneBus.output.value = OutputSettings(
        Orientation.entries.getOrElse(p.getInt("orientation", d.orientation.ordinal)) { d.orientation },
        Backdrop.entries.getOrElse(p.getInt("backdrop", d.backdrop.ordinal)) { d.backdrop },
        p.getFloat("blur", d.blur), p.getFloat("dim", d.dim),
        p.getFloat("scale", d.scale), p.getFloat("posY", d.posY),
    )
    SceneBus.directCapture.value = p.getBoolean("direct", false)
}

fun setOrientation(context: Context, value: Orientation) =
    save(context, SceneBus.output.value.copy(orientation = value))

private fun save(context: Context, o: OutputSettings) {
    SceneBus.output.value = o
    prefs(context).edit().putInt("orientation", o.orientation.ordinal).putInt("backdrop", o.backdrop.ordinal)
        .putFloat("blur", o.blur).putFloat("dim", o.dim).putFloat("scale", o.scale).putFloat("posY", o.posY).apply()
}

/** Размер кадра, который получится при текущих настройках. */
@Composable
fun outputSize(height: Int): Pair<Int, Int> {
    val o by SceneBus.output.collectAsStateWithLifecycle()
    LocalConfiguration.current // пересчёт после поворота
    val metrics = LocalContext.current.resources.displayMetrics
    return canvasSize(height, o.orientation, metrics.widthPixels, metrics.heightPixels)
}

@Composable
fun OutputPreview(height: Int) {
    val (w, h) = outputSize(height)
    val o by SceneBus.output.collectAsStateWithLifecycle()
    Text("Выход: $w×$h, ${if (h > w) "вертикальный 9:16" else "горизонтальный 16:9"}, " +
        "фон ${if (o.backdrop == Backdrop.BLUR) "размытый" else "чёрный"}")
    // Для предпросмотра достаточно половинного холста
    val (pw, ph) = outputSize(360)
    key(pw, ph) {
        AndroidView({ ScenePreviewView(it, pw, ph, composed = true) },
            Modifier.heightIn(max = 420.dp).aspectRatio(pw.toFloat() / ph))
    }
}

@Composable
fun OutputControls() {
    val context = LocalContext.current
    val o by SceneBus.output.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    Text("Ориентация", style = MaterialTheme.typography.titleMedium)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(Orientation.AUTO to "Авто", Orientation.HORIZONTAL to "16:9", Orientation.VERTICAL to "9:16")
            .forEach { (value, label) ->
                FilterChip(o.orientation == value, { save(context, o.copy(orientation = value)) }, { Text(label) },
                    enabled = !running)
            }
    }
    if (running) Text("Ориентацию можно менять после остановки записи и эфира.")
    Text("Фон", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(o.backdrop == Backdrop.BLUR, { save(context, o.copy(backdrop = Backdrop.BLUR)) }, { Text("Размытый") })
        FilterChip(o.backdrop == Backdrop.BLACK, { save(context, o.copy(backdrop = Backdrop.BLACK)) }, { Text("Чёрный") })
    }
    if (o.backdrop == Backdrop.BLUR) {
        Text("Размытие ${(o.blur * 100).toInt()}%")
        Slider(o.blur, { save(context, o.copy(blur = it)) })
        Text("Затемнение ${(o.dim * 100).toInt()}%")
        Slider(o.dim, { save(context, o.copy(dim = it)) }, valueRange = 0f..0.9f)
    }
    Text("Масштаб кадра ${(o.scale * 100).toInt()}%")
    Slider(o.scale, { save(context, o.copy(scale = it)) }, valueRange = 0.5f..1f)
    Text("Положение по вертикали")
    Slider(o.posY, { save(context, o.copy(posY = it)) }, valueRange = -1f..1f)
}

@Composable
fun OutputPanel(vm: StudioViewModel) {
    val context = LocalContext.current
    val video by vm.video.collectAsStateWithLifecycle(VideoSettings())
    val direct by SceneBus.directCapture.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val info by SceneBus.captureInfo.collectAsStateWithLifecycle()
    OutputPreview(video.height)
    if (info.isNotEmpty()) Text(info)
    OutputControls()
    Text("Разрешение записи", style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(720, 1080).forEach { FilterChip(video.height == it, { vm.save(video.copy(height = it)) }, { Text("${it}p") }) }
    }
    Text("Разрешение эфира задаётся в разделе Streaming.")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(direct, {
            SceneBus.directCapture.value = it
            prefs(context).edit().putBoolean("direct", it).apply()
        }, enabled = !running)
        Text("Прямой захват (как в 0.2.0)")
    }
    if (direct) Text("Для диагностики: без сцены, фона и холста 9:16; только запись или только эфир.")
}
