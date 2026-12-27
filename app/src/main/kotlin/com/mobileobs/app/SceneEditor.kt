package com.mobileobs.app

import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.domain.*
import com.mobileobs.media.SceneBus
import com.mobileobs.media.ScenePreviewView
import kotlin.math.*

@Composable
fun SceneEditor(vm: StudioViewModel) {
    val scenes by vm.scenes.collectAsStateWithLifecycle(emptyList())
    val active by vm.activeId.collectAsStateWithLifecycle(null)
    var selected by remember { mutableStateOf<Long?>(null) }
    var manage by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton({ manage = true }) { Text("Сцены…") }
            scenes.forEach { FilterChip(it.id == active, { vm.select(it.id) }, { Text(it.name) }) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val panel: @Composable (Modifier) -> Unit = { m ->
                Column(m.verticalScroll(rememberScrollState())) {
                    Sources(vm, selected) { selected = it }
                }
            }
            if (maxWidth > maxHeight) Row {
                Stage(vm, selected, Modifier.weight(2f).fillMaxHeight()) { selected = it }
                panel(Modifier.weight(1f))
            } else Column {
                Stage(vm, selected, Modifier.weight(3f).fillMaxWidth()) { selected = it }
                panel(Modifier.weight(2f).fillMaxWidth())
            }
        }
    }
    if (manage) AlertDialog(
        onDismissRequest = { manage = false },
        confirmButton = { TextButton({ manage = false }) { Text("Готово") } },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Scenes(vm) } },
    )
}

private enum class Mode { NONE, MOVE, RESIZE, ROTATE }

private fun rotate(p: Offset, degrees: Float): Offset {
    val a = Math.toRadians(degrees.toDouble())
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    return Offset(p.x * c - p.y * s, p.x * s + p.y * c)
}

private fun Layer.center(cw: Float, ch: Float) = Offset((x + w / 2) * cw, (y + h / 2) * ch)

/** Видимый размер: повторяет вписывание из Compositor.quad. */
private fun Layer.drawn(cw: Float, ch: Float, src: Pair<Int, Int>?): Offset {
    val box = Offset(w * cw, h * ch)
    if (type == LayerType.CAMERA) {
        return cameraBox(shape, fill, box.x, box.y, src?.first ?: 0, src?.second ?: 0).let { Offset(it.first, it.second) }
    }
    val media = type == LayerType.IMAGE || type == LayerType.SCREEN || type == LayerType.BANNER
    if (!media || scale != 0 || src == null || src.first == 0) return box
    val sw = src.first * (1 - cropL - cropR)
    val sh = src.second * (1 - cropT - cropB)
    val s = min(box.x / sw, box.y / sh)
    return Offset(sw * s, sh * s)
}

private fun Layer.scaled(f: Float): Layer {
    val nw = (w * f).coerceIn(0.05f, 2f)
    val nh = (h * f).coerceIn(0.05f, 2f)
    return transformed(x = x + (w - nw) / 2, y = y + (h - nh) / 2, w = nw, h = nh)
}

private fun angle(a: Float) = ((a + 540f) % 360f) - 180f

@Composable
private fun Stage(vm: StudioViewModel, selected: Long?, modifier: Modifier, select: (Long?) -> Unit) {
    val context = LocalContext.current
    val layers by vm.layers.collectAsStateWithLifecycle(emptyList())
    val sizes by SceneBus.sizes.collectAsStateWithLifecycle()
    var draft by remember { mutableStateOf<Layer?>(null) }
    LaunchedEffect(layers) { draft = null }
    val shown = layers.map { if (it.id == draft?.id) draft!! else it }.sortedBy { it.order }
    val latest by rememberUpdatedState(shown)
    val current by rememberUpdatedState(selected)
    val pick by rememberUpdatedState(select)
    // Тот же размер кадра, что выбирает ScreenRecorder
    val size = remember(LocalContext.current.resources.configuration.orientation) {
        val m = DisplayMetrics()
        @Suppress("DEPRECATION")
        context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(m)
        scaledSize(m.widthPixels, m.heightPixels, 720)
    }
    val touch = with(LocalDensity.current) { 28.dp.toPx() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var shift by remember { mutableStateOf(Offset.Zero) }
    var moveStage by remember { mutableStateOf(false) }
    Box(modifier.padding(12.dp).clipToBounds(), contentAlignment = Alignment.Center) {
        Box(Modifier.aspectRatio(size.first.toFloat() / size.second)
            .graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = shift.x, translationY = shift.y)) {
            key(size) {
                AndroidView({ ScenePreviewView(it, size.first, size.second) }, Modifier.fillMaxSize())
            }
            Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val cw = this.size.width.toFloat()
                    val ch = this.size.height.toFloat()
                    fun local(l: Layer, p: Offset) = rotate(p - l.center(cw, ch), -l.rotation)
                    var layer = latest.find { it.id == current && it.visible }
                    var mode = Mode.NONE
                    layer?.takeIf { !it.locked }?.let { l ->
                        val half = l.drawn(cw, ch, sizes[l.id]) / 2f
                        val p = local(l, down.position)
                        if ((p - Offset(0f, -half.y - touch * 1.5f)).getDistance() < touch) mode = Mode.ROTATE
                        else if ((Offset(abs(p.x), abs(p.y)) - half).getDistance() < touch) mode = Mode.RESIZE
                    }
                    if (mode == Mode.NONE) {
                        layer = latest.lastOrNull { l ->
                            val half = l.drawn(cw, ch, SceneBus.sizes.value[l.id]) / 2f
                            val p = local(l, down.position)
                            l.visible && abs(p.x) <= half.x && abs(p.y) <= half.y
                        }
                        pick(layer?.id)
                        if (layer != null) mode = Mode.MOVE
                    }
                    var l = layer ?: return@awaitEachGesture
                    var raw = l // положение без привязки, чтобы объект не «залипал»
                    var changed = false
                    var multi = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val change = pressed.first()
                        val now = change.position
                        val before = change.previousPosition
                        if (mode != Mode.MOVE || pressed.size > 1) raw = l
                        val next = if (pressed.size > 1) {
                            multi = true
                            val pan = event.calculatePan()
                            l.scaled(event.calculateZoom())
                                .let { it.transformed(x = it.x + pan.x / cw, y = it.y + pan.y / ch,
                                    r = angle(it.rotation + event.calculateRotation())) }
                        } else if (multi) l else when (mode) {
                            Mode.MOVE -> change.positionChange().let {
                                raw = raw.transformed(x = raw.x + it.x / cw, y = raw.y + it.y / ch)
                                l.transformed(x = snap(raw.x, raw.w), y = snap(raw.y, raw.h))
                            }
                            Mode.ROTATE -> {
                                val c = l.center(cw, ch)
                                val d = atan2(now.y - c.y, now.x - c.x) - atan2(before.y - c.y, before.x - c.x)
                                l.transformed(r = angle(l.rotation + Math.toDegrees(d.toDouble()).toFloat()))
                            }
                            Mode.RESIZE -> if ((l.type == LayerType.IMAGE || l.type == LayerType.BANNER) && l.scale == 0) {
                                val old = local(l, before).getDistance()
                                if (old > 1f) l.scaled(local(l, now).getDistance() / old) else l
                            } else {
                                val p = local(l, now)
                                val nw = (abs(p.x) * 2 / cw).coerceIn(0.05f, 2f)
                                val nh = (abs(p.y) * 2 / ch).coerceIn(0.05f, 2f)
                                l.transformed(x = l.x + (l.w - nw) / 2, y = l.y + (l.h - nh) / 2, w = nw, h = nh)
                            }
                            Mode.NONE -> l
                        }
                        if (next != l) {
                            l = next
                            changed = true
                            draft = l
                            // Идущая запись видит изменение сразу, в Room — по окончании жеста
                            SceneBus.layers.value = SceneBus.layers.value.map { if (it.id == l.id) l else it }
                        }
                        event.changes.forEach { it.consume() }
                    }
                    if (changed) vm.saveLayer(l)
                }
            }) {
                val w = this.size.width
                val h = this.size.height
                val active = shown.find { it.id == selected }
                val onX = active != null && abs(active.x + active.w / 2 - .5f) < .001f
                val onY = active != null && abs(active.y + active.h / 2 - .5f) < .001f
                drawLine(if (onX) Color.Yellow else Color(0x55FFFFFF), Offset(w / 2, 0f), Offset(w / 2, h))
                drawLine(if (onY) Color.Yellow else Color(0x55FFFFFF), Offset(0f, h / 2), Offset(w, h / 2))
                val l = shown.find { it.id == selected && it.visible } ?: return@Canvas
                val c = l.center(this.size.width, this.size.height)
                val half = l.drawn(this.size.width, this.size.height, sizes[l.id]) / 2f
                fun at(x: Float, y: Float) = c + rotate(Offset(x, y), l.rotation)
                val corners = listOf(at(-half.x, -half.y), at(half.x, -half.y), at(half.x, half.y), at(-half.x, half.y))
                corners.indices.forEach { drawLine(Color.Cyan, corners[it], corners[(it + 1) % 4], 2.dp.toPx()) }
                if (!l.locked) {
                    corners.forEach { drawCircle(Color.White, 7.dp.toPx(), it) }
                    val knob = at(0f, -half.y - touch * 1.5f)
                    drawLine(Color.Cyan, at(0f, -half.y), knob, 2.dp.toPx())
                    drawCircle(Color.Cyan, 9.dp.toPx(), knob)
                }
            }
        }
        if (moveStage) Box(Modifier.matchParentSize().pointerInput(Unit) {
            detectTransformGestures { _, pan, z, _ ->
                zoom = (zoom * z).coerceIn(1f, 4f)
                shift = if (zoom == 1f) Offset.Zero else shift + pan
            }
        })
        Row(Modifier.align(Alignment.BottomEnd)) {
            FilterChip(moveStage, { moveStage = !moveStage }, { Text("✋ Холст") })
            TextButton({ zoom = 1f; shift = Offset.Zero }) { Text("100%") }
        }
    }
}
