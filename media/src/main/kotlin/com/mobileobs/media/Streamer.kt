package com.mobileobs.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import com.pedro.common.ConnectChecker
import com.pedro.rtmp.rtmp.RtmpClient
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow

data class StreamState(
    val status: String = "Не подключено", val live: Boolean = false, val active: Boolean = false,
    val since: Long = 0, val bitrate: Long = 0, val bytes: Long = 0, val info: String = "", val fps: Int = 0,
)

/** RTMP получает те же закодированные кадры, что и MP4. */
data class StreamQuality(val video: com.mobileobs.domain.VideoSettings, val gop: Int)

object Streamer {
    @Volatile var quality = StreamQuality(com.mobileobs.domain.VideoSettings(), 2)
    fun clearVideo() { video = null }
    fun fps(value: Int) { handler.post { if (state.value.active) state.value = state.value.copy(fps = value) } }
    val state = MutableStateFlow(StreamState())
    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var client: RtmpClient? = null
    @Volatile private var video: MediaFormat? = null
    @Volatile private var audio: MediaFormat? = null
    private var url = ""
    private var secret = ""
    private var retries = 0
    private var left = 0
    private var delayMs = 5000L

    @Volatile private var keyWanted = false
    @Volatile private var keySeen = false
    private var started = false

    fun videoFormat(format: MediaFormat) { video = format; handler.post { ready() } }
    fun audioFormat(format: MediaFormat) { audio = format; handler.post { ready() } }
    fun reset() { video = null; audio = null }
    fun takeKeyRequest() = keyWanted.also { if (it) keyWanted = false }
    fun fail(message: String) { handler.post { if (state.value.active) stop(message) } }
    private fun ready() {
        if (state.value.active && !started && video != null && audio != null) connect()
    }

    fun start(server: String, key: String, attempts: Int, seconds: Int) {
        stop()
        if (!server.startsWith("rtmp://") && !server.startsWith("rtmps://")) {
            state.value = StreamState("Адрес должен начинаться с rtmp:// или rtmps://")
            return
        }
        url = server.trimEnd('/') + "/" + key.trim()
        secret = key.trim()
        retries = attempts
        left = attempts
        delayMs = seconds * 1000L
        state.value = StreamState("Подготовка…", active = true)
        ready()
    }

    fun stop(message: String = "Не подключено") {
        handler.removeCallbacksAndMessages(null)
        started = false
        val old = client
        client = null
        old?.disconnect()
        state.value = StreamState(message)
    }

    /** Вызывается рекордером при завершении записи. */
    fun sessionEnded() {
        video = null
        audio = null
        handler.post { if (state.value.active) stop("Захват экрана остановлен") }
    }

    private fun connect() {
        val v = video
        val a = audio
        val sps = v?.getByteBuffer("csd-0")
        if (v == null || a == null || sps == null) {
            return
        }
        started = true
        lateinit var next: RtmpClient
        fun on(action: () -> Unit) { handler.post { if (client === next) action() } }
        next = RtmpClient(object : ConnectChecker {
            override fun onConnectionStarted(url: String) = Unit
            override fun onConnectionSuccess() = on {
                left = retries
                keySeen = false
                keyWanted = true
                state.value = state.value.copy(status = "В эфире", live = true, since = System.currentTimeMillis())
            }
            override fun onConnectionFailed(reason: String) = on { lost(reason) }
            override fun onDisconnect() = Unit
            override fun onAuthError() = on { stop("Сервер отклонил авторизацию") }
            override fun onAuthSuccess() = Unit
            override fun onNewBitrate(bitrate: Long) = on { state.value = state.value.copy(bitrate = bitrate) }
        })
        next.setVideoInfo(sps.duplicate(), v.getByteBuffer("csd-1")?.duplicate(), null)
        next.setAudioInfo(
            a.getInteger(MediaFormat.KEY_SAMPLE_RATE), a.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 2,
        )
        client = next
        state.value = StreamState(
            "Подключение…", active = true, bytes = state.value.bytes,
            info = "${v.getInteger(MediaFormat.KEY_WIDTH)}×${v.getInteger(MediaFormat.KEY_HEIGHT)}, H.264 + AAC",
        )
        next.connect(url)
    }

    private fun lost(reason: String) {
        val old = client
        client = null
        old?.disconnect()
        // Ключ не должен попасть на экран вместе с текстом ошибки
        val safe = if (secret.isEmpty()) reason else reason.replace(secret, "***")
        if (left-- > 0) {
            state.value = state.value.copy(status = "Обрыв: $safe. Повторное подключение…", live = false)
            handler.postDelayed({ connect() }, delayMs)
        } else stop("Соединение потеряно: $safe")
    }

    fun video(data: ByteBuffer, info: MediaCodec.BufferInfo) = send(data, info, true)
    fun audio(data: ByteBuffer, info: MediaCodec.BufferInfo) = send(data, info, false)

    private fun send(data: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) {
        val target = client ?: return
        if (!state.value.live) return
        if (isVideo && info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) keySeen = true
        if (!keySeen) return
        // Буфер кодера будет переиспользован, поэтому отдаём копию
        val source = data.duplicate()
        source.position(info.offset)
        source.limit(info.offset + info.size)
        val copy = ByteBuffer.allocateDirect(info.size).put(source)
        copy.flip()
        val meta = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
        if (isVideo) target.sendVideo(copy, meta) else target.sendAudio(copy, meta)
        handler.post { if (client === target) state.value = state.value.copy(bytes = state.value.bytes + meta.size) }
    }
}
