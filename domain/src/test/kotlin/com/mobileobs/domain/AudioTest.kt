package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioTest {
    @Test fun removesPause() {
        val clock = PauseClock(100)
        clock.pause(200)
        assertNull(clock.map(250))
        clock.resume(500)
        assertEquals(150L, clock.map(550))
        assertNull(clock.map(300))
    }
    @Test fun clips() = assertEquals(Short.MAX_VALUE, toPcm(50000f))
}
