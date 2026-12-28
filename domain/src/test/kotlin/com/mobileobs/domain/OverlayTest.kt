package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayTest {
    @Test fun fadesInByTime() = assertEquals(0.5f, fadeStep(0f, true, 0.175f), 0.001f)
    @Test fun fadeStopsAtZero() = assertEquals(0f, fadeStep(0.2f, false, 1f), 0.001f)
    @Test fun keepsSavedOrder() =
        assertEquals(listOf(3L, 1L, 2L), orderByIds(listOf(1L, 2L, 3L), listOf(3L, 1L)) { it })
}
