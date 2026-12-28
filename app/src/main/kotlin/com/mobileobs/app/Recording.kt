package com.mobileobs.app

import android.Manifest
import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.widget.Toast
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.VideoSettings
import com.mobileobs.media.AppGate
import com.mobileobs.media.Recorder
import com.mobileobs.media.RecordingService
import com.mobileobs.media.Status

@Composable
fun RecordingPanel(vm: StudioViewModel) {
    val context = LocalContext.current
    val state by Recorder.state.collectAsStateWithLifecycle()
    val video by vm.video.collectAsStateWithLifecycle(VideoSettings())
    var hevc by remember { mutableStateOf(Recorder.hevc) }
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val finishing by RecordingService.finishing.collectAsStateWithLifecycle()
    OverlayToggle()
    CaptureSelector()
    FilterChip(hevc, { hevc = !hevc; Recorder.hevc = hevc }, { Text("Запись в H.265") })
    Recorder.settings = video
    val start = rememberCapture(video, true, 128, 2) {
        Recorder.state.value = Recorder.state.value.copy(message = "Захват экрана отклонён")
    }
    val time = "%02d:%02d".format(state.seconds / 60, state.seconds % 60)
    val tint = when (state.status) {
        Status.RECORDING -> com.mobileobs.core.Live
        Status.PAUSED -> com.mobileobs.core.Warn
        else -> androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
    }
    if (state.status != Status.IDLE) Text(when (state.status) {
        Status.IDLE -> "Готов к записи"
        Status.RECORDING -> "● Идёт запись"
        Status.PAUSED -> "Пауза"
        Status.SAVING -> "Сохранение…"
    }, color = tint)
    if (state.message.isNotEmpty()) Text(state.message)
    val info by com.mobileobs.media.SceneBus.captureInfo.collectAsStateWithLifecycle()
    if (info.isNotEmpty()) Text(info)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.status == Status.IDLE) {
            Button(modifier = androidx.compose.ui.Modifier.fillMaxWidth().height(64.dp), shape = androidx.compose.material3.MaterialTheme.shapes.medium, enabled = !finishing, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant), onClick = {
                if (running) context.startService(RecordingService.command(context, RecordingService.RECORD))
                else start()
            }) {
                androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                    androidx.compose.foundation.layout.Row {
                        Text("● ", color = com.mobileobs.core.Live)
                        Text("Начать запись", color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface)
                    }
                    Text(time, color = tint)
                }
            }
        } else {
            OutlinedButton(
                onClick = { context.startService(RecordingService.command(context, RecordingService.PAUSE)) },
                enabled = state.status != Status.SAVING,
            ) { Text(if (state.status == Status.PAUSED) "Продолжить" else "Пауза") }
            Button(
                onClick = { context.startService(RecordingService.command(context, RecordingService.STOP)) },
                enabled = state.status != Status.SAVING,
            ) { Text("■ Стоп $time") }
        }
    }
}

/** Разрешения и системное согласие, затем запуск общего захвата. */
@Composable
fun rememberCapture(video: VideoSettings, record: Boolean, audio: Int, gop: Int, 
    started: () -> Unit = {}, denied: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val settings by rememberUpdatedState(video)
    val audioRate by rememberUpdatedState(audio)
    val keyframe by rememberUpdatedState(gop)
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val data = it.data
        if (it.resultCode == Activity.RESULT_OK && data != null) {
            RecordingService.start(context, it.resultCode, data, settings, record, audioRate, keyframe)
            started()
        } else denied()
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val app = savedApp(context).first
        com.mobileobs.media.SceneBus.captureApp = app
        if (app.isNotEmpty() && !AppGate.allowed(context)) {
            Toast.makeText(context, "Включите Vibe OBS в списке и запустите захват ещё раз.",
                Toast.LENGTH_LONG).show()
            openUsageAccess(context)
            denied()
            return@rememberLauncherForActivityResult
        }
        capture.launch(
            // Всегда весь экран, как в 0.4.0; приложение отслеживаем сами
            if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay(),
            ) else manager.createScreenCaptureIntent(),
        )
    }
    return {
        val needed = mutableListOf<String>()
        val mixer = com.mobileobs.media.Mixer.settings.value
        if (mixer.micOn || mixer.systemOn) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions.launch(needed.toTypedArray())
    }
}
