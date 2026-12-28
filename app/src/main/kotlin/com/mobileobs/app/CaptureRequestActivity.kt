package com.mobileobs.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.SettingsRepository
import com.mobileobs.media.Recorder
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Прозрачный экран для системного согласия на захват, когда запись запускают из панели. */
@AndroidEntryPoint
class CaptureRequestActivity : ComponentActivity() {
    @Inject lateinit var settings: SettingsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val video by settings.video.collectAsStateWithLifecycle(null)
            var asked by rememberSaveable { mutableStateOf(false) }
            video?.let { v ->
                Recorder.settings = v
                val start = rememberCapture(v, true, 128, 2, denied = {
                    Recorder.state.value = Recorder.state.value.copy(message = "Захват экрана отклонён")
                    finish()
                }, started = { finish() })
                LaunchedEffect(Unit) { if (!asked) { asked = true; start() } }
            }
        }
    }
}
