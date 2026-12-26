package com.mobileobs.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class LayerTest {
    private fun layer(id: Long) = Layer(id, 1, LayerType.COLOR, "c", order = id.toInt())
    @Test fun movesUp() = assertEquals(listOf(2L, 1L), reorder(listOf(layer(1), layer(2)), 1, 1).map { it.id })
    @Test fun lockedStays() = assertEquals(0f, layer(1).copy(locked = true).transformed(x = 0.5f).x, 0f)
    @Test fun clampsSize() = assertEquals(2f, layer(1).transformed(w = 9f).w, 0f)
}
