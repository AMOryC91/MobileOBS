package com.mobileobs.domain

import kotlin.math.abs

/** Привязка к левому/верхнему краю, центру и правому/нижнему краю (в долях кадра). */
fun snap(pos: Float, size: Float, threshold: Float = 0.015f): Float =
    listOf(0f, 0.5f - size / 2, 1f - size).firstOrNull { abs(it - pos) < threshold } ?: pos

/** Любой угол → диапазон [-180; 180): 270 → -90, 405 → 45. */
fun normalizeAngle(degrees: Float): Float = ((degrees % 360f) + 540f) % 360f - 180f
