package com.mobileobs.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.*

@Composable
fun Sources(vm: StudioViewModel, selected: Long?, onSelect: (Long) -> Unit) {
    val context = LocalContext.current
    val scene by vm.activeId.collectAsStateWithLifecycle(null)
    val layers by vm.layers.collectAsStateWithLifecycle(emptyList())
    val id = scene ?: return Text("Сначала создайте или выберите сцену")
    fun add(type: LayerType, name: String, content: String = "") = vm.saveLayer(Layer(
        sceneId = id, type = type, name = name, content = content,
        color = if (type == LayerType.COLOR) 0xFF203050.toInt() else -1,
        order = (layers.maxOfOrNull { it.order } ?: -1) + 1,
    ))
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            add(LayerType.IMAGE, "Картинка", uri.toString())
        }
    }
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        TextButton({ add(LayerType.SCREEN, "Экран") }, enabled = layers.none { it.type == LayerType.SCREEN }) {
            Text("+Экран")
        }
        AddCamera { id ->
            vm.saveLayer(Layer(sceneId = scene!!, type = LayerType.CAMERA, name = "Камера", content = id,
                x = 0.6f, y = 0.6f, w = 0.35f, h = 0.35f, order = (layers.maxOfOrNull { it.order } ?: -1) + 1))
        }
        TextButton({ add(LayerType.COLOR, "Фон") }) { Text("+Цвет") }
        TextButton({ add(LayerType.TEXT, "Текст", "Текст") }) { Text("+Текст") }
        TextButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
            Text("+Картинка")
        }
    }
    Text("Список от нижнего слоя к верхнему")
    layers.forEach { l ->
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FilterChip(selected == l.id, { onSelect(l.id) }, { Text(l.name) })
            TextButton({ vm.saveLayer(l.copy(visible = !l.visible)) }) { Text(if (l.visible) "Виден" else "Скрыт") }
            TextButton({ vm.saveLayer(l.copy(locked = !l.locked)) }) { Text(if (l.locked) "🔒" else "🔓") }
            TextButton({ vm.move(layers, l.id, -1) }, enabled = !l.locked) { Text("↓") }
            TextButton({ vm.move(layers, l.id, 1) }, enabled = !l.locked) { Text("↑") }
            TextButton({ vm.deleteLayer(l.id) }, enabled = !l.locked) { Text("✕") }
        }
    }
    val l = layers.find { it.id == selected } ?: return
    if (!l.locked) {
        var title by remember(l.id) { mutableStateOf(l.name) }
        OutlinedTextField(title, { title = it; vm.saveLayer(l.copy(name = it)) }, label = { Text("Название") })
        if (l.type == LayerType.TEXT) {
            var text by remember(l.id) { mutableStateOf(l.content) }
            OutlinedTextField(text, { text = it; vm.saveLayer(l.copy(content = it)) }, label = { Text("Текст") })
        }
        if (l.type == LayerType.TEXT || l.type == LayerType.COLOR) {
            Row {
                listOf("Белый" to -1, "Красный" to 0xFFE53935.toInt(), "Зелёный" to 0xFF00FF00.toInt(),
                    "Синий" to 0xFF203050.toInt()).forEach { (name, color) ->
                    TextButton({ vm.saveLayer(l.copy(color = color)) }) { Text(name) }
                }
            }
        }
        if (l.type == LayerType.CAMERA) CameraProps(l) { vm.saveLayer(it) }
        Property("X", l.x, -1f..1f) { vm.saveLayer(l.transformed(x = it)) }
        Property("Y", l.y, -1f..1f) { vm.saveLayer(l.transformed(y = it)) }
        Property("Ширина", l.w, 0.05f..2f) { vm.saveLayer(l.transformed(w = it)) }
        Property("Высота", l.h, 0.05f..2f) { vm.saveLayer(l.transformed(h = it)) }
        Property("Поворот", l.rotation, -180f..180f) { vm.saveLayer(l.transformed(r = it)) }
        Property("Непрозрачность", l.alpha, 0f..1f) { vm.saveLayer(l.copy(alpha = it)) }
        if (l.type == LayerType.IMAGE) {
            TextButton({
                vm.saveLayer(l.copy(x = 0f, y = 0f, w = 1f, h = 1f, rotation = 0f,
                    order = layers.minOf { it.order } - 1))
            }) { Text("Сделать фоном") }
            FilterChip(l.chroma, { vm.saveLayer(l.copy(chroma = !l.chroma)) }, { Text("Хромакей (зелёный)") })
            Property("Допуск", l.tolerance, 0f..1f) { vm.saveLayer(l.copy(tolerance = it)) }
            Property("Сглаживание", l.smooth, 0f..0.5f) { vm.saveLayer(l.copy(smooth = it)) }
        }
    }
}

@Composable
private fun Property(name: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Text("$name: ${"%.2f".format(value)}")
    Slider(value, set, valueRange = range)
}
