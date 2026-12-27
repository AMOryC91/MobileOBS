package com.mobileobs.data

import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mobileobs.domain.Layer
import com.mobileobs.domain.LayerRepository
import com.mobileobs.domain.LayerType
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

@Entity(tableName = "layers")
data class LayerEntity(@PrimaryKey(autoGenerate = true) val id: Long, val sceneId: Long, val json: String)

@Dao
interface LayerDao {
    @Query("SELECT * FROM layers WHERE sceneId = :sceneId") fun observe(sceneId: Long): Flow<List<LayerEntity>>
    @Query("SELECT * FROM layers WHERE sceneId = :sceneId") suspend fun list(sceneId: Long): List<LayerEntity>
    @Upsert suspend fun save(layer: LayerEntity)
    @Query("DELETE FROM layers WHERE id = :id") suspend fun delete(id: Long)
    @Query("DELETE FROM layers WHERE sceneId = :sceneId") suspend fun deleteScene(sceneId: Long)
}

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "CREATE TABLE IF NOT EXISTS `layers` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
            "`sceneId` INTEGER NOT NULL, `json` TEXT NOT NULL)",
    )
}

private fun Layer.entity() = LayerEntity(id, sceneId, JSONObject()
    .put("type", type.name).put("name", name).put("content", content).put("color", color)
    .put("x", x.toDouble()).put("y", y.toDouble()).put("w", w.toDouble()).put("h", h.toDouble())
    .put("rotation", rotation.toDouble()).put("alpha", alpha.toDouble()).put("order", order)
    .put("visible", visible).put("locked", locked).put("chroma", chroma)
    .put("tolerance", tolerance.toDouble()).put("smooth", smooth.toDouble())
    .put("shape", shape).put("radius", radius.toDouble()).put("border", border.toDouble()).put("fill", fill)
    .put("scale", scale).put("textSize", textSize.toDouble()).put("align", align).put("spacing", spacing.toDouble())
    .put("bold", bold).put("italic", italic).put("font", font).put("bg", bg).put("outline", outline)
    .put("shadow", shadow).put("loop", loop).put("speed", speed.toDouble()).put("paused", paused)
    .put("cropL", cropL.toDouble()).put("cropT", cropT.toDouble()).put("cropR", cropR.toDouble()).put("cropB", cropB.toDouble()).put("panX", panX.toDouble()).put("panY", panY.toDouble()).put("paraGap", paraGap.toDouble())
    .put("lockAspect", lockAspect)
    .put("camW", camW).put("camH", camH).put("fps", fps)
    .put("turn", turn).put("mirrorPreview", mirrorPreview).put("mirrorRecord", mirrorRecord).toString())

private fun LayerEntity.layer(): Layer {
    val j = JSONObject(json)
    fun f(key: String) = j.getDouble(key).toFloat()
    return Layer(
        id, sceneId, LayerType.valueOf(j.getString("type")), j.getString("name"), j.getString("content"),
        j.getInt("color"), f("x"), f("y"), f("w"), f("h"), f("rotation"), f("alpha"), j.getInt("order"),
        j.getBoolean("visible"), j.getBoolean("locked"), j.getBoolean("chroma"), f("tolerance"), f("smooth"),
        j.optInt("shape"), j.optDouble("radius", 0.15).toFloat(), j.optDouble("border", 0.0).toFloat(),
        j.optBoolean("fill", true), j.optInt("turn"), j.optBoolean("mirrorPreview"), j.optBoolean("mirrorRecord"),
    ).copy(
        scale = j.optInt("scale"), textSize = j.optDouble("textSize", 0.08).toFloat(), align = j.optInt("align"),
        spacing = j.optDouble("spacing", 1.0).toFloat(), bold = j.optBoolean("bold"), italic = j.optBoolean("italic"),
        font = j.optInt("font"), bg = j.optInt("bg"), outline = j.optBoolean("outline"),
        shadow = j.optBoolean("shadow"), loop = j.optBoolean("loop", true),
        speed = j.optDouble("speed", 1.0).toFloat(), paused = j.optBoolean("paused"),
        lockAspect = j.optBoolean("lockAspect"), camW = j.optInt("camW"), camH = j.optInt("camH"), fps = j.optInt("fps"),
        cropL = j.optDouble("cropL", 0.0).toFloat(), cropT = j.optDouble("cropT", 0.0).toFloat(), cropR = j.optDouble("cropR", 0.0).toFloat(), cropB = j.optDouble("cropB", 0.0).toFloat(), panX = j.optDouble("panX", 0.0).toFloat(), panY = j.optDouble("panY", 0.0).toFloat(), paraGap = j.optDouble("paraGap", 0.0).toFloat(),
    )
}

class RoomLayerRepository @Inject constructor(private val dao: LayerDao) : LayerRepository {
    override fun layers(sceneId: Long) =
        dao.observe(sceneId).map { list -> list.map { it.layer() }.sortedBy { it.order } }
    override suspend fun save(layer: Layer) = dao.save(layer.entity())
    override suspend fun delete(id: Long) = dao.delete(id)
}
