package com.mobileobs.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.mobileobs.domain.*
import java.util.Locale

private fun show(v: Float) = String.format(Locale.US, "%.1f", v).removeSuffix(".0")

@Composable
private fun NumberField(label: String, value: Float, modifier: Modifier, enabled: Boolean, set: (Float) -> Unit) {
    var text by remember { mutableStateOf(show(value)) }
    var focused by remember { mutableStateOf(false) }
    fun input(s: String) {
        text = s
        s.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }?.let(set)
    }
    // Пока пользователь печатает, поле не переписываем
    LaunchedEffect(value, focused) { if (!focused) text = show(value) }
    OutlinedTextField(text, ::input, modifier.onFocusChanged { focused = it.isFocused }, enabled = enabled,
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        trailingIcon = {
            TextButton({ input(if (text.startsWith("-")) text.drop(1) else "-$text") }, enabled = enabled) { Text("±") }
        })
}

@Composable
fun TransformPanel(l: Layer, save: (Layer) -> Unit) = key(l.id) {
    val free = !l.locked
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${l.name} · ${l.type}", Modifier.weight(1f))
        Text("Виден")
        Switch(l.visible, { save(l.copy(visible = it)) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (l.locked) "🔒 Заблокирован" else "🔓 Разблокирован", Modifier.weight(1f))
        Switch(l.locked, { save(l.copy(locked = it)) })
    }
    val half = Modifier.fillMaxWidth()
    @Composable fun pair(a: @Composable (Modifier) -> Unit, b: @Composable (Modifier) -> Unit) =
        Row(half, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            a(Modifier.weight(1f))
            b(Modifier.weight(1f))
        }
    pair({ m -> NumberField("X, %", l.x * 100, m, free) { save(l.transformed(x = it / 100)) } },
        { m -> NumberField("Y, %", l.y * 100, m, free) { save(l.transformed(y = it / 100)) } })
    pair({ m ->
        NumberField("Ширина, %", l.w * 100, m, free) {
            val w = (it / 100).coerceIn(0.05f, 2f)
            save(l.transformed(w = w, h = if (l.lockAspect) l.h * w / l.w else l.h))
        }
    }, { m ->
        NumberField("Высота, %", l.h * 100, m, free) {
            val h = (it / 100).coerceIn(0.05f, 2f)
            save(l.transformed(w = if (l.lockAspect) l.w * h / l.h else l.w, h = h))
        }
    })
    pair({ m -> NumberField("Поворот (°)", l.rotation, m, free) { save(l.copy(rotation = normalizeAngle(it))) } },
        { m -> TextButton({ save(l.copy(rotation = 0f)) }, m, enabled = free) { Text("Сбросить 0°") } })
    FilterChip(l.lockAspect, { save(l.copy(lockAspect = !l.lockAspect)) }, { Text("🔗 Сохранять пропорции") },
        enabled = free)
    Text("Прозрачность (непрозрачность ${(l.alpha * 100).toInt()}%)")
    Slider(l.alpha, { save(l.copy(alpha = it)) }, enabled = free)
}
