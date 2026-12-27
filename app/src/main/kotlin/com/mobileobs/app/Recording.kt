package com.mobileobs.app

import android.Manifest
import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.VideoSettings
import com.mobileobs.media.Recorder
import com.mobileobs.media.RecordingService
import com.mobileobs.media.Status

@Composable
fun RecordingPanel(vm: StudioViewModel) {
    val context = LocalContext.current
    val state by Recorder.state.collectAsStateWithLifecycle()
    val video by vm.video.collectAsStateWithLifecycle(VideoSettings())
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val data = it.data
        if (it.resultCode == Activity.RESULT_OK && data != null) {
            RecordingService.start(context, it.resultCode, data, video)
        } else {
            Recorder.state.value = Recorder.state.value.copy(message = "Захват экрана отклонён")
        }
    }
    val whole = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    if (android.os.Build.VERSION.SDK_INT >= 34) androidx.compose.foundation.layout.Row {
        androidx.compose.material3.FilterChip(whole.value, { whole.value = true }, { androidx.compose.material3.Text("Весь экран") })
        androidx.compose.material3.FilterChip(!whole.value, { whole.value = false }, { androidx.compose.material3.Text("Приложение") })
    }
    fun ask() {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        val appSource = com.mobileobs.media.SceneBus.layers.value.any {
            it.type == com.mobileobs.domain.LayerType.SCREEN && it.content.isNotEmpty()
        }
        capture.launch(
            if (android.os.Build.VERSION.SDK_INT >= 34 && (whole.value || appSource)) manager.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay(),
            ) else manager.createScreenCaptureIntent(),
        )
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ask()
    }
    val time = "%02d:%02d".format(state.seconds / 60, state.seconds % 60)
    Text("Статус: ${state.status}  $time")
    if (state.message.isNotEmpty()) Text(state.message)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.status == Status.IDLE) {
            Button(onClick = {
                val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
                notifications.launch(needed.toTypedArray())
            }) { Text("Начать запись") }
        } else {
            OutlinedButton(
                onClick = { context.startService(RecordingService.command(context, RecordingService.PAUSE)) },
                enabled = state.status != Status.SAVING,
            ) { Text(if (state.status == Status.PAUSED) "Продолжить" else "Пауза") }
            Button(
                onClick = { context.startService(RecordingService.command(context, RecordingService.STOP)) },
                enabled = state.status != Status.SAVING,
            ) { Text("Остановить") }
        }
    }
}
