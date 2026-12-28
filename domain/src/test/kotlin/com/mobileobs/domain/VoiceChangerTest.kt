package com.mobileobs.domain

import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceChangerTest {
    private fun tone() = FloatArray(1024) { (8000 * sin(it * 0.03)).toFloat() }

    @Test fun offLeavesSignalUntouched() {
        val buffer = tone()
        VoiceChanger().process(buffer, buffer.size, VoiceSettings(on = false))
        assertArrayEquals(tone(), buffer, 0f)
    }

    @Test fun everyPresetStaysInPcmRange() = VoicePreset.entries.forEach { preset ->
        val voice = VoiceChanger()
        repeat(100) {
            val buffer = tone()
            voice.process(buffer, buffer.size, VoiceSettings(on = true, preset = preset, intensity = 1f))
            assertTrue(preset.name, buffer.all { !it.isNaN() && abs(it) < 32767f })
        }
    }

    @Test fun becomesIdleAfterSwitchOff() {
        val voice = VoiceChanger()
        repeat(3) { voice.process(tone(), 1024, VoiceSettings(on = true)) }
        repeat(3) { voice.process(tone(), 1024, VoiceSettings(on = false)) }
        assertTrue(voice.idle)
    }
}
