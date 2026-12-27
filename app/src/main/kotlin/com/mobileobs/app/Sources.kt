package com.mobileobs.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.*
import com.mobileobs.media.SceneBus

private val icons = mapOf(LayerType.SCREEN to "🖥", LayerType.COLOR to "🎨", LayerType.TEXT to "🔤",
    LayerType.IMAGE to "🖼", LayerType.CAMERA to "📷", LayerType.BANNER to "✨")

@Composable
fun Sources(vm: StudioViewModel, selected: Long?, onSelect: (Long) -> Unit) {
    val context = LocalContext.current
    val scene by vm.activeId.collectAsStateWithLifecycle(null)
    val layers by vm.layers.collectAsStateWithLifecycle(emptyList())
    val sizes by SceneBus.sizes.collectAsStateWithLifecycle()
    val id = scene ?: return Text("Сначала создайте или выберите сцену")
    val top = (layers.maxOfOrNull { it.order } ?: -1) + 1
    fun add(type: LayerType, name: String, content: String = "") = vm.saveLayer(Layer(
        sceneId = id, type = type, name = name, content = content, order = top,
        color = if (type == LayerType.COLOR) 0xFF203050.toInt() else -1,
        w = if (type == LayerType.TEXT) 0.8f else 1f, h = if (type == LayerType.TEXT) 0.25f else 1f,
    ))
    fun keep(uri: Uri) = uri.toString().also {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) {
        if (it != null) add(LayerType.IMAGE, "Картинка", keep(it))
    }
    val gif = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) add(LayerType.BANNER, "Баннер", keep(it))
    }
    var picking by remember { mutableStateOf(false) }
    if (picking) AppPicker({ picking = false }) { pkg, label ->
        val screen = layers.find { it.type == LayerType.SCREEN }
        vm.saveLayer(screen?.copy(content = pkg, name = label) ?: Layer(sceneId = id, type = LayerType.SCREEN,
            name = label, content = pkg, order = (layers.minOfOrNull { it.order } ?: 1) - 1))
    }
    Section("Добавить источник") {
        Chips {
            AssistChip({ add(LayerType.SCREEN, "Экран") }, { Text("🖥 Экран") },
                enabled = layers.none { it.type == LayerType.SCREEN })
            AssistChip({
                picking = true
            }, { Text("📱 Приложение") })
            AddCamera { camera ->
                vm.saveLayer(Layer(sceneId = id, type = LayerType.CAMERA, name = "Камера", content = camera,
                    x = 0.6f, y = 0.6f, w = 0.35f, h = 0.35f, order = top))
            }
            AssistChip({ image.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                { Text("🖼 Фото") })
            AssistChip({ add(LayerType.TEXT, "Текст", "Текст") }, { Text("🔤 Текст") })
            AssistChip({ gif.launch(arrayOf("image/gif", "image/webp", "image/png", "image/apng", "video/mp4")) }, { Text("✨ Баннер") })
            AssistChip({ add(LayerType.COLOR, "Цвет") }, { Text("🎨 Цвет") })
        }
    }
    Section("Слои") {
        Text("Удерживайте и тяните слой, чтобы изменить порядок")
        layers.sortedByDescending { it.order }.forEach { l -> key(l.id) {
            var drag by remember { mutableFloatStateOf(0f) }
            Card(Modifier.fillMaxWidth().clickable { onSelect(l.id) }.pointerInput(l, layers) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { drag = 0f },
                    onDrag = { change, amount -> change.consume(); drag += amount.y },
                    onDragEnd = {
                        val steps = (-drag / size.height).roundToInt()
                        if (steps != 0 && !l.locked) vm.move(layers, l.id, steps)
                    },
                )
            }, colors = CardDefaults.cardColors(
                if (l.id == selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surface)) {
                Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${icons[l.type]} ${l.name}", Modifier.weight(1f), maxLines = 1)
                    Switch(l.visible, { vm.saveLayer(l.copy(visible = it)) })
                    TextButton({ vm.saveLayer(l.copy(locked = !l.locked)) }) { Text(if (l.locked) "🔒" else "🔓") }
                }
                Chips {
                    TextButton({ vm.move(layers, l.id, 1) }, enabled = !l.locked) { Text("↑") }
                    TextButton({ vm.move(layers, l.id, -1) }, enabled = !l.locked) { Text("↓") }
                    TextButton({ vm.saveLayer(l.copy(id = 0, name = l.name + " копия", order = top)) },
                        enabled = l.type != LayerType.SCREEN) { Text("Дублировать") }
                    TextButton({ vm.deleteLayer(l.id) }, enabled = !l.locked) { Text("Удалить") }
                }
            }
        } }
    }
    val l = layers.find { it.id == selected } ?: return
    if (l.locked) return
    fun save(n: Layer) { vm.saveLayer(n) }
    if (l.type == LayerType.SCREEN && l.content.isNotEmpty()) Section("Приложение") {
        val open by SceneBus.gateOpen.collectAsStateWithLifecycle()
        Text("Захватывается весь экран, в сцену попадает только ${l.name}.")
        Button({
            context.startActivity(Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }) { Text("Разрешить доступ к использованию") }
        if (!com.mobileobs.media.AppGate.allowed(context)) Text("Без этого разрешения вместо приложения будет пусто",
            color = MaterialTheme.colorScheme.error)
        else if (!open) Text("Приложение не открыто: держится последний кадр")
    }
    if (l.type == LayerType.TEXT) Section("Текст") {
        var text by remember(l.id) { mutableStateOf(l.content) }
        OutlinedTextField(text, { text = it; save(l.copy(content = it)) }, Modifier.fillMaxWidth(), minLines = 4)
        Pick(listOf("Слева", "Центр", "Справа"), l.align) { save(l.copy(align = it)) }
        Pick(listOf("Sans", "Serif", "Mono"), l.font) { save(l.copy(font = it)) }
        Chips {
            FilterChip(l.bold, { save(l.copy(bold = !l.bold)) }, { Text("Жирный") })
            FilterChip(l.italic, { save(l.copy(italic = !l.italic)) }, { Text("Курсив") })
            FilterChip(l.outline, { save(l.copy(outline = !l.outline)) }, { Text("Контур") })
            FilterChip(l.shadow, { save(l.copy(shadow = !l.shadow)) }, { Text("Тень") })
        }
        Property("Размер", l.textSize, 0.02f..0.25f) { save(l.copy(textSize = it)) }
        Property("Интервал", l.spacing, 0.8f..2f) { save(l.copy(spacing = it)) }
        Property("Между абзацами", l.paraGap, 0f..2f) { save(l.copy(paraGap = it)) }
        Text("Цвет текста")
        Colors(l.color) { save(l.copy(color = it)) }
        Property("Непрозрачность фона", (l.bg ushr 24) / 255f, 0f..1f) {
            save(l.copy(bg = ((it * 255).toInt() shl 24) or (l.bg and 0xFFFFFF)))
        }
        Colors(l.bg or (0xFF shl 24)) { save(l.copy(bg = (l.bg and (0xFF shl 24)) or (it and 0xFFFFFF))) }
    }
    if (l.type == LayerType.CAMERA) Section("Камера") { CameraProps(l, ::save) }
    if (l.type == LayerType.COLOR) Section("Цвет") { Colors(l.color) { save(l.copy(color = it)) } }
    if (l.type == LayerType.IMAGE || l.type == LayerType.SCREEN || l.type == LayerType.BANNER) Section("Масштаб") {
        Pick(listOf("Вписать", "Заполнить", "Растянуть"), l.scale) { save(l.copy(scale = it)) }
    }
    if (l.type == LayerType.IMAGE || l.type == LayerType.SCREEN || l.type == LayerType.BANNER) Section("Обрезка") {
        val frame by SceneBus.frameSize.collectAsStateWithLifecycle()
        Property("Слева", l.cropL, 0f..0.45f) { save(l.copy(cropL = it)) }
        Property("Сверху", l.cropT, 0f..0.45f) { save(l.copy(cropT = it)) }
        Property("Справа", l.cropR, 0f..0.45f) { save(l.copy(cropR = it)) }
        Property("Снизу", l.cropB, 0f..0.45f) { save(l.copy(cropB = it)) }
        if (l.scale == 1) {
            Property("Сдвиг по горизонтали", l.panX, -1f..1f) { save(l.copy(panX = it)) }
            Property("Сдвиг по вертикали", l.panY, -1f..1f) { save(l.copy(panY = it)) }
        }
        sizes[l.id]?.takeIf { it.first > 0 }?.let { (sw, sh) ->
            TextButton({
                save(l.copy(w = (sw * (1 - l.cropL - l.cropR) / frame.first).coerceIn(0.05f, 2f),
                    h = (sh * (1 - l.cropT - l.cropB) / frame.second).coerceIn(0.05f, 2f)))
            }) { Text("Оригинальный размер") }
        }
    }
    if (l.type == LayerType.BANNER) Section("Анимация") {
        if (sizes[l.id]?.first == 0) Text("Не удалось открыть файл (картинки: до 20 МБ и 1920 px)",
            color = MaterialTheme.colorScheme.error)
        Chips {
            FilterChip(l.loop, { save(l.copy(loop = !l.loop)) }, { Text("Повтор") })
            FilterChip(l.paused, { save(l.copy(paused = !l.paused)) }, { Text("Пауза") })
        }
        Property("Скорость", l.speed, 0.25f..3f) { save(l.copy(speed = it)) }
    }
    Section("Вид") {
        val frame by SceneBus.frameSize.collectAsStateWithLifecycle()
        FilterChip(l.lockAspect, { save(l.copy(lockAspect = !l.lockAspect)) }, { Text("🔗 Сохранять пропорции") })
        fun resize(w: Float, h: Float) = save(l.transformed(w = w, h = h))
        Property("Ширина", l.w, 0.05f..2f) { resize(it, if (l.lockAspect) l.h * it / l.w else l.h) }
        Property("Высота", l.h, 0.05f..2f) { resize(if (l.lockAspect) l.w * it / l.h else l.w, it) }
        TextButton({
            val src = sizes[l.id]
            val media = l.type == LayerType.IMAGE || l.type == LayerType.SCREEN || l.type == LayerType.BANNER
            val (w, h) = if (media && src != null && src.first > 0) {
                val k = minOf(1f, frame.first.toFloat() / src.first, frame.second.toFloat() / src.second)
                src.first * k / frame.first to src.second * k / frame.second
            } else if (l.type == LayerType.TEXT) 0.8f to 0.25f
            else if (l.type == LayerType.CAMERA) 0.35f to 0.35f
            else 1f to 1f
            save(l.copy(x = (1 - w) / 2, y = (1 - h) / 2, w = w, h = h, rotation = 0f, scale = 0,
                cropL = 0f, cropT = 0f, cropR = 0f, cropB = 0f))
        }) { Text("Сбросить размер") }
        TextButton({ save(l.copy(x = 0f, y = 0f, w = 1f, h = 1f, rotation = 0f)) }) { Text("На всю сцену") }
        Property("Непрозрачность", l.alpha, 0f..1f) { save(l.copy(alpha = it)) }
        if (l.type == LayerType.IMAGE || l.type == LayerType.BANNER) {
            FilterChip(l.chroma, { save(l.copy(chroma = !l.chroma)) }, { Text("Хромакей") })
            if (l.chroma) {
                Property("Допуск", l.tolerance, 0f..1f) { save(l.copy(tolerance = it)) }
                Property("Сглаживание", l.smooth, 0f..0.5f) { save(l.copy(smooth = it)) }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(true) }
    ElevatedCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text("${if (open) "▾" else "▸"} $title", Modifier.fillMaxWidth().clickable { open = !open }.padding(14.dp),
            style = MaterialTheme.typography.titleMedium)
        if (open) Column(Modifier.padding(horizontal = 10.dp).padding(bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
private fun Chips(content: @Composable RowScope.() -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(6.dp), content = content)

@Composable
private fun Pick(names: List<String>, selected: Int, set: (Int) -> Unit) = Chips {
    names.forEachIndexed { i, n -> FilterChip(selected == i, { set(i) }, { Text(n) }) }
}

@Composable
private fun Colors(selected: Int, set: (Int) -> Unit) = Chips {
    listOf("⚪" to -1, "⚫" to 0xFF000000.toInt(), "🔴" to 0xFFE53935.toInt(), "🟡" to 0xFFFFD600.toInt(),
        "🟢" to 0xFF00FF00.toInt(), "🔵" to 0xFF203050.toInt())
        .forEach { (n, c) -> FilterChip(selected == c, { set(c) }, { Text(n) }) }
}

@Composable
private fun Property(name: String, value: Float, range: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) {
    Text("$name: ${"%.2f".format(value)}")
    Slider(value, set, valueRange = range)
}
