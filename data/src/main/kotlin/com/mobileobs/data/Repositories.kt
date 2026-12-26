package com.mobileobs.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mobileobs.domain.Scene
import com.mobileobs.domain.SceneRepository
import com.mobileobs.domain.SettingsRepository
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.normalizeSceneName
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.map

private val Context.store by preferencesDataStore("settings")
private val ACTIVE = longPreferencesKey("active_scene")
private val HEIGHT = intPreferencesKey("height")
private val FPS = intPreferencesKey("fps")
private val BITRATE = intPreferencesKey("bitrate")

class RoomSceneRepository @Inject constructor(
    private val dao: SceneDao,
    private val layerDao: LayerDao,
    @ApplicationContext private val context: Context,
) : SceneRepository {
    override val scenes = dao.observe().map { list -> list.map { Scene(it.id, it.name) } }
    override val activeSceneId = context.store.data.map { it[ACTIVE] }

    override suspend fun add(name: String) {
        val valid = normalizeSceneName(name) ?: return
        select(dao.insert(SceneEntity(name = valid)))
    }

    override suspend fun delete(id: Long) {
        dao.delete(id)
        layerDao.deleteScene(id)
        context.store.edit { if (it[ACTIVE] == id) it.remove(ACTIVE) }
    }

    override suspend fun rename(id: Long, name: String) {
        normalizeSceneName(name)?.let { dao.rename(id, it) }
    }

    override suspend fun duplicate(scene: Scene) {
        val copy = dao.insert(SceneEntity(name = "${scene.name} (копия)"))
        layerDao.list(scene.id).forEach { layerDao.save(it.copy(id = 0, sceneId = copy)) }
    }

    override suspend fun select(id: Long) {
        context.store.edit { it[ACTIVE] = id }
    }
}

class DataStoreSettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsRepository {
    override val video = context.store.data.map {
        VideoSettings(it[HEIGHT] ?: 720, it[FPS] ?: 30, it[BITRATE] ?: 4000)
    }

    override suspend fun save(settings: VideoSettings) {
        context.store.edit {
            it[HEIGHT] = settings.height
            it[FPS] = settings.fps
            it[BITRATE] = settings.bitrateKbps
        }
    }
}
