package com.mobileobs.domain

import kotlinx.coroutines.flow.Flow

enum class LayerType { SCREEN, COLOR, TEXT, IMAGE, CAMERA, BANNER, BROWSER }

/** Видимый размер камеры. shape: 0 прямоугольник, 1 скруглённый, 2 квадрат, 3 круг. */
fun cameraBox(shape: Int, fill: Boolean, w: Float, h: Float, sw: Int, sh: Int): Pair<Float, Float> = when {
    shape >= 2 -> minOf(w, h).let { it to it }
    fill || sw <= 0 -> w to h
    else -> minOf(w / sw, h / sh).let { sw * it to sh * it }
}

/** Координаты и размер заданы в долях кадра. */
data class Layer(
    val id: Long = 0, val sceneId: Long, val type: LayerType, val name: String,
    val content: String = "", val color: Int = -1,
    val x: Float = 0f, val y: Float = 0f, val w: Float = 1f, val h: Float = 1f,
    val rotation: Float = 0f, val alpha: Float = 1f, val order: Int = 0,
    val visible: Boolean = true, val locked: Boolean = false,
    val chroma: Boolean = false, val tolerance: Float = 0.45f, val smooth: Float = 0.1f,
    val shape: Int = 0, val radius: Float = 0.15f, val border: Float = 0f, val fill: Boolean = true,
    val turn: Int = 0, val mirrorPreview: Boolean = false, val mirrorRecord: Boolean = false,
    val scale: Int = 0, val textSize: Float = 0.08f, val align: Int = 0, val spacing: Float = 1f,
    val bold: Boolean = false, val italic: Boolean = false, val font: Int = 0, val bg: Int = 0,
    val outline: Boolean = false, val shadow: Boolean = false,
    val loop: Boolean = true, val speed: Float = 1f, val paused: Boolean = false,
    val cropL: Float = 0f, val cropT: Float = 0f, val cropR: Float = 0f, val cropB: Float = 0f,
    val panX: Float = 0f, val panY: Float = 0f, val paraGap: Float = 0f,
    val lockAspect: Boolean = false,
    val camW: Int = 0, val camH: Int = 0, val fps: Int = 0,
)

fun Layer.transformed(x: Float = this.x, y: Float = this.y, w: Float = this.w, h: Float = this.h, r: Float = rotation) =
    if (locked) this else copy(
        x = x.coerceIn(-1f, 1f), y = y.coerceIn(-1f, 1f),
        w = w.coerceIn(0.05f, 2f), h = h.coerceIn(0.05f, 2f), rotation = r.coerceIn(-180f, 180f),
    )

fun reorder(layers: List<Layer>, id: Long, delta: Int): List<Layer> {
    val list = layers.sortedBy { it.order }.toMutableList()
    val from = list.indexOfFirst { it.id == id }
    if (from < 0) return list
    val item = list.removeAt(from)
    list.add((from + delta).coerceIn(0, list.size), item)
    return list.mapIndexed { i, layer -> layer.copy(order = i) }
}

interface LayerRepository {
    fun layers(sceneId: Long): Flow<List<Layer>>
    suspend fun save(layer: Layer)
    suspend fun delete(id: Long)
}
