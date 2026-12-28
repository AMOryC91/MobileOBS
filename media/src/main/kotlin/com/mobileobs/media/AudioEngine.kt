package com.mobileobs.media

import java.nio.ByteBuffer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import com.mobileobs.domain.PauseClock
import com.mobileobs.domain.VoiceChanger
import com.mobileobs.domain.VoiceSettings
import com.mobileobs.domain.toPcm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs

data class AudioSettings(
    val systemOn: Boolean = true, val micOn: Boolean = true,
    val systemMute: Boolean = false, val micMute: Boolean = false,
    val systemGain: Float = 1f, val micGain: Float = 1f, val master: Float = 1f,
    val ns: Boolean = false, val aec: Boolean = false, val agc: Boolean = false,
)
data class AudioMeters(
    val system: Float = 0f, val mic: Float = 0f,
    val systemState: String = "не записывается", val micState: String = "не записывается",
    val effects: String = "",
)
object Voice {
    val settings = MutableStateFlow(VoiceSettings())
}
object Mixer {
    val settings = MutableStateFlow(AudioSettings())
    val meters = MutableStateFlow(AudioMeters())
}

private const val RATE = 48000
private const val CHUNK = 1024

private class Source(private val create: () -> AudioRecord) {
    var record: AudioRecord? = null
    var state = "выключен"
    var level = 0f
    private var failed = false
    private var silent = 0
    private val fifo = ShortArray(RATE)
    private var size = 0
    private var primed = false

    fun sync(on: Boolean) {
        if (!on) { close(); failed = false; state = "выключен"; return }
        if (record != null || failed) return
        try {
            val r = create()
            record = r
            r.startRecording()
            check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "источник занят или запрещён" }
            state = "активен"
        } catch (e: Exception) {
            fail(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fail(reason: String) { close(); failed = true; state = "недоступен: $reason" }

    fun poll() {
        val r = record ?: return
        val n = r.read(fifo, size, fifo.size - size, AudioRecord.READ_NON_BLOCKING)
        if (n < 0) return fail("ошибка чтения $n")
        size += n
        val extra = size - RATE / 5 // не накапливаем больше 200 мс
        if (extra > 0) drop(extra)
    }

    private fun drop(n: Int) {
        fifo.copyInto(fifo, 0, n, size)
        size -= n
    }

    private val scratch = FloatArray(CHUNK)

    fun mix(into: FloatArray, gain: Float, voice: VoiceChanger? = null) {
        if (!primed && size < RATE * 60 / 1000) { level = 0f; return } // запас против опережения
        primed = size >= CHUNK
        val n = minOf(size, CHUNK)
        var raw = 0
        for (i in 0 until n) {
            scratch[i] = fifo[i].toFloat()
            raw = maxOf(raw, abs(fifo[i].toInt()))
        }
        voice?.process(scratch, n, Voice.settings.value)
        var peak = 0f
        for (i in 0 until n) {
            into[i] += scratch[i] * gain
            peak = maxOf(peak, abs(scratch[i]))
        }
        drop(n)
        level = (peak * gain / 32768f).coerceAtMost(1f)
        silent = if (raw == 0) silent + 1 else 0
    }

    fun label() = if (record != null && silent > 150) "нет сигнала (тишина или захват запрещён приложением)" else state

    fun close() {
        runCatching { record?.stop() }
        record?.release()
        record = null
        size = 0
        primed = false
        level = 0f
    }
}

internal class AudioEngine(
    context: Context,
    projection: MediaProjection,
    private val clock: PauseClock,
    private val bitrate: Int,
    private val onData: (ByteBuffer, MediaCodec.BufferInfo) -> Unit,
) {
    var output: MediaFormat? = null
        private set
    var done = false
        private set
    private val voice = VoiceChanger(RATE)
    private var startUs = 0L
    private var frames = 0L
    private var last = -1L
    private var eos = false
    private val info = MediaCodec.BufferInfo()
    private val format = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()

    private val system = Source {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
        AudioRecord.Builder().setAudioPlaybackCaptureConfig(config)
            .setAudioFormat(format).setBufferSizeInBytes(RATE).build()
    }
    private var echoMode = false
    private val effects = mutableMapOf<String, AudioEffect?>()
    private val mic = Source {
        val source = if (echoMode) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC
        AudioRecord.Builder().setAudioSource(source)
            .setAudioFormat(format).setBufferSizeInBytes(RATE).build()
    }

    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
        val out = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1)
        out.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        out.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        out.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
        configure(out, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }

    private fun releaseEffects() {
        effects.values.forEach { it?.release() }
        effects.clear()
    }

    private fun effect(name: String, want: Boolean, available: Boolean, create: (Int) -> AudioEffect?): String {
        val session = mic.record?.audioSessionId ?: return "$name: микрофон не активен"
        if (!available) return "$name: не поддерживается"
        val fx = effects.getOrPut(name) { runCatching { create(session) }.getOrNull() } ?: return "$name: не удалось создать"
        fx.setEnabled(want)
        val on = fx.enabled
        return "$name: " + if (on != want) "не переключился" else if (on) "включён" else "выключен"
    }

    fun step(stopUs: Long?) {
        val s = Mixer.settings.value
        if (s.aec != echoMode) { releaseEffects(); mic.close(); echoMode = s.aec }
        if (!s.micOn) releaseEffects()
        system.sync(s.systemOn)
        mic.sync(s.micOn)
        if (startUs == 0L) startUs = System.nanoTime() / 1000
        val report = listOf(
            effect("Шумоподавление", s.ns, NoiseSuppressor.isAvailable()) { NoiseSuppressor.create(it) },
            effect("Эхоподавление", s.aec, AcousticEchoCanceler.isAvailable()) { AcousticEchoCanceler.create(it) },
            effect("АРУ", s.agc, AutomaticGainControl.isAvailable()) { AutomaticGainControl.create(it) },
        ).joinToString("\n")
        system.poll()
        mic.poll()
        var chunks = 0
        while (!eos && chunks++ < 8) {
            val raw = startUs + frames * 1_000_000L / RATE
            val end = stopUs != null && raw >= stopUs
            if (!end && System.nanoTime() / 1000 < raw + 81_000) break
            val pts = clock.map(raw)
            var index = -1
            if (end || pts != null) {
                index = codec.dequeueInputBuffer(0)
                if (index < 0) break
            }
            if (end) {
                codec.queueInputBuffer(index, 0, 0, last + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                eos = true
                break
            }
            val sum = FloatArray(CHUNK)
            system.mix(sum, if (s.systemMute) 0f else s.systemGain)
            mic.mix(sum, if (s.micMute) 0f else s.micGain, voice)
            frames += CHUNK
            if (pts != null) {
                val buffer = codec.getInputBuffer(index)!!
                buffer.clear()
                val pcm = buffer.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer()
                sum.forEach { pcm.put(toPcm(it * s.master)) }
                codec.queueInputBuffer(index, 0, CHUNK * 2, pts, 0)
            }
        }
        Mixer.meters.value = AudioMeters(
            system.level * s.master, mic.level * s.master, system.label(), mic.label(), report,
        )
        drain()
    }

    private fun drain() {
        while (!done) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                output = codec.outputFormat
                Streamer.audioFormat(codec.outputFormat)
                continue
            }
            if (index < 0) return
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                last = maxOf(info.presentationTimeUs, last + 1)
                info.presentationTimeUs = last
                onData(codec.getOutputBuffer(index)!!, info)
            }
            done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            codec.releaseOutputBuffer(index, false)
        }
    }

    fun release() {
        releaseEffects()
        system.close()
        mic.close()
        runCatching { codec.stop() }
        codec.release()
        Mixer.meters.value = AudioMeters()
    }

    companion object {
        fun wanted(context: Context): Boolean {
            val s = Mixer.settings.value
            return (s.systemOn || s.micOn) && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        }
    }
}
