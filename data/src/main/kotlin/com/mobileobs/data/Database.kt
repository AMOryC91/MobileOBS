package com.mobileobs.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "scenes")
data class SceneEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val name: String)

@Dao
interface SceneDao {
    @Query("SELECT * FROM scenes ORDER BY id")
    fun observe(): Flow<List<SceneEntity>>
    @Insert suspend fun insert(scene: SceneEntity): Long
    @Query("DELETE FROM scenes WHERE id = :id")
    suspend fun delete(id: Long)
}

@Database(entities = [SceneEntity::class], version = 1, exportSchema = false)
abstract class ObsDatabase : RoomDatabase() {
    abstract fun scenes(): SceneDao
}
