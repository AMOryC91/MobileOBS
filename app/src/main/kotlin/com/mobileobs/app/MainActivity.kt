package com.mobileobs.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.mobileobs.core.ObsTheme
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.HiltAndroidApp
import com.mobileobs.domain.LayerRepository
import com.mobileobs.domain.SceneRepository
import com.mobileobs.media.SceneBus
import com.mobileobs.media.Voice
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@HiltAndroidApp
class ObsApp : Application() {
    @Inject lateinit var sceneRepo: SceneRepository
    @Inject lateinit var layerRepo: LayerRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        loadOutput(this)
        Voice.settings.value = loadVoice(this)
        scope.launch { Voice.settings.collect { saveVoice(this@ObsApp, it) } }
        // Один источник слоёв сцены для захвата: работает и без открытого экрана приложения
        scope.launch {
            sceneRepo.activeSceneId
                .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else layerRepo.layers(id) }
                .collect { SceneBus.layers.value = it }
        }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ObsTheme { ObsRoot() } }
    }
}
