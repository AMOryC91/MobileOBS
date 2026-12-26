package com.mobileobs.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mobileobs.domain.Layer
import com.mobileobs.domain.LayerRepository
import com.mobileobs.domain.Scene
import com.mobileobs.domain.reorder
import com.mobileobs.media.SceneBus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import com.mobileobs.domain.SceneRepository
import com.mobileobs.domain.SettingsRepository
import com.mobileobs.domain.VideoSettings
import com.mobileobs.media.CodecProbe
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class StudioViewModel @Inject constructor(
    private val sceneRepo: SceneRepository,
    private val settingsRepo: SettingsRepository,
    probe: CodecProbe,
    private val layerRepo: LayerRepository,
) : ViewModel() {
    val scenes = sceneRepo.scenes
    val activeId = sceneRepo.activeSceneId
    val video = settingsRepo.video
    val encoders = probe.encoders()

    @OptIn(ExperimentalCoroutinesApi::class)
    val layers = sceneRepo.activeSceneId.flatMapLatest { id ->
        if (id == null) flowOf(emptyList()) else layerRepo.layers(id)
    }

    init { viewModelScope.launch { layers.collect { SceneBus.layers.value = it } } }

    fun saveLayer(layer: Layer) = viewModelScope.launch { layerRepo.save(layer) }
    fun deleteLayer(id: Long) = viewModelScope.launch { layerRepo.delete(id) }
    fun move(all: List<Layer>, id: Long, delta: Int) = viewModelScope.launch {
        reorder(all, id, delta).forEach { layerRepo.save(it) }
    }
    fun rename(id: Long, name: String) = viewModelScope.launch { sceneRepo.rename(id, name) }
    fun duplicate(scene: Scene) = viewModelScope.launch { sceneRepo.duplicate(scene) }

    fun add(name: String) = viewModelScope.launch { sceneRepo.add(name) }
    fun delete(id: Long) = viewModelScope.launch { sceneRepo.delete(id) }
    fun select(id: Long) = viewModelScope.launch { sceneRepo.select(id) }
    fun save(v: VideoSettings) = viewModelScope.launch { settingsRepo.save(v) }
}
