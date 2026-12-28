package com.mobileobs.media

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import com.mobileobs.domain.VoiceChanger
import com.mobileobs.domain.toPcm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Прослушивание своего голоса с эффектом. Вызывать только с разрешением RECORD_AUDIO.
 * Пресет и ползунки читаются на ходу, поэтому их можно менять во время прослушивания.
 */
object VoiceMonitor {
    enum class Mode { IDLE, RECORDING, PLAYING, LIVE }

    val mode = MutableStateFlow(Mode.IDLE)
    val level = MutableStateFlow(0f)
    val error = MutableStateFlow("")
    val hasSample = MutableStateFlow(false)

    private const val RATE = 48000
    private const val CHUNK = 960 // 20 мс
    private const val MAX = RATE * 7

    private val sample = ShortArray(MAX)
    @Volatile private var length = 0
    @Volatile private var run = 0
    @Volatile private var finish = false
    private var worker: Thread? = null

    /** Наушники обязательны для живого режима: из динамика звук вернётся в микрофон и засвистит. */
    fun headphones(context: Context): Boolean =
        context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == 26 // TYPE_BLE_HEADSET
        }

    fun record() = start(Mode.RECORDING) { id ->
        finish = false
        length = 0
        hasSample.value = false
        input { mic ->
            val buffer = ShortArray(CHUNK)
            while (run == id && !finish && length < MAX) {
                val n = mic.read(buffer, 0, minOf(CHUNK, MAX - length))
                check(n >= 0) { "ошибка чтения микрофона $n" }
                buffer.copyInto(sample, length, 0, n)
                length += n
                meter(buffer, n)
            }
        }
        hasSample.value = length > 0
        // Запись закончилась (по кнопке или по времени): сразу проигрываем с эффектом.
        // finishRecording только поднимает флаг, а stop() меняет номер, и проигрывания не будет.
        if (length > 0 && run == id) playSample(id)
    }

    /** Останавливает запись и переходит к прослушиванию. */
    fun finishRecording() {
        finish = true
    }

    fun play() {
        if (length > 0) start(Mode.PLAYING) { playSample(it) }
    }

    fun live(context: Context) {
        val app = context.applicationContext
        if (!headphones(app)) {
            stop()
            error.value = "Подключите наушники, иначе будет свист"
            return
        }
        start(Mode.LIVE) { id ->
            val changer = VoiceChanger(RATE)
            val pcm = ShortArray(CHUNK / 2)
            val work = FloatArray(CHUNK / 2)
            var checked = 0
            input { mic ->
                output { out ->
                    while (run == id) {
                        val n = mic.read(pcm, 0, pcm.size)
                        check(n >= 0) { "ошибка чтения микрофона $n" }
                        meter(pcm, n)
                        process(changer, pcm, work, n)
                        out.write(pcm, 0, n)
                        if (++checked % 50 == 0 && !headphones(app)) break
                    }
                }
            }
        }
    }

    fun stop() {
        run++
        worker?.join(500)
        worker = null
        mode.value = Mode.IDLE
        level.value = 0f
    }

    private fun start(next: Mode, body: (Int) -> Unit) {
        stop()
        error.value = ""
        mode.value = next
        val id = run
        worker = thread(name = "voice-monitor") {
            try {
                body(id)
            } catch (e: Exception) {
                error.value = "Не получилось: ${e.message ?: e.javaClass.simpleName}"
            }
            if (run == id) {
                mode.value = Mode.IDLE
                level.value = 0f
            }
        }
    }

    private fun playSample(id: Int) {
        mode.value = Mode.PLAYING
        val changer = VoiceChanger(RATE)
        val pcm = ShortArray(CHUNK)
        val work = FloatArray(CHUNK)
        val total = length + RATE / 2 // хвост для эха
        output { out ->
            var at = 0
            while (run == id && at < total) {
                val n = minOf(CHUNK, total - at)
                for (i in 0 until n) pcm[i] = if (at + i < length) sample[at + i] else 0
                meter(pcm, n)
                process(changer, pcm, work, n)
                out.write(pcm, 0, n)
                at += n
            }
            if (run == id) Thread.sleep(200) // доиграть буфер
        }
    }

    private fun process(changer: VoiceChanger, pcm: ShortArray, work: FloatArray, n: Int) {
        for (i in 0 until n) work[i] = pcm[i].toFloat()
        // Для проверки эффект включён всегда, даже если для эфира выключен
        changer.process(work, n, Voice.settings.value.copy(on = true))
        for (i in 0 until n) pcm[i] = toPcm(work[i])
    }

    private fun meter(pcm: ShortArray, n: Int) {
        var peak = 0
        for (i in 0 until n) peak = maxOf(peak, abs(pcm[i].toInt()))
        level.value = (peak / 32768f).coerceAtMost(1f)
    }

    @SuppressLint("MissingPermission")
    private fun input(use: (AudioRecord) -> Unit) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 4))
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "микрофон занят" }
            use(mic)
        } finally {
            mic.release()
        }
    }

    private fun output(use: (AudioTrack) -> Unit) {
        val min = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val out = AudioTrack.Builder()
            // Проверка голоса не должна попадать в захват системного звука
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, CHUNK * 2))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        try {
            out.play()
            use(out)
        } finally {
            out.release()
        }
    }
}
