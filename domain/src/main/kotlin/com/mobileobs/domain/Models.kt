package com.mobileobs.domain

import kotlinx.coroutines.flow.Flow

data class Scene(val id: Long, val name: String)

data class VideoSettings(val height: Int = 720, val fps: Int = 30, val bitrateKbps: Int = 4000)

interface SceneRepository {
    val scenes: Flow<List<Scene>>
    val activeSceneId: Flow<Long?>
    suspend fun add(name: String)
    suspend fun delete(id: Long)
    suspend fun select(id: Long)
}

interface SettingsRepository {
    val video: Flow<VideoSettings>
    suspend fun save(settings: VideoSettings)
}

fun normalizeSceneName(raw: String): String? = raw.trim().take(40).ifEmpty { null }
