package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class OutputTest {
    @Test fun canvases() {
        assertEquals(1920 to 1080, canvasSize(1080, Orientation.HORIZONTAL, 1080, 2400))
        assertEquals(1280 to 720, canvasSize(720, Orientation.HORIZONTAL, 1080, 2400))
        assertEquals(1080 to 1920, canvasSize(1080, Orientation.VERTICAL, 2400, 1080))
        assertEquals(720 to 1280, canvasSize(720, Orientation.VERTICAL, 2400, 1080))
        assertEquals(720 to 1280, canvasSize(720, Orientation.AUTO, 1080, 2400))
        assertEquals(1280 to 720, canvasSize(720, Orientation.AUTO, 2400, 1080))
    }

    @Test fun landscapeIsCenteredInVertical() {
        val box = fitBox(1080, 1920, 1920, 1080)
        assertEquals(0f, box.x, 0.01f)
        assertEquals(1080f, box.w, 0.01f)
        assertEquals(607.5f, box.h, 0.01f)
        assertEquals(656.25f, box.y, 0.01f)
    }

    @Test fun positionStaysInsideCanvas() {
        assertEquals(0f, fitBox(1080, 1920, 1920, 1080, posY = -1f).y, 0.01f)
        val low = fitBox(1080, 1920, 1920, 1080, posY = 1f)
        assertEquals(1920f, low.y + low.h, 0.01f)
    }

    @Test fun scaleKeepsAspect() {
        val box = fitBox(1080, 1920, 1920, 1080, scale = 0.5f)
        assertEquals(1920f / 1080, box.w / box.h, 0.001f)
        assertEquals(270f, box.x, 0.01f)
    }

    @Test fun backgroundCropsOnlyOneAxis() {
        val (x, y) = coverVisible(1080, 1920, 1920, 1080)
        assertEquals(0.3164f, x, 0.001f)
        assertEquals(1f, y, 0.001f)
    }

    @Test fun captureKeepsSourceAspect() {
        assertEquals(720 to 324, contentSize(720, 1280, 2400, 1080))
        assertEquals(576 to 1280, contentSize(720, 1280, 1080, 2400))
    }
}
