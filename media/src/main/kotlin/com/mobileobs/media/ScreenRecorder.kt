package com.mobileobs.media

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import com.mobileobs.domain.PauseClock
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.scaledSize
import com.mobileobs.domain.canvasSize
import com.mobileobs.domain.contentSize
import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { IDLE, RECORDING, PAUSED, SAVING }
data class RecordingState(val status: Status = Status.IDLE, val seconds: Long = 0, val message: String = "")
object Recorder {
    val state = MutableStateFlow(RecordingState())
    @Volatile var settings = VideoSettings()
    @Volatile var hevc = false
}

private const val MIME = "video/avc"

internal class ScreenRecorder(
    private val context: Context,
    private val projection: MediaProjection,
    private val settings: VideoSettings,
    private val onFinished: () -> Unit,
) : Thread("screen-recorder") {
    @Volatile var paused = false
    @Volatile var recordWanted = false
    var audioKbps = 128
    var keyframeSeconds = 2
    @Volatile var stopRequested = false

    private var mp4: Mp4Output? = null
    private var sessionClock = PauseClock(0)
    private var audio: AudioEngine? = null
    /** Размер того, что захватывается: экран или окно приложения. */
    @Volatile private var source = 0 to 0

    private class Encoder(val codec: MediaCodec, val surface: Surface, val w: Int, val h: Int, val fps: Int) {
        var format: MediaFormat? = null
        var offset: Long? = null
        var next = 0L
        var frames = 0
        var done = false
        var openedAt = System.nanoTime() / 1000
    }

    // Фильтр по приложению работает только через Compositor
    private val direct = SceneBus.directCapture.value && SceneBus.captureApp.isNullOrEmpty() &&
        SceneBus.panelMask.value == null // открытую панель можно скрыть только через композитор

    private fun open(metrics: DisplayMetrics, v: VideoSettings, gop: Int, mime: String, cbr: Boolean = false): Encoder {
        // Прямой режим, как в 0.2.0: размер по экрану, без холста
        val (w, h) = if (direct) scaledSize(source.first, source.second, v.height)
        else canvasSize(v.height, SceneBus.output.value.orientation, source.first, source.second)
        val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            .filter { c -> c.isEncoder && c.supportedTypes.any { it.equals(mime, true) } }
            .sortedByDescending { it.isHardwareAccelerated }
            .firstOrNull {
                it.getCapabilitiesForType(mime).videoCapabilities
                    ?.areSizeAndRateSupported(w, h, v.fps.toDouble()) == true
            } ?: error("Нет энкодера для ${w}x$h, ${v.fps} FPS. Снизьте настройки.")
        val range = info.getCapabilitiesForType(mime).videoCapabilities?.bitrateRange
        val wanted = v.bitrateKbps * 1000
        val format = MediaFormat.createVideoFormat(mime, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, range?.clamp(wanted) ?: wanted)
            setInteger(MediaFormat.KEY_FRAME_RATE, v.fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, gop)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            // Для эфира нужен ровный поток, если энкодер это умеет
            val mode = MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            if (cbr && info.getCapabilitiesForType(mime).encoderCapabilities?.isBitrateModeSupported(mode) == true) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, mode)
            }
        }
        val codec = MediaCodec.createByCodecName(info.name)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = codec.createInputSurface()
            codec.start()
            return Encoder(codec, surface, w, h, v.fps)
        } catch (e: Exception) {
            codec.release()
            throw e
        }
    }

    private fun screenSizeNow(): Pair<Int, Int> {
        val real = DisplayMetrics()
        @Suppress("DEPRECATION")
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(real)
        return real.widthPixels to real.heightPixels
    }

    private fun keyFrame(e: Encoder) =
        e.codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })

    private fun drain(e: Encoder, clock: PauseClock, stream: Boolean) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val index = e.codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                e.format = e.codec.outputFormat
                if (stream) { Streamer.videoFormat(e.codec.outputFormat, e.w, e.h); continue }
                return // кадры ждут в кодере, пока не запущен MediaMuxer
            }
            if (index < 0) return
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val now = System.nanoTime() / 1000
                val offset = e.offset ?: (now - info.presentationTimeUs)
                    .let { if (kotlin.math.abs(it) > 10_000_000) it else 0L }
                e.offset = offset
                clock.map(info.presentationTimeUs + offset)?.let {
                    info.presentationTimeUs = it
                    val data = e.codec.getOutputBuffer(index)!!
                    e.frames++
                    if (stream) Streamer.video(data, info) else record { mp4?.write(true, data, info) }
                }
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) e.done = true
            e.codec.releaseOutputBuffer(index, false)
            if (e.done) return
        }
    }

    /** Дописывает оставшиеся кадры перед закрытием файла или эфира. */
    private fun flush(e: Encoder, clock: PauseClock, stream: Boolean) {
        runCatching {
            e.codec.signalEndOfInputStream()
            val deadline = System.nanoTime() + 2_000_000_000
            while (!e.done && System.nanoTime() < deadline) {
                drain(e, clock, stream)
                Thread.sleep(3)
            }
        }
    }

    private fun close(e: Encoder, gl: Compositor?) {
        gl?.forget(e.surface)
        runCatching { e.codec.stop() }
        e.codec.release()
        e.surface.release()
    }

    /** Ошибка записи выключает только запись. */
    private fun record(action: () -> Unit) {
        try { action() } catch (e: Exception) { finishRecording("Ошибка записи: ${e.message}") }
    }

    private fun finishRecording(error: String?) {
        val output = mp4
        mp4 = null
        if (error != null) recordWanted = false
        val saved = output?.close()
        if (output == null && error == null) return
        Recorder.state.value = RecordingState(message = listOfNotNull(error,
            saved?.let { if (it) "Сохранено в Movies/MobileOBS" else "Запись не сохранена" }).joinToString(". "))
    }

    override fun run() {
        Streamer.reset()
        SceneBus.directSession.value = direct
        var gl: Compositor? = null
        var display: VirtualDisplay? = null
        var rec: Encoder? = null
        var live: Encoder? = null
        var directTarget: Encoder? = null
        var failure: String? = null
        val callback = object : MediaProjection.Callback() {
            override fun onStop() { stopRequested = true }
            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                SceneBus.captureVisible.value = isVisible
            }
            override fun onCapturedContentResize(width: Int, height: Int) {
                if (width > 0 && height > 0) source = width to height
            }
        }
        try {
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            context.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
            source = screenSizeNow()
            SceneBus.captureVisible.value = true
            SceneBus.lastFrame = null
            val startUs = System.nanoTime() / 1000
            val clock = PauseClock(startUs)
            sessionClock = clock
            var audioTried = false
            var wasStreaming = false
            var liveFailed = false
            var captureSize = 0 to 0
            var checked = 0L
            var wasPaused = false
            var second = startUs
            while (!stopRequested) {
                val now = System.nanoTime() / 1000
                val streaming = Streamer.state.value.active
                if (!recordWanted && !streaming) break
                // Новый эфир: ещё раз пробуем аудиокодер, если раньше он не создался
                if (streaming && !wasStreaming && audio == null) audioTried = false
                wasStreaming = streaming
                if (!streaming) liveFailed = false
                // MediaProjection -> VirtualDisplay -> Compositor -> Surface кодера
                fun attach(e: Encoder) {
                    if (direct) return
                    val g = gl
                    if (g == null) gl = Compositor(context, e.surface, e.w, e.h)
                    else g.target(e.surface, e.w, e.h)
                }
                if (recordWanted && rec == null) try {
                    check(!direct || live == null) { "прямой захват поддерживает только один выход" }
                    rec = open(metrics, Recorder.settings, 2, if (Recorder.hevc) "video/hevc" else MIME).also { attach(it) }
                } catch (e: Exception) {
                    finishRecording("Кодер записи: ${e.message}")
                }
                if (!recordWanted) rec?.let {
                    flush(it, clock, false); finishRecording(null)
                    if (directTarget === it) { display?.surface = null; directTarget = null }
                    close(it, gl); rec = null
                }
                if (streaming && live == null && !liveFailed) try {
                    val q = Streamer.quality
                    check(!direct || rec == null) { "прямой захват поддерживает только один выход: запись или эфир" }
                    live = open(metrics, q.video, q.gop, MIME, cbr = true).also { attach(it) }
                } catch (e: Exception) {
                    liveFailed = true
                    Streamer.fail("Кодер стрима: ${e.message}")
                }
                if (!streaming) live?.let {
                    if (directTarget === it) { display?.surface = null; directTarget = null }
                    close(it, gl); live = null; Streamer.clearVideo()
                }
                // Android до 14 не сообщает о повороте, поэтому проверяем сами
                if (Build.VERSION.SDK_INT < 34 && now - checked > 500_000) {
                    checked = now
                    source = screenSizeNow()
                }
                val largest = listOfNotNull(rec, live).maxByOrNull { it.w * it.h }
                // Без паузы цикл грузит ядро, пока эфир с неудачным кодером ещё не остановлен
                if (largest == null) { Thread.sleep(3); continue }
                val wanted = if (direct) largest.w to largest.h
                else contentSize(largest.w, largest.h, source.first, source.second)
                if (display == null) {
                    captureSize = wanted
                    SceneBus.screenSize.value = wanted
                    gl?.sourceSize(wanted.first, wanted.second)
                    directTarget = if (direct) largest else null
                    display = projection.createVirtualDisplay(
                        "MobileOBS", wanted.first, wanted.second, metrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                        if (direct) largest.surface else gl!!.screen, null, null,
                    )
                } else if (direct) {
                    if (directTarget !== largest) {
                        display?.resize(wanted.first, wanted.second, metrics.densityDpi)
                        display?.surface = largest.surface
                        directTarget = largest
                    }
                } else if (wanted != captureSize) {
                    captureSize = wanted
                    SceneBus.screenSize.value = wanted
                    gl?.sourceSize(wanted.first, wanted.second)
                    display?.resize(wanted.first, wanted.second, metrics.densityDpi)
                }
                // Как раньше: звук только если включён; стриму нужна дорожка (без разрешения тихая)
                if (audio == null && !audioTried && (AudioEngine.wanted(context) || streaming)) {
                    audioTried = true
                    try {
                        audio = AudioEngine(context, projection, clock, audioKbps * 1000) { data, meta ->
                            Streamer.audio(data, meta)
                            record { mp4?.write(false, data, meta) }
                        }
                    } catch (e: Exception) {
                        Streamer.fail("Аудиокодер недоступен: ${e.message}")
                    }
                }

                val r = rec
                val format = r?.format
                if (mp4 == null && r != null && format != null &&
                    (audio == null || audio?.output != null || now > r.openedAt + 3_000_000)
                ) record { mp4 = Mp4Output(context, format, audio?.output) }
                record { mp4?.pause(paused, now - startUs) }
                if (paused != wasPaused) { wasPaused = paused; if (!paused) r?.let { keyFrame(it) } }
                mp4?.let {
                    Recorder.state.value = RecordingState(if (paused) Status.PAUSED else Status.RECORDING,
                        it.seconds, "${r?.w}x${r?.h}, ${r?.fps} FPS")
                }
                if (Streamer.takeKeyRequest()) live?.let { keyFrame(it) }
                try {
                    audio?.step(null)
                } catch (e: Exception) {
                    audio?.release()
                    audio = null
                    Streamer.fail("Аудио отключено: ${e.message}")
                }
                // Пока MediaMuxer не запущен, в кодер записи больше не рисуем
                val due = listOfNotNull(rec, live).filter {
                    now >= it.next && !(it === rec && it.format != null && mp4 == null)
                }
                val compositor = gl
                if (compositor != null) due.forEach {
                    compositor.target(it.surface, it.w, it.h)
                    compositor.draw()
                    it.next = maxOf(it.next + 1_000_000L / it.fps, now)
                }
                // Ошибка кодера записи не должна останавливать эфир
                rec?.let {
                    try {
                        if (it.format == null || mp4 != null) drain(it, clock, false)
                    } catch (e: Exception) {
                        finishRecording("Ошибка кодера записи: ${e.message}")
                        if (directTarget === it) { display?.surface = null; directTarget = null }
                        close(it, gl)
                        rec = null
                    }
                }
                // Ошибка эфира не должна останавливать запись
                live?.let {
                    try {
                        drain(it, clock, true)
                    } catch (e: Exception) {
                        liveFailed = true
                        Streamer.fail("Ошибка стрима: ${e.message}")
                        if (directTarget === it) { display?.surface = null; directTarget = null }
                        close(it, gl)
                        live = null
                        Streamer.clearVideo()
                    }
                }
                if (now - second >= 1_000_000) {
                    live?.let { Streamer.fps(it.frames) }
                    listOfNotNull(rec, live).forEach { it.frames = 0 }
                    val count = gl?.screenFrames ?: 0L
                    val size = "${captureSize.first}×${captureSize.second}"
                    SceneBus.captureInfo.value = when {
                        direct -> "Прямой захват $size"
                        count > 0 -> "Захват $size, получено кадров экрана: $count"
                        now - startUs > 5_000_000 -> "Android не передаёт кадры экрана ($size). " +
                            "Перезапустите захват или включите прямой режим."
                        else -> "Ждём первый кадр экрана…"
                    }
                    second = now
                }
                Thread.sleep(3)
            }
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
        } finally {
            RecordingService.finishing.value = true
            runCatching { display?.release() }
            rec?.let { flush(it, sessionClock, false) }
            runCatching { audio?.release() }
            finishRecording(null)
            Streamer.sessionEnded()
            // В прямом режиме композитора нет, но кодеры всё равно нужно освободить
            rec?.let { runCatching { close(it, gl) } }
            live?.let { runCatching { close(it, gl) } }
            runCatching { gl?.release() }
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
            SceneBus.screenSize.value = 0 to 0
            SceneBus.captureInfo.value = ""
            SceneBus.privacy.value = false
            SceneBus.directSession.value = false
            failure?.let { Recorder.state.value = RecordingState(message = "Ошибка захвата: $it") }
            onFinished()
        }
    }
}
