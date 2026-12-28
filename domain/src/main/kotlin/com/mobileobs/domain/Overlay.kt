package com.mobileobs.domain

/** Шаг плавного перехода 0..1; полный переход занимает [duration] секунд. */
fun fadeStep(current: Float, on: Boolean, seconds: Float, duration: Float = 0.35f): Float =
    (current + (if (on) seconds else -seconds) / duration).coerceIn(0f, 1f)

/** Сортирует по сохранённому порядку id; неизвестные остаются в конце. */
fun <T> orderByIds(list: List<T>, ids: List<Long>, id: (T) -> Long): List<T> =
    list.sortedBy { val i = ids.indexOf(id(it)); if (i < 0) Int.MAX_VALUE else i }
