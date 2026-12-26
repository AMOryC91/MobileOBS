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
import android.os.SystemClock
import android.provider.MediaStore
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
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
        var display: VirtualDisplay? = null
        var file: ParcelFileDescriptor? = null
        var uri: Uri? = null
        var track = -1
        var last = -1L
        var saved = false
        var failure: String? = null
        var info = ""
        val callback = object : MediaProjection.Callback() {
            override fun onStop() { stopRequested = true }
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
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            )
            info = "${w}x$h, ${settings.fps} FPS, ${encoder.name}" +
                if (encoder.isHardwareAccelerated) " (аппаратный)" else " (программный)"

            val buffer = MediaCodec.BufferInfo()
            var base = -1L
            var rebase = false
            var recordedMs = 0L
            var tick = SystemClock.elapsedRealtime()
            var deadline = 0L
            while (true) {
                val now = SystemClock.elapsedRealtime()
                if (!paused && deadline == 0L) recordedMs += now - tick
                tick = now
                if (stopRequested && deadline == 0L) {
                    deadline = now + 3000
                    display?.surface = null
                    enc.signalEndOfInputStream()
                }
                if (deadline != 0L && now > deadline) break
                val status = if (deadline != 0L) Status.SAVING else if (paused) Status.PAUSED else Status.RECORDING
                Recorder.state.value = RecordingState(status, recordedMs / 1000, info)
                if (paused) rebase = true
                else if (rebase) enc.setParameters(Bundle().apply {
                    putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
                })

                val index = enc.dequeueOutputBuffer(buffer, 10_000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = mux.addTrack(enc.outputFormat)
                    mux.start()
                }
                if (index < 0) continue
                val config = buffer.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                val key = buffer.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                if (!paused && !config && buffer.size > 0 && track >= 0 && (!rebase || key)) {
                    val pts = buffer.presentationTimeUs
                    if (base < 0) base = pts
                    else if (rebase) base = pts - (last + 1_000_000L / settings.fps)
                    rebase = false
                    last = maxOf(pts - base, last + 1)
                    buffer.presentationTimeUs = last
                    mux.writeSampleData(track, enc.getOutputBuffer(index)!!, buffer)
                }
                val end = buffer.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                enc.releaseOutputBuffer(index, false)
                if (end) break
            }
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
        } finally {
            runCatching { display?.release() }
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
