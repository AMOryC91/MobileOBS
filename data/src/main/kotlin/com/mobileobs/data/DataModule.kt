package com.mobileobs.data

import android.content.Context
import androidx.room.Room
import com.mobileobs.domain.LayerRepository
import com.mobileobs.domain.SceneRepository
import com.mobileobs.domain.SettingsRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): ObsDatabase =
        Room.databaseBuilder(context, ObsDatabase::class.java, "obs.db").addMigrations(MIGRATION_1_2).build()

    @Provides fun sceneDao(db: ObsDatabase): SceneDao = db.scenes()
    @Provides fun layerDao(db: ObsDatabase): LayerDao = db.layers()
    @Provides fun layers(impl: RoomLayerRepository): LayerRepository = impl
    @Provides fun scenes(impl: RoomSceneRepository): SceneRepository = impl
    @Provides fun settings(impl: DataStoreSettingsRepository): SettingsRepository = impl
}
