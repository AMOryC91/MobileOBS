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
    suspend fun rename(id: Long, name: String)
    suspend fun duplicate(scene: Scene)
}

interface SettingsRepository {
    val video: Flow<VideoSettings>
    suspend fun save(settings: VideoSettings)
}

fun normalizeSceneName(raw: String): String? = raw.trim().take(40).ifEmpty { null }

/** Масштабирует экран так, чтобы короткая сторона была не больше target; кратно 8. */
fun scaledSize(width: Int, height: Int, target: Int): Pair<Int, Int> {
    val scale = minOf(1.0, target.toDouble() / minOf(width, height))
    fun align(v: Int) = maxOf(8, (v * scale).toInt() / 8 * 8)
    return align(width) to align(height)
}
