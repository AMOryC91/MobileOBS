package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SceneNameTest {
    @Test fun trims() = assertEquals("Игра", normalizeSceneName("  Игра "))
    @Test fun rejectsBlank() = assertNull(normalizeSceneName("   "))
    @Test fun limitsLength() = assertEquals(40, normalizeSceneName("a".repeat(50))?.length)
}
