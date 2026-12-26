package com.mobileobs.domain

/** Общая шкала звука и видео: вырезает паузы. Все времена в мкс одних часов. */
class PauseClock(private val base: Long) {
    private val pauses = mutableListOf<Pair<Long, Long>>()
    private var open: Long? = null
    fun pause(now: Long) { if (open == null) open = now }
    fun resume(now: Long) { open?.let { pauses.add(it to now) }; open = null }
    fun map(raw: Long): Long? {
        open?.let { if (raw >= it) return null }
        var skipped = 0L
        for ((start, end) in pauses) {
            if (raw >= end) skipped += end - start else if (raw >= start) return null
        }
        return maxOf(0L, raw - base - skipped)
    }
}

fun toPcm(sample: Float): Short = sample.coerceIn(-32768f, 32767f).toInt().toShort()
