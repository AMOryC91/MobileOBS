package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ScaledSizeTest {
    @Test fun scalesDown() = assertEquals(1280 to 720, scaledSize(2560, 1440, 720))
    @Test fun neverUpscales() = assertEquals(640 to 480, scaledSize(640, 480, 1080))
}
