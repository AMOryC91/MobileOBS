package com.mobileobs.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

enum class VoicePreset(val title: String, val semitones: Float) {
    ROBOT("Robot", 0f), DEEP("Deep Voice", -5f), HIGH("High Voice", 4f), ALIEN("Alien", 3f),
    VIDEO("Как в видео", 0f), RADIO("Radio", 0f), ECHO("Echo", 0f), DISTORTION("Distortion", 0f), CHIPMUNK("Chipmunk", 9f),
}

data class VoiceSettings(
    val on: Boolean = false, val preset: VoicePreset = VoicePreset.ROBOT,
    val intensity: Float = 0.7f, val pitch: Float = 0f, val balance: Float = 1f,
)

private class Biquad(rate: Int, freq: Float, highPass: Boolean) {
    private val b0: Float
    private val b1: Float
    private val b2: Float
    private val a1: Float
    private val a2: Float
    private var z1 = 0f
    private var z2 = 0f

    init {
        val w = 2 * PI * freq / rate
        val alpha = sin(w) / (2 * 0.707)
        val c = cos(w)
        val a0 = 1 + alpha
        val edge = if (highPass) (1 + c) / 2 else (1 - c) / 2
        b0 = (edge / a0).toFloat()
        b1 = ((if (highPass) -(1 + c) else 1 - c) / a0).toFloat()
        b2 = b0
        a1 = (-2 * c / a0).toFloat()
        a2 = ((1 - alpha) / a0).toFloat()
    }

    fun run(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    fun reset() { z1 = 0f; z2 = 0f }
}

/**
 * Обработка голоса на месте, моно, шкала PCM16. Все буферы созданы заранее:
 * [process] не выделяет память и не берёт блокировок.
 */
class VoiceChanger(private val rate: Int = 48000) {
    private val grain = rate * 30 / 1000
    private val ring = FloatArray(4096)
    private var write = 0
    private var phase = 0f
    private var ratio = 1f
    private val echo = FloatArray(rate / 4)
    private var echoAt = 0
    private val robot = FloatArray(rate / 100)
    private var robotAt = 0
    private val alien = FloatArray(rate / 320)
    private var alienAt = 0
    private var osc = 0.0
    private var low = 0f
    private val highPass = Biquad(rate, 400f, true)
    private val lowPass = Biquad(rate, 2800f, false)
    private val shaper = VoiceShaper(rate)
    private val body = Biquad(rate, 160f, true)
    private var active = VoicePreset.ROBOT
    private var blend = 0f
    private var dirty = false

    /** true, когда обработка полностью остановлена. */
    val idle get() = blend == 0f && !dirty

    private fun resetEffects() {
        echo.fill(0f); robot.fill(0f); alien.fill(0f)
        low = 0f; osc = 0.0
        highPass.reset(); lowPass.reset(); body.reset(); shaper.reset()
    }

    fun process(buffer: FloatArray, count: Int, s: VoiceSettings) {
        if (!s.on && blend == 0f) {
            if (dirty) { resetEffects(); ring.fill(0f); phase = 0f; dirty = false }
            return
        }
        if (blend == 0f && active != s.preset) { resetEffects(); active = s.preset }
        dirty = true
        val step = 50f / rate // переход 20 мс
        val amount = s.intensity.coerceIn(0f, 1f)
        for (i in 0 until count) {
            val x = buffer[i]
            val target = if (s.on && s.preset == active) s.balance.coerceIn(0f, 1f) else 0f
            blend = if (blend < target) minOf(target, blend + step) else maxOf(target, blend - step)
            val semitones = (active.semitones * (0.3f + amount) + s.pitch).coerceIn(-12f, 12f)
            val wet = if (active == VoicePreset.VIDEO) body.run(shaper.run(x, s.pitch, amount)) * 1.6f
                else effect(shift(x, semitones, i == 0), amount)
            buffer[i] = limit(x + (wet - x) * blend)
            // Новый пресет включается только из тишины эффекта, поэтому без щелчка
            if (blend == 0f && s.on && active != s.preset) { resetEffects(); active = s.preset }
        }
    }

    private var wantedRatio = 1f

    /** Сдвиг высоты двумя читающими головками с перекрёстным затуханием. */
    private fun shift(x: Float, semitones: Float, update: Boolean): Float {
        if (update) wantedRatio = 2f.pow(semitones / 12f)
        ratio += (wantedRatio - ratio) * 0.001f
        ring[write] = x
        phase += 1f - ratio
        while (phase < 0f) phase += grain
        while (phase >= grain) phase -= grain
        val other = if (phase >= grain / 2) phase - grain / 2 else phase + grain / 2
        val gain = 1f - abs(2f * phase / grain - 1f)
        val shifted = read(phase + 2f) * gain + read(other + 2f) * (1f - gain)
        write = (write + 1) and 4095
        // Без сдвига отдаём исходный сигнал, чтобы не было гребёнки и задержки
        val mix = minOf(1f, abs(ratio - 1f) / 0.02f)
        return x + (shifted - x) * mix
    }

    private fun read(delay: Float): Float {
        val at = write - delay + 4096f
        val whole = at.toInt()
        val part = at - whole
        val a = ring[whole and 4095]
        return a + (ring[(whole + 1) and 4095] - a) * part
    }

    private fun wave(frequency: Float): Float {
        osc += frequency / rate.toDouble()
        if (osc >= 1.0) osc -= 1.0
        return sin(2 * PI * osc).toFloat()
    }

    private fun effect(x: Float, i: Float): Float = when (active) {
        VoicePreset.ROBOT -> {
            val ringed = x * wave(60f) * 1.4f
            val comb = ringed + robot[robotAt] * 0.55f
            robot[robotAt] = comb
            robotAt = (robotAt + 1) % robot.size
            x + (comb * 0.8f - x) * i
        }
        VoicePreset.DEEP -> {
            low += (x - low) * 0.35f
            x + (low * 1.15f - x) * i
        }
        VoicePreset.ALIEN -> {
            val modulated = x * (1f - i + i * wave(140f) * 1.6f)
            val out = modulated + alien[alienAt] * 0.5f * i
            alien[alienAt] = out
            alienAt = (alienAt + 1) % alien.size
            out * 0.8f
        }
        VoicePreset.RADIO -> {
            val band = lowPass.run(highPass.run(x))
            val k = band / 32768f * 3f
            x + (k / (1f + abs(k)) * 32768f * 0.8f - x) * i
        }
        VoicePreset.ECHO -> {
            val late = echo[echoAt]
            echo[echoAt] = x + late * (0.2f + 0.4f * i)
            echoAt = (echoAt + 1) % echo.size
            x * 0.8f + late * 0.5f * i
        }
        VoicePreset.DISTORTION -> {
            val drive = 1f + 12f * i
            val k = x / 32768f * drive
            k / (1f + abs(k)) * 32768f / drive.pow(0.6f)
        }
        VoicePreset.HIGH, VoicePreset.CHIPMUNK, VoicePreset.VIDEO -> x
    }

    /** Мягкое ограничение пиков вместо резкого клиппинга. */
    private fun limit(y: Float): Float {
        val size = abs(y)
        if (size <= 28000f) return y
        val over = (size - 28000f) / 4767f
        val soft = 28000f + 4767f * over / (1f + over)
        return if (y < 0) -soft else soft
    }
}
