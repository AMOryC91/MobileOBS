package com.mobileobs.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mobileobs.domain.publishUrl
import com.mobileobs.domain.retryDelay
import com.pedro.common.ConnectChecker
import com.pedro.rtmp.rtmp.RtmpClient
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow

data class StreamState(
    val status: String = "Не подключено",
    val live: Boolean = false,
    val active: Boolean = false,
    /** SystemClock.elapsedRealtime() первой успешной публикации. */
    val since: Long = 0,
    val networkBps: Long = 0,
    val encoderBps: Long = 0,
    val bytes: Long = 0,
    val info: String = "",
    val fps: Int = 0,
    val droppedVideo: Long = 0,
    val videoSent: Long = 0,
    val droppedAudio: Long = 0,
    val audioPerSecond: Long = 0,
    val error: String = "",
)

data class StreamQuality(val video: com.mobileobs.domain.VideoSettings, val gop: Int)

private const val CONNECT_TIMEOUT = 15_000L
private const val SEND_TIMEOUT = 10_000L
private const val STABLE_AFTER = 30_000L

/**
 * RTMP/RTMPS-выход. Состояние меняется только в главном потоке,
 * кадры приходят из потока захвата. «В эфире» ставится только после того,
 * как сервер принял публикацию (onConnectionSuccess).
 */
object Streamer {
    private class Link {
        lateinit var client: RtmpClient
        val createdAt = SystemClock.elapsedRealtime()
        @Volatile var live = false
        @Volatile var liveAt = 0L
        @Volatile var sentAt = 0L
        var base = -1L // только поток захвата
    }

    @Volatile var quality = StreamQuality(com.mobileobs.domain.VideoSettings(), 2)
    val state = MutableStateFlow(StreamState())

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var link: Link? = null
    @Volatile private var video: MediaFormat? = null
    @Volatile private var audio: MediaFormat? = null
    @Volatile private var videoWidth = 0
    @Volatile private var videoHeight = 0
    @Volatile private var keyWanted = false

    private var url = ""
    private var secret = ""
    private var maxRetries = 0
    private var attempt = 0
    private var baseDelay = 5000L
    private var droppedVideoBefore = 0L
    private var droppedAudioBefore = 0L

    private val encodedBytes = AtomicLong()
    private val audioPackets = AtomicLong()
    private val videoPackets = AtomicLong()
    private var lastBytes = 0L
    private var lastAudio = 0L

    private val retry: Runnable = Runnable { connect() }
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!state.value.active) return
            update()
            handler.postDelayed(this, 1000)
        }
    }

    fun videoFormat(format: MediaFormat, width: Int, height: Int) {
        videoWidth = width
        videoHeight = height
        video = format
        handler.post { ready() }
    }
    fun audioFormat(format: MediaFormat) { audio = format; handler.post { ready() } }
    fun clearVideo() { video = null }
    fun reset() { video = null; audio = null }
    fun takeKeyRequest() = keyWanted.also { if (it) keyWanted = false }
    fun fps(value: Int) { handler.post { if (state.value.active) state.value = state.value.copy(fps = value) } }
    fun fail(message: String) { handler.post { if (state.value.active) stop(message) } }

    private fun ready() {
        if (state.value.active && link == null && !handler.hasCallbacks(retry)) connect()
    }

    /** Вызывать из главного потока. */
    fun start(server: String, key: String, attempts: Int, seconds: Int) {
        if (state.value.active) return
        val address = server.trim()
        if (!address.startsWith("rtmp://") && !address.startsWith("rtmps://")) {
            state.value = StreamState(error = "Адрес должен начинаться с rtmp:// или rtmps://")
            return
        }
        handler.removeCallbacksAndMessages(null)
        url = publishUrl(address, key)
        secret = key.trim().ifEmpty { url.substringAfterLast('/') }
        maxRetries = attempts
        attempt = 0
        baseDelay = seconds * 1000L
        droppedVideoBefore = 0
        droppedAudioBefore = 0
        encodedBytes.set(0)
        audioPackets.set(0)
        videoPackets.set(0)
        lastBytes = 0
        lastAudio = 0
        state.value = StreamState("Подготовка…", active = true)
        handler.postDelayed(tick, 1000)
        ready()
    }

    fun stop(error: String = "") {
        handler.removeCallbacksAndMessages(null)
        drop()
        state.value = StreamState(error = error)
    }

    /** Ручное переподключение без остановки кодеров и записи. */
    fun reconnect() {
        if (!state.value.active) return
        handler.removeCallbacks(retry)
        attempt = 0
        drop()
        connect()
    }

    /** Вызывается рекордером при завершении захвата. */
    fun sessionEnded() {
        reset()
        handler.post { if (state.value.active) stop("Захват экрана остановлен") }
    }

    private fun drop() {
        val old = link ?: return
        link = null
        droppedVideoBefore += old.client.droppedVideoFrames
        droppedAudioBefore += old.client.droppedAudioFrames
        runCatching { old.client.disconnect() }
    }

    private fun connect() {
        if (!state.value.active || link != null) return
        val v = video ?: return
        val a = audio ?: return
        val sps = v.getByteBuffer("csd-0") ?: return
        val next = Link()
        fun on(action: () -> Unit) { handler.post { if (link === next) action() } }
        next.client = RtmpClient(object : ConnectChecker {
            override fun onConnectionStarted(url: String) = Unit
            override fun onConnectionSuccess() = on {
                val now = SystemClock.elapsedRealtime()
                next.liveAt = now
                next.sentAt = now
                next.live = true
                keyWanted = true
                state.value = state.value.copy(
                    status = "В эфире", live = true, error = "",
                    since = state.value.since.takeIf { it > 0 } ?: now,
                )
            }
            override fun onConnectionFailed(reason: String) = on { lost(reason) }
            override fun onDisconnect() = Unit
            override fun onAuthError() = on { stop("Сервер отклонил авторизацию. Проверьте Stream Key.") }
            override fun onAuthSuccess() = Unit
            override fun onNewBitrate(bitrate: Long) = on {
                if (bitrate > 0) next.sentAt = SystemClock.elapsedRealtime()
                state.value = state.value.copy(networkBps = bitrate)
            }
        })
        link = next
        state.value = state.value.copy(
            status = "Подключение…", live = false,
            info = "${videoWidth}×$videoHeight, H.264 + AAC",
        )
        try {
            // Без этого сервер получает в onMetaData 640×480 и может исказить картинку
            next.client.setVideoResolution(videoWidth, videoHeight)
            next.client.setFps(quality.video.fps)
            next.client.setVideoInfo(sps.duplicate(), v.getByteBuffer("csd-1")?.duplicate(), null)
            next.client.setAudioInfo(
                a.getInteger(MediaFormat.KEY_SAMPLE_RATE), a.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 2,
            )
            next.client.connect(url)
        } catch (e: Exception) {
            lost(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun lost(reason: String) {
        drop()
        // Ключ не должен попасть на экран вместе с текстом ошибки
        val safe = if (secret.isEmpty()) reason else reason.replace(secret, "***")
        if (reason.contains("malformed", true)) {
            stop("Неверный адрес сервера: $safe")
        } else if (attempt < maxRetries) {
            attempt++
            val delay = retryDelay(baseDelay, attempt)
            state.value = state.value.copy(
                status = "Повтор $attempt из $maxRetries через ${delay / 1000} с", live = false,
                networkBps = 0, error = safe,
            )
            handler.postDelayed(retry, delay)
        } else stop("Не удалось подключиться: $safe")
    }

    private fun update() {
        val now = SystemClock.elapsedRealtime()
        val bytes = encodedBytes.get()
        val packets = audioPackets.get()
        val current = link
        val droppedVideo = droppedVideoBefore + (current?.client?.droppedVideoFrames ?: 0L)
        // После потери кадров просим ключевой, чтобы картинка восстановилась быстрее
        if (droppedVideo > state.value.droppedVideo) keyWanted = true
        state.value = state.value.copy(
            bytes = bytes, encoderBps = (bytes - lastBytes) * 8, audioPerSecond = packets - lastAudio,
            droppedVideo = droppedVideo,
            videoSent = videoPackets.get(),
            droppedAudio = droppedAudioBefore + (current?.client?.droppedAudioFrames ?: 0L),
        )
        lastBytes = bytes
        lastAudio = packets
        if (current == null) return
        if (!current.live && now - current.createdAt > CONNECT_TIMEOUT) lost("сервер не ответил за 15 с")
        else if (current.live && now - current.sentAt > SEND_TIMEOUT) lost("данные не отправляются 10 с")
        else if (current.live && now - current.liveAt > STABLE_AFTER) attempt = 0
    }

    fun video(data: ByteBuffer, info: MediaCodec.BufferInfo) = send(data, info, true)
    fun audio(data: ByteBuffer, info: MediaCodec.BufferInfo) = send(data, info, false)

    private fun send(data: ByteBuffer, info: MediaCodec.BufferInfo, isVideo: Boolean) {
        val target = link ?: return
        if (!target.live) return
        // Время каждого подключения начинается с нуля от первого ключевого кадра
        if (target.base < 0) {
            if (!isVideo || info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME == 0) return
            target.base = info.presentationTimeUs
        }
        val time = info.presentationTimeUs - target.base
        if (time < 0) return
        // Буфер кодера будет переиспользован, поэтому отдаём копию
        val source = data.duplicate()
        source.limit(info.offset + info.size)
        source.position(info.offset)
        val copy = ByteBuffer.allocateDirect(info.size).put(source)
        copy.flip()
        val meta = MediaCodec.BufferInfo().apply { set(0, info.size, time, info.flags) }
        if (isVideo) {
            target.client.sendVideo(copy, meta)
            videoPackets.incrementAndGet()
        } else {
            target.client.sendAudio(copy, meta)
            audioPackets.incrementAndGet()
        }
        encodedBytes.addAndGet(info.size.toLong())
    }
}
