package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SnapTest {
    @Test fun snapsToCenter() = assertEquals(0.25f, snap(0.26f, 0.5f), 0.0001f)
    @Test fun keepsFarPosition() = assertEquals(0.1f, snap(0.1f, 0.5f), 0.0001f)
    @Test fun circleStaysRound() = assertEquals(100f to 100f, cameraBox(3, true, 200f, 100f, 1280, 720))
    @Test fun wrapsAngle() = assertEquals(-90f, normalizeAngle(630f), 0.001f)
    @Test fun keepsNegativeAngle() = assertEquals(-30f, normalizeAngle(-30f), 0.001f)
}
