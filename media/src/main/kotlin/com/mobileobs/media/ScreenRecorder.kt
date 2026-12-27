package com.mobileobs.media

import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import com.mobileobs.domain.PauseClock
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.scaledSize
import kotlinx.coroutines.flow.MutableStateFlow

enum class Status { IDLE, RECORDING, PAUSED, SAVING }
data class RecordingState(val status: Status = Status.IDLE, val seconds: Long = 0, val message: String = "")
object Recorder { val state = MutableStateFlow(RecordingState()) }

private const val MIME = "video/avc"

internal class ScreenRecorder(
    private val context: Context,
    private val projection: MediaProjection,
    private val settings: VideoSettings,
    private val onFinished: () -> Unit,
) : Thread("screen-recorder") {
    @Volatile var paused = false
    @Volatile var stopRequested = false

    override fun run() {
        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var surface: Surface? = null
        var gl: Compositor? = null
        var display: VirtualDisplay? = null
        var file: ParcelFileDescriptor? = null
        var uri: Uri? = null
        var track = -1
        var audio: AudioEngine? = null
        var audioNote = "без звука"
        var last = -1L
        var saved = false
        var failure: String? = null
        var info = ""
        val callback = object : MediaProjection.Callback() {
            override fun onStop() { stopRequested = true }
            override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
                SceneBus.captureVisible.value = isVisible
            }
            override fun onCapturedContentResize(width: Int, height: Int) {
                val (cw, ch) = scaledSize(width, height, settings.height)
                SceneBus.screenSize.value = cw to ch
                display?.resize(cw, ch, context.resources.displayMetrics.densityDpi)
            }
        }
        try {
            projection.registerCallback(callback, Handler(Looper.getMainLooper()))
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            context.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
            val (w, h) = scaledSize(metrics.widthPixels, metrics.heightPixels, settings.height)
            val encoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { c -> c.isEncoder && c.supportedTypes.any { it.equals(MIME, true) } }
                .sortedByDescending { it.isHardwareAccelerated }
                .firstOrNull {
                    it.getCapabilitiesForType(MIME).videoCapabilities
                        ?.areSizeAndRateSupported(w, h, settings.fps.toDouble()) == true
                } ?: error("Нет H.264 энкодера для ${w}x$h, ${settings.fps} FPS. Снизьте настройки.")
            val range = encoder.getCapabilitiesForType(MIME).videoCapabilities?.bitrateRange
            val wanted = settings.bitrateKbps * 1000
            val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, range?.clamp(wanted) ?: wanted)
                setInteger(MediaFormat.KEY_FRAME_RATE, settings.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
            }
            val enc = MediaCodec.createByCodecName(encoder.name)
            codec = enc
            enc.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = enc.createInputSurface()
            enc.start()
            SceneBus.screenSize.value = w to h
            SceneBus.captureVisible.value = true
            SceneBus.lastFrame = null
            val compositor = Compositor(context, surface, w, h)
            gl = compositor
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "OBS_${System.currentTimeMillis()}.mp4")
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/MobileOBS")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Не удалось создать файл")
            file = context.contentResolver.openFileDescriptor(uri, "rw") ?: error("Не удалось открыть файл")
            val mux = MediaMuxer(file.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            display = projection.createVirtualDisplay(
                "MobileOBS", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, compositor.screen, null, null,
            )
            info = "${w}x$h, ${settings.fps} FPS, ${encoder.name}" +
                if (encoder.isHardwareAccelerated) " (аппаратный)" else " (программный)"

            val buffer = MediaCodec.BufferInfo()
            val startUs = System.nanoTime() / 1000
            val clock = PauseClock(startUs)
            if (AudioEngine.wanted(context)) {
                try {
                    audio = AudioEngine(context, projection, clock)
                    audioNote = "звук AAC"
                } catch (e: Exception) {
                    audioNote = "без звука: ${e.message}"
                }
            }
            var muxing = false
            var nextFrame = 0L
            var needKey = false
            var wasPaused = false
            var videoDone = false
            var shift: Long? = null
            var stopUs: Long? = null
            var seconds = 0L
            while (!videoDone || audio?.done == false) {
                val now = System.nanoTime() / 1000
                if (stopRequested && stopUs == null) {
                    stopUs = now
                    display?.surface = null
                    enc.signalEndOfInputStream()
                }
                if (stopUs != null && now > stopUs + 3_000_000) break
                if (paused != wasPaused && stopUs == null) {
                    wasPaused = paused
                    if (paused) clock.pause(now) else { clock.resume(now); needKey = true }
                }
                clock.map(now)?.let { seconds = it / 1_000_000 }
                val status = if (stopUs != null) Status.SAVING else if (wasPaused) Status.PAUSED else Status.RECORDING
                Recorder.state.value = RecordingState(status, seconds, "$info, $audioNote")
                if (needKey) enc.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })
                try {
                    audio?.step(mux, muxing, stopUs)
                } catch (e: Exception) {
                    audio?.release()
                    audio = null
                    audioNote = "звук отключён из-за ошибки: ${e.message}"
                }
                if (!muxing) {
                    if (audio?.track == -1 && now > startUs + 3_000_000) {
                        audio?.release()
                        audio = null
                        audioNote = "без звука: кодер не ответил"
                    }
                    if (track >= 0 && audio?.track != -1) {
                        mux.start()
                        muxing = true
                    }
                }
                if (stopUs == null && now >= nextFrame && (muxing || track < 0)) {
                    compositor.draw()
                    nextFrame = now + 1_000_000L / settings.fps
                }
                if (videoDone || (track >= 0 && !muxing)) {
                    Thread.sleep(5)
                    continue
                }
                val index = enc.dequeueOutputBuffer(buffer, 4_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) track = mux.addTrack(enc.outputFormat)
                if (index < 0) continue
                val config = buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                val key = buffer.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (!config && buffer.size > 0 && muxing) {
                    // Страховка на случай, если кадры помечены другими часами
                    val offset = shift ?: (now - buffer.presentationTimeUs)
                        .let { if (kotlin.math.abs(it) > 10_000_000) it else 0L }
                    shift = offset
                    val pts = clock.map(buffer.presentationTimeUs + offset)
                    if (pts != null && (!needKey || key)) {
                        needKey = false
                        last = maxOf(pts, last + 1)
                        buffer.presentationTimeUs = last
                        mux.writeSampleData(track, enc.getOutputBuffer(index)!!, buffer)
                    }
                }
                videoDone = buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                enc.releaseOutputBuffer(index, false)
            }
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
        } finally {
            runCatching { display?.release() }
            runCatching { audio?.release() }
            runCatching { gl?.release() }
            if (last >= 0) saved = runCatching { muxer!!.stop() }.isSuccess
            runCatching { muxer?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { surface?.release() }
            runCatching { file?.close() }
            uri?.let { target ->
                runCatching {
                    if (saved) context.contentResolver.update(
                        target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null,
                    ) else context.contentResolver.delete(target, null, null)
                }.onFailure { failure = "Файл не опубликован: ${it.message}" }
            }
            runCatching { projection.unregisterCallback(callback) }
            runCatching { projection.stop() }
            val result = if (saved) "Сохранено в Movies/MobileOBS" else "Запись не сохранена"
            Recorder.state.value = RecordingState(message = failure?.let { "Ошибка: $it. $result" } ?: result)
            onFinished()
        }
    }
}
