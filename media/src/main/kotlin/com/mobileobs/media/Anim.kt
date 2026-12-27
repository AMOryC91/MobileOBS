@file:Suppress("DEPRECATION")
package com.mobileobs.media

import android.content.Context
import android.graphics.*
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import com.mobileobs.domain.Layer
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Анимация из картинок: в памяти сжатый файл и один холст. */
internal abstract class Anim(width: Int, height: Int, private val duration: Int) {
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    protected val canvas = Canvas(bitmap)
    private var time = 0.0
    private var last = System.nanoTime()

    /** true, если нарисован новый кадр. */
    fun advance(l: Layer): Boolean {
        val now = System.nanoTime()
        if (!l.paused) time += (now - last) / 1e6 * l.speed
        last = now
        val total = duration.coerceAtLeast(1)
        return render(if (l.loop) (time % total).toInt() else minOf(time.toInt(), total - 1))
    }
    protected abstract fun render(ms: Int): Boolean

    companion object {
        fun load(context: Context, uri: String): Anim? = runCatching {
            val bytes = context.contentResolver.openInputStream(Uri.parse(uri))!!.use { it.readBytes() }
            require(bytes.size <= 20_000_000)
            when (bytes[0].toInt().toChar()) {
                'G' -> Movie.decodeByteArray(bytes, 0, bytes.size)!!.let { Gif(it) }
                'R' -> webp(bytes)
                else -> apng(bytes)
            }
        }.getOrNull()
    }
}

private class Gif(private val movie: Movie) : Anim(movie.width(), movie.height(), movie.duration()) {
    private var shown = -1
    override fun render(ms: Int): Boolean {
        if (ms == shown) return false
        shown = ms
        bitmap.eraseColor(0)
        movie.setTime(ms)
        movie.draw(canvas, 0f, 0f)
        return true
    }
}

private class Frame(val x: Int, val y: Int, val w: Int, val h: Int, val delay: Int,
    val clearBefore: Boolean, val clearAfter: Boolean, val data: () -> ByteArray)

private class Frames(width: Int, height: Int, private val frames: List<Frame>) :
    Anim(width, height, frames.sumOf { it.delay }) {
    private var shown = -1
    private val clear = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    override fun render(ms: Int): Boolean {
        var end = 0
        var index = frames.indexOfFirst { end += it.delay; ms < end }
        if (index < 0) index = frames.lastIndex
        if (index == shown) return false
        if (index < shown) { bitmap.eraseColor(0); shown = -1 }
        for (i in shown + 1..index) {
            frames.getOrNull(i - 1)?.takeIf { it.clearAfter }?.let { erase(it) }
            val f = frames[i]
            if (f.clearBefore) erase(f)
            val png = f.data()
            BitmapFactory.decodeByteArray(png, 0, png.size)?.let {
                canvas.drawBitmap(it, f.x.toFloat(), f.y.toFloat(), null)
                it.recycle()
            }
        }
        shown = index
        return true
    }

    private fun erase(f: Frame) =
        canvas.drawRect(f.x.toFloat(), f.y.toFloat(), (f.x + f.w).toFloat(), (f.y + f.h).toFloat(), clear)
}

private fun checked(w: Int, h: Int, frames: List<Frame>, file: ByteArray): Anim {
    require(w in 1..1920 && h in 1..1920)
    // Неанимированный файл показываем одним кадром
    return Frames(w, h, frames.ifEmpty { listOf(Frame(0, 0, w, h, 1000, false, false) { file }) })
}

private fun webp(file: ByteArray): Anim {
    val b = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN)
    fun u24(at: Int) = (b.getInt(at) and 0xFFFFFF)
    fun le(v: Int, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }
    val frames = mutableListOf<Frame>()
    var w = 0
    var h = 0
    var at = 12
    while (at + 8 <= file.size) {
        val type = String(file, at, 4)
        val size = b.getInt(at + 4)
        val p = at + 8
        if (type == "VP8X") { w = u24(p + 4) + 1; h = u24(p + 7) + 1 }
        if (type == "ANMF") {
            val fw = u24(p + 6) + 1
            val fh = u24(p + 9) + 1
            val flags = file[p + 15].toInt()
            frames += Frame(u24(p) * 2, u24(p + 3) * 2, fw, fh, u24(p + 12).coerceAtLeast(20),
                flags and 2 != 0, flags and 1 != 0) {
                val body = file.copyOfRange(p + 16, p + size)
                val head = if (String(body, 0, 4) != "ALPH") ByteArray(0)
                else "VP8X".toByteArray() + le(10, 4) + le(0x10, 4) + le(fw - 1, 3) + le(fh - 1, 3)
                "RIFF".toByteArray() + le(4 + head.size + body.size, 4) + "WEBP".toByteArray() + head + body
            }
        }
        at = p + size + (size and 1)
    }
    if (w == 0) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(file, 0, file.size, o)
        w = o.outWidth
        h = o.outHeight
    }
    return checked(w, h, frames, file)
}

private fun chunk(type: String, data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    DataOutputStream(out).apply {
        writeInt(data.size)
        val body = type.toByteArray() + data
        write(body)
        writeInt(CRC32().apply { update(body) }.value.toInt())
    }
    return out.toByteArray()
}

private class Part(val control: ByteBuffer) { val data = ByteArrayOutputStream() }

private fun apng(file: ByteArray): Anim {
    val b = ByteBuffer.wrap(file)
    var header = ByteArray(0)
    val shared = ByteArrayOutputStream()
    val parts = mutableListOf<Part>()
    var seenData = false
    var at = 8
    while (at + 12 <= file.size) {
        val size = b.getInt(at)
        val type = String(file, at + 4, 4)
        val data = file.copyOfRange(at + 8, at + 8 + size)
        when (type) {
            "IHDR" -> header = data
            "fcTL" -> parts += Part(ByteBuffer.wrap(data))
            "IDAT" -> { seenData = true; parts.lastOrNull()?.data?.write(data) }
            "fdAT" -> parts.last().data.write(data, 4, data.size - 4)
            "acTL", "IEND" -> Unit
            else -> if (!seenData) shared.write(file, at, size + 12)
        }
        at += size + 12
    }
    val frames = parts.map { part ->
        val c = part.control
        val w = c.getInt(4)
        val h = c.getInt(8)
        val den = c.getShort(22).toInt().takeIf { it != 0 } ?: 100
        val delay = (c.getShort(20).toInt() and 0xFFFF) * 1000 / den
        Frame(c.getInt(12), c.getInt(16), w, h, if (delay > 0) delay else 100,
            c.get(25).toInt() == 0, c.get(24).toInt() != 0) {
            val ihdr = header.copyOf()
            ByteBuffer.wrap(ihdr).putInt(0, w).putInt(4, h)
            file.copyOfRange(0, 8) + chunk("IHDR", ihdr) + shared.toByteArray() +
                chunk("IDAT", part.data.toByteArray()) + chunk("IEND", ByteArray(0))
        }
    }
    val o = ByteBuffer.wrap(header)
    return checked(o.getInt(0), o.getInt(4), frames, file)
}

/** MP4 без звука: кадры идут в SurfaceTexture. */
internal class Video(context: Context, uri: String, val textureId: Int) {
    private val texture = SurfaceTexture(textureId)
    private val surface = Surface(texture)
    private val player = MediaPlayer()
    private var applied: Triple<Boolean, Float, Boolean>? = null
    val matrix = FloatArray(16)
    val width: Int
    val height: Int

    init {
        try {
            player.setDataSource(context, Uri.parse(uri))
            player.setSurface(surface)
            player.setVolume(0f, 0f)
            player.prepare()
            width = player.videoWidth
            height = player.videoHeight
            require(width > 0 && height > 0)
        } catch (e: Exception) {
            release()
            throw e
        }
    }

    fun update(l: Layer) {
        val state = Triple(l.paused || !l.visible, l.speed, l.loop)
        if (state != applied) {
            applied = state
            player.isLooping = l.loop
            runCatching {
                if (state.first) {
                    if (player.isPlaying) player.pause()
                } else {
                    player.playbackParams = player.playbackParams.setSpeed(l.speed)
                    player.start()
                }
            }
        }
        texture.updateTexImage()
        texture.getTransformMatrix(matrix)
    }

    fun release() {
        player.release()
        surface.release()
        texture.release()
    }
}
