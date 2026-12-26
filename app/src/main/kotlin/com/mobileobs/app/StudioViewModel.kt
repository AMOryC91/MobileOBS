package com.mobileobs.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
) : ViewModel() {
    val scenes = sceneRepo.scenes
    val activeId = sceneRepo.activeSceneId
    val video = settingsRepo.video
    val encoders = probe.encoders()

    fun add(name: String) = viewModelScope.launch { sceneRepo.add(name) }
    fun delete(id: Long) = viewModelScope.launch { sceneRepo.delete(id) }
    fun select(id: Long) = viewModelScope.launch { sceneRepo.select(id) }
    fun save(v: VideoSettings) = viewModelScope.launch { settingsRepo.save(v) }
}
