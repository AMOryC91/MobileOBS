package com.mobileobs.domain

enum class Orientation { AUTO, HORIZONTAL, VERTICAL }
enum class Backdrop { BLACK, BLUR }

/** scale: размер основного кадра (0.5..1), posY: -1 верх, 0 центр, 1 низ. */
data class OutputSettings(
    val orientation: Orientation = Orientation.AUTO,
    val backdrop: Backdrop = Backdrop.BLUR,
    val blur: Float = 0.7f,
    val dim: Float = 0.35f,
    val scale: Float = 1f,
    val posY: Float = 0f,
)

/** Прямоугольник на холсте, начало координат слева сверху. */
data class Box(val x: Float, val y: Float, val w: Float, val h: Float)

private fun align(v: Int) = maxOf(8, v / 8 * 8)

/** Холст 16:9 или 9:16. AUTO повторяет ориентацию источника. */
fun canvasSize(shortSide: Int, orientation: Orientation, sourceW: Int, sourceH: Int): Pair<Int, Int> {
    val short = align(shortSide)
    val long = align(shortSide * 16 / 9)
    val vertical = when (orientation) {
        Orientation.VERTICAL -> true
        Orientation.HORIZONTAL -> false
        Orientation.AUTO -> sourceH > sourceW
    }
    return if (vertical) short to long else long to short
}

/** Кадр целиком, без искажения и обрезки. */
fun fitBox(canvasW: Int, canvasH: Int, sourceW: Int, sourceH: Int, scale: Float = 1f, posY: Float = 0f): Box {
    val k = minOf(canvasW.toFloat() / sourceW, canvasH.toFloat() / sourceH) * scale.coerceIn(0.5f, 1f)
    val w = sourceW * k
    val h = sourceH * k
    return Box((canvasW - w) / 2, (canvasH - h) / 2 * (1 + posY.coerceIn(-1f, 1f)), w, h)
}

/** Доля ширины и высоты источника, видимая при заполнении всего холста (для фона). */
fun coverVisible(canvasW: Int, canvasH: Int, sourceW: Int, sourceH: Int): Pair<Float, Float> {
    val k = maxOf(canvasW.toFloat() / sourceW, canvasH.toFloat() / sourceH)
    return (canvasW / (sourceW * k)) to (canvasH / (sourceH * k))
}

/** Размер буфера захвата и сцены: пропорции источника, вписанные в холст; стороны чётные. */
fun contentSize(canvasW: Int, canvasH: Int, sourceW: Int, sourceH: Int): Pair<Int, Int> {
    val box = fitBox(canvasW, canvasH, sourceW, sourceH)
    fun even(v: Float) = maxOf(2, Math.round(v / 2) * 2)
    return even(box.w) to even(box.h)
}
