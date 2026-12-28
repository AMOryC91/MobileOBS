package com.mobileobs.domain

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

private const val SIZE = 16384
private const val MASK = SIZE - 1

class VoiceShaper(private val rate: Int, private val target: Float = 258f) {
    private val input = FloatArray(SIZE)
    private val output = FloatArray(SIZE)
    private val weight = FloatArray(SIZE)
    private val maxPeriod = rate / 70
    private val minPeriod = rate / 400
    private val latency = maxPeriod * 5 / 2 + 64
    private val hop = rate / 100
    private val window = rate / 25
    private val small = FloatArray(window / 4)
    private val scores = FloatArray(maxPeriod / 4 + 1)
    private var now = 0L
    private var synth = 0.0
    private var analysis = 0.0
    private var period = rate / 200f
    private var voiced = false
    private var average = 130f
    private var seen = 0

    fun reset() {
        input.fill(0f); output.fill(0f); weight.fill(0f)
        now = 0L; synth = 0.0; analysis = 0.0
        period = rate / 200f; voiced = false
    }

    fun run(x: Float, semitones: Float, amount: Float): Float {
        input[(now and MASK.toLong()).toInt()] = x
        if (now >= window && now % hop == 0L) detect()
        val play = now - latency
        while (synth < play + maxPeriod) place(semitones, amount)
        var y = 0f
        if (play >= 0) {
            val at = (play and MASK.toLong()).toInt()
            y = output[at] / maxOf(weight[at], 0.5f)
            output[at] = 0f
            weight[at] = 0f
        }
        now++
        return y
    }

    private fun place(semitones: Float, amount: Float) {
        val length = if (voiced) period else rate / 200f
        val ratio = if (voiced) (target / average).coerceIn(0.7f, 2.3f) * 2f.pow(semitones / 12f) else 1f
        val formant = if (voiced) 1f + 0.25f * amount else 1f
        while (analysis + length / 2 < synth) analysis += length
        val half = (length / formant).toInt()
        val center = synth.toLong()
        for (k in -half..half) {
            val to = center + k
            if (to < 0 || to < now - latency) continue
            val gain = (0.5 + 0.5 * cos(PI * k / (half + 1))).toFloat()
            val at = (to and MASK.toLong()).toInt()
            output[at] += read(analysis + k * formant) * gain
            weight[at] += gain
        }
        synth += length / ratio
    }

    private fun read(position: Double): Float {
        if (position < 0 || position >= now) return 0f
        val whole = position.toLong()
        val part = (position - whole).toFloat()
        val a = input[(whole and MASK.toLong()).toInt()]
        return a + (input[((whole + 1) and MASK.toLong()).toInt()] - a) * part
    }

    private fun sample(back: Int) = input[((now - back) and MASK.toLong()).toInt()]

    private fun detect() {
        var energy = 0f
        for (i in small.indices) {
            val back = window - 1 - i * 4
            small[i] = (sample(back) + sample(back - 1) + sample(back - 2) + sample(back - 3)) / 4f
            energy += small[i] * small[i]
        }
        if (sqrt(energy / small.size) < 200f) { voiced = false; return }
        val low = minPeriod / 4
        val high = maxPeriod / 4
        var best = 0f
        for (lag in low..high) {
            var cross = 0f
            var first = 0f
            var second = 0f
            for (i in 0 until small.size - lag) {
                val a = small[i]
                val b = small[i + lag]
                cross += a * b; first += a * a; second += b * b
            }
            scores[lag] = cross / sqrt(first * second + 1f)
            best = maxOf(best, scores[lag])
        }
        if (best < 0.55f) { voiced = false; return }
        var lag = low
        while (lag < high && scores[lag] < best * 0.85f) lag++
        while (lag < high && scores[lag + 1] > scores[lag]) lag++
        period = lag * 4f
        voiced = true
        val pitch = rate / period
        seen = minOf(seen + 1, 150)
        if (abs(ln(pitch / average)) < 0.7f || seen < 20) average *= (pitch / average).pow(1f / seen)
    }
}
