package com.mobileobs.app

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.Layer
import com.mobileobs.media.CameraHub

@Composable
fun AddCamera(add: (String) -> Unit) {
    val context = LocalContext.current
    var message by remember { mutableStateOf("") }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val first = CameraHub.cameras(context).firstOrNull()
        if (!granted) message = "Без разрешения камера не работает. Его можно выдать в настройках приложения."
        else if (first == null) message = "Камеры не найдены"
        else { message = ""; add(first.first) }
    }
    TextButton({ ask.launch(Manifest.permission.CAMERA) }) { Text("+Камера") }
    if (message.isNotEmpty()) Text(message)
}

@Composable
fun CameraProps(l: Layer, save: (Layer) -> Unit) {
    val context = LocalContext.current
    val status by CameraHub.status.collectAsStateWithLifecycle()
    if (status.isNotEmpty()) Text(status, color = MaterialTheme.colorScheme.error)
    @Composable fun chips(items: List<Pair<Boolean, Pair<String, Layer>>>) =
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            items.forEach { (on, item) -> FilterChip(on, { save(item.second) }, { Text(item.first) }) }
        }
    chips(CameraHub.cameras(context).map { (id, name) -> (l.content == id) to (name to l.copy(content = id)) })
    chips(listOf("Прямоуг.", "Скруглён.", "Квадрат", "Круг").mapIndexed { i, n -> (l.shape == i) to (n to l.copy(shape = i)) })
    chips(listOf(
        !l.fill to ("Fit" to l.copy(fill = false, scale = 0)),
        (l.fill && l.scale != 2) to ("Fill" to l.copy(fill = true, scale = 1)),
        (l.scale == 2) to ("Stretch" to l.copy(fill = true, scale = 2)),
        l.mirrorPreview to ("Зеркало: превью" to l.copy(mirrorPreview = !l.mirrorPreview)),
        l.mirrorRecord to ("Зеркало: запись" to l.copy(mirrorRecord = !l.mirrorRecord)),
        (l.turn != 0) to ("Кадр ${l.turn * 90}°" to l.copy(turn = (l.turn + 1) % 4)),
    ))
    val (sizes, rates) = remember(l.content) { CameraHub.modes(context, l.content) }
    Text("Разрешение")
    chips(sizes.map { (l.camW == it.width && l.camH == it.height) to
        ("${it.width}×${it.height}" to l.copy(camW = it.width, camH = it.height)) })
    Text("FPS")
    chips((listOf(0) + rates).map { (l.fps == it) to ((if (it == 0) "Авто" else "$it") to l.copy(fps = it)) })
    if (l.shape == 1) {
        Text("Скругление")
        Slider(l.radius, { save(l.copy(radius = it)) }, valueRange = 0f..0.5f)
    }
    Text("Рамка")
    Slider(l.border, { save(l.copy(border = it)) }, valueRange = 0f..0.1f)
    chips(listOf("Белая" to -1, "Красная" to 0xFFE53935.toInt(), "Зелёная" to 0xFF00FF00.toInt(), "Чёрная" to 0xFF000000.toInt())
        .map { (n, c) -> (l.color == c) to (n to l.copy(color = c)) })
}
