package com.mobileobs.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import com.mobileobs.core.Good
import com.mobileobs.core.Warn
import com.mobileobs.domain.Orientation
import com.mobileobs.media.ScenePreviewView
import com.mobileobs.media.Voice
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mobileobs.media.Recorder
import com.mobileobs.media.RecordingService
import com.mobileobs.domain.VideoSettings
import com.mobileobs.domain.canvasSize
import com.mobileobs.media.SceneBus
import com.mobileobs.media.StreamQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mobileobs.media.Streamer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import android.os.SystemClock
import androidx.compose.ui.Alignment
import com.mobileobs.domain.checkRtmp
import com.mobileobs.media.Mixer
import com.mobileobs.media.StreamState
import com.mobileobs.media.avcSupports
import org.json.JSONArray
import org.json.JSONObject

private fun secretKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey("stream", null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder("stream", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
    return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply { init(spec) }.generateKey()
}

private fun seal(text: String): String {
    val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secretKey()) }
    return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
}

private fun open(data: String): String = runCatching {
    val bytes = Base64.decode(data, Base64.NO_WRAP)
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
    String(cipher.doFinal(bytes, 12, bytes.size - 12))
}.getOrDefault("")

private data class Profile(val name: String, val url: String, val key: String, val retries: Int, val delay: Int,
    val height: Int = 720, val fps: Int = 30, val kbps: Int = 3000, val audio: Int = 128, val gop: Int = 2)

private fun load(context: Context): List<Profile> = runCatching {
    val array = JSONArray(context.getSharedPreferences("stream", 0).getString("profiles", "[]"))
    List(array.length()) {
        val j = array.getJSONObject(it)
        Profile(j.getString("name"), j.getString("url"), open(j.getString("key")), j.getInt("retries"), j.getInt("delay"), j.optInt("height", 720), j.optInt("fps", 30),
            j.optInt("kbps", 3000), j.optInt("audio", 128), j.optInt("gop", 2))
    }
}.getOrDefault(emptyList())

private fun store(context: Context, profiles: List<Profile>) {
    val array = JSONArray()
    profiles.forEach {
        array.put(JSONObject().put("name", it.name).put("url", it.url).put("key", seal(it.key))
            .put("retries", it.retries).put("delay", it.delay).put("height", it.height).put("fps", it.fps)
            .put("kbps", it.kbps).put("audio", it.audio).put("gop", it.gop))
    }
    context.getSharedPreferences("stream", 0).edit().putString("profiles", array.toString()).apply()
}

private const val YOUTUBE = "rtmps://a.rtmps.youtube.com:443/live2"
private const val TWITCH = "rtmp://live.twitch.tv/app"

private fun clock(seconds: Long) = "%02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)

private fun copy(context: Context, text: String, secret: Boolean) {
    val clip = ClipData.newPlainText("RTMP", text)
    if (secret && Build.VERSION.SDK_INT >= 33) clip.description.extras =
        PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

private fun unique(name: String, taken: List<String>): String {
    if (name !in taken) return name
    var n = 2
    while ("$name ($n)" in taken) n++
    return "$name ($n)"
}

@Composable
fun StreamPanel(vm: StudioViewModel) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("stream", 0) }
    var profiles by remember {
        mutableStateOf(load(context).ifEmpty { listOf(Profile("YouTube", YOUTUBE, "", 5, 5)) })
    }
    var index by remember {
        mutableIntStateOf(profiles.indexOfFirst { it.name == prefs.getString("last", null) }.coerceAtLeast(0))
    }
    val p = profiles[index.coerceIn(0, profiles.lastIndex)]
    // Сохраняем только после правки: неудачное чтение не должно затереть старые профили
    var changes by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    fun persist() {
        runCatching {
            store(context, profiles)
            prefs.edit().putString("last", profiles[index.coerceIn(0, profiles.lastIndex)].name).apply()
        }.onFailure { message = "Не удалось сохранить: ${it.javaClass.simpleName}" }
    }
    fun update(value: Profile) {
        profiles = profiles.toMutableList().also { it[index] = value }
        changes++
    }
    LaunchedEffect(changes) { if (changes > 0) { delay(400); persist() } }
    DisposableEffect(Unit) { onDispose { if (changes > 0) persist() } }

    var dialog by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var customUrl by remember { mutableStateOf("") }
    val state by Streamer.state.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val finishing by RecordingService.finishing.collectAsStateWithLifecycle()
    val privacy by SceneBus.privacy.collectAsStateWithLifecycle()
    val direct by SceneBus.directSession.collectAsStateWithLifecycle()
    val output by SceneBus.output.collectAsStateWithLifecycle()
    val voice by Voice.settings.collectAsStateWithLifecycle()
    val hide = currentHideMode()
    val capture = rememberCapture(VideoSettings(p.height, p.fps, p.kbps), false, p.audio, p.gop) {
        Streamer.stop("Захват экрана отклонён")
    }
    val custom = p.url != YOUTUBE && p.url != TWITCH
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(500) } }
    val time = clock(if (state.active && state.since > 0) ((now - state.since) / 1000).coerceAtLeast(0) else 0)

    fun add(profile: Profile) {
        profiles = profiles + profile.copy(name = unique(profile.name, profiles.map { it.name }))
        index = profiles.lastIndex
        visible = false
        changes++
    }

    val phone = isPhone()
    val actions: @Composable RowScope.() -> Unit = {
        val size = if (phone) Modifier.weight(1f) else Modifier
        val padding = PaddingValues(horizontal = if (phone) 8.dp else 24.dp)
        Box(size) {
            var open by remember { mutableStateOf(false) }
            OutlinedButton({ open = true }, if (phone) Modifier.fillMaxWidth() else Modifier,
                contentPadding = padding) {
                Icon(Icons.Rounded.Folder, null); Text(" Профили", maxLines = 1)
            }
            ObsMenu(open, { open = false }) {
                profiles.forEachIndexed { i, item ->
                    DropdownMenuItem({ Text(item.name) }, { index = i; visible = false; open = false; changes++ })
                }
            }
        }
        Button({ add(Profile("Новый профиль", "", "", 5, 5)); dialog = "rename" }, size, contentPadding = padding) {
            Icon(Icons.Rounded.Add, null); Text(if (phone) " Создать" else " Создать профиль", maxLines = 1)
        }
    }
    val header: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!phone) {
                Icon(Icons.Rounded.Sensors, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.primary)
                Column(Modifier.weight(1f)) {
                    Text("Трансляция", style = MaterialTheme.typography.titleLarge)
                    Text("Настройка и управление прямой трансляцией (RTMP)", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            actions()
        }
    }

    val left: @Composable ColumnScope.() -> Unit = {
        Card {
            val (pw, ph) = outputSize(360)
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f), contentAlignment = Alignment.Center) {
                key(pw, ph) {
                    AndroidView({ ScenePreviewView(it, pw, ph, composed = true) },
                        Modifier.aspectRatio(pw.toFloat() / ph))
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    visible = false // ключ не должен попасть в эфир
                    persist()
                    Streamer.quality = StreamQuality(VideoSettings(p.height, p.fps, p.kbps), p.gop)
                    Streamer.start(p.url, p.key, p.retries, p.delay)
                    if (!running && Streamer.state.value.active) capture()
                },
                modifier = Modifier.weight(1f).height(60.dp).shadow(12.dp, MaterialTheme.shapes.large,
                    ambientColor = MaterialTheme.colorScheme.primary, spotColor = MaterialTheme.colorScheme.primary),
                shape = MaterialTheme.shapes.large,
                enabled = !state.active && !finishing && p.url.isNotBlank() && (custom || p.key.isNotBlank()),
            ) { Icon(Icons.Rounded.Sensors, null); Text("  Начать трансляцию", maxLines = 1) }
            OutlinedButton({ Streamer.stop() }, Modifier.size(60.dp), enabled = state.active,
                shape = MaterialTheme.shapes.large, contentPadding = PaddingValues(0.dp)) {
                Icon(Icons.Rounded.Stop, "Остановить эфир")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(12.dp).background(
                if (state.live) Good else if (state.active) Warn else Color.Gray, CircleShape))
            Text(if (state.live) "В эфире" else state.status, Modifier.weight(1f))
            Icon(Icons.Rounded.Schedule, null, Modifier.size(18.dp))
            Text(time)
        }
        if (state.error.isNotEmpty()) Text(state.error, color = MaterialTheme.colorScheme.error)
        val privacyTile: @Composable RowScope.() -> Unit = {
            Quick(Icons.Rounded.VisibilityOff, "Приватность", if (privacy) "Вкл" else "Выкл", privacy,
                running && !direct) { SceneBus.privacy.value = !privacy }
        }
        val hideTile: @Composable RowScope.() -> Unit = {
            Quick(Icons.Rounded.PictureInPicture, "Скрытие панели",
                if (hide == HideMode.FREEZE) "Заморозка" else "Размытие", false) {
                setHideMode(context, if (hide == HideMode.FREEZE) HideMode.BLUR else HideMode.FREEZE)
            }
        }
        val voiceTile: @Composable RowScope.() -> Unit = {
            Quick(Icons.Rounded.Mic, "Войсченджер", if (voice.on) voice.preset.title else "Выкл", voice.on) {
                dialog = "voice"
            }
        }
        val statsTile: @Composable RowScope.() -> Unit = {
            Quick(Icons.Rounded.BarChart, "Статистика", "Подробно", false) { dialog = "stats" }
        }
        val tiles = listOf(privacyTile, hideTile, voiceTile, statsTile)
        tiles.chunked(if (phone) 2 else 4).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { it() } }
        }
        Card {
            Text("Статистика эфира", Modifier.padding(10.dp), style = MaterialTheme.typography.titleSmall)
            HorizontalDivider()
            val percent = state.droppedVideo * 100f / maxOf(1L, state.videoSent)
            Row(Modifier.padding(8.dp)) {
                Stat("Время эфира", time)
                Stat("Битрейт", "${state.encoderBps / 1000} кбит/с")
                Stat("FPS", "${state.fps}")
                Stat("Потери кадров", "${state.droppedVideo} (%.1f%%)".format(percent))
            }
        }
    }

    val right: @Composable ColumnScope.() -> Unit = {
        Card {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Профиль трансляции", style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Pick(p.name, profiles.indices.toList(), { profiles[it].name }, Modifier.weight(1f)) {
                        index = it; visible = false; changes++
                    }
                    IconButton({ dialog = "rename" }) { Icon(Icons.Rounded.Edit, "Переименовать") }
                    IconButton({ add(p) }) { Icon(Icons.Rounded.ContentCopy, "Копировать профиль") }
                    IconButton({ dialog = "delete" }, enabled = profiles.size > 1) {
                        Icon(Icons.Rounded.Delete, "Удалить", tint = if (profiles.size > 1)
                            MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
                    }
                }
                Text("Платформа / RTMP", style = MaterialTheme.typography.titleSmall)
                Row(if (phone) Modifier.horizontalScroll(rememberScrollState()) else Modifier,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("YouTube" to YOUTUBE, "Twitch" to TWITCH, "Custom RTMP" to null).forEach { (label, url) ->
                        val selected = if (url == null) custom else p.url == url
                        FilterChip(selected, {
                            if (custom) customUrl = p.url
                            update(p.copy(url = url ?: if (custom) p.url else customUrl))
                        }, { Text(label, maxLines = 1) }, (if (phone) Modifier else Modifier.weight(1f)).height(42.dp))
                    }
                }
                OutlinedTextField(p.url, { update(p.copy(url = it)) }, Modifier.fillMaxWidth(),
                    label = { Text("Server URL (rtmp:// или rtmps://)") }, singleLine = true,
                    trailingIcon = {
                        IconButton({ copy(context, p.url, false) }) { Icon(Icons.Rounded.ContentCopy, "Копировать") }
                    })
                // Во время захвата ключ не показываем: экран уходит зрителям
                OutlinedTextField(p.key, { update(p.copy(key = it)) }, Modifier.fillMaxWidth(),
                    label = { Text("Stream Key") }, singleLine = true,
                    visualTransformation = if (visible && !running) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    trailingIcon = {
                        Row {
                            IconButton({ visible = !visible }, enabled = !running) {
                                Icon(if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, "Показать")
                            }
                            IconButton({ copy(context, p.key, true) }) { Icon(Icons.Rounded.ContentCopy, "Копировать") }
                        }
                    })
                if (custom) Text("Telegram: «Начать трансляцию» → «Другое приложение», скопируйте Server URL и Stream Key.",
                    style = MaterialTheme.typography.bodySmall)
                if (message.isNotEmpty()) Text(message)
            }
        }
        Card {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Параметры трансляции", style = MaterialTheme.typography.titleSmall)
                val metrics = context.resources.displayMetrics
                val heights = remember(p.fps, output.orientation) {
                    listOf(480, 720, 1080, 1440, 2160).filter {
                        val (w, h) = canvasSize(it, output.orientation, metrics.widthPixels, metrics.heightPixels)
                        avcSupports(w, h, p.fps)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Param("Разрешение", "${p.height}p", heights, { "${it}p" }) { update(p.copy(height = it)) }
                    Param("FPS", "${p.fps} FPS", listOf(30, 60), { "$it FPS" }) { update(p.copy(fps = it)) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Param("Битрейт", "${p.kbps} кбит/с", listOf(1500, 2500, 3000, 4500, 6000, 8000, 12000),
                        { "$it кбит/с" }) { update(p.copy(kbps = it)) }
                    Param("Keyframe", "${p.gop} с", listOf(1, 2, 4), { "$it с" }) { update(p.copy(gop = it)) }
                }
                val names = mapOf(Orientation.AUTO to "Авто", Orientation.HORIZONTAL to "Горизонтальная (16:9)",
                    Orientation.VERTICAL to "Вертикальная (9:16)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Эфир кодируется только в H.264, поэтому другого выбора здесь нет
                    Param("Кодек", "H.264 (AVC)", listOf("H.264 (AVC)"), { it }) {}
                    Param("Ориентация", names.getValue(output.orientation), Orientation.entries.toList(),
                        { names.getValue(it) }, !running) { setOrientation(context, it) }
                }
                if (state.active) Text("Изменения параметров применятся при следующем старте.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton({ advanced = !advanced }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Settings, null)
                    Text("  Дополнительные настройки", Modifier.weight(1f))
                    Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                }
                if (advanced) {
                    Text("Битрейт точно: ${p.kbps} кбит/с")
                    Slider(p.kbps.toFloat(), { update(p.copy(kbps = it.toInt())) }, valueRange = 500f..20000f)
                    Text("Переподключение: попыток ${p.retries}")
                    Slider(p.retries.toFloat(), { update(p.copy(retries = it.toInt())) }, valueRange = 0f..20f)
                    Text("Начальная пауза: ${p.delay} с (дальше растёт до 30 с)")
                    Slider(p.delay.toFloat(), { update(p.copy(delay = it.toInt())) }, valueRange = 2f..30f)
                    val scope = rememberCoroutineScope()
                    OutlinedButton({
                        val address = p.url
                        message = "Проверяю сервер…"
                        scope.launch {
                            val error = withContext(Dispatchers.IO) { checkRtmp(address) }
                            message = if (error == null) "RTMP handshake успешен. Ключ и публикация не проверялись."
                            else "Проверка не пройдена: $error"
                        }
                    }) { Text("Проверить сервер") }
                    AudioSources()
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(96, 128, 192).forEach {
                            FilterChip(p.audio == it, { update(p.copy(audio = it)) }, { Text("AAC $it") })
                        }
                    }
                    OutputControls()
                    Text("Запись и плавающая панель", style = MaterialTheme.typography.titleMedium)
                    RecordingPanel(vm)
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 680.dp
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            header()
            if (wide) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(0.9f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = left)
                Column(Modifier.weight(1.1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = right)
            } else Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) { left(); right() }
        }
    }

    when (dialog) {
        "voice" -> VoiceDialog { dialog = "" }
        "stats" -> ObsDialog({ dialog = "" }, { TextButton({ dialog = "" }) { Text("Закрыть") } },
            title = { Text("Статистика") }, text = { Details(state) })
        "rename" -> {
            var name by remember { mutableStateOf(p.name) }
            ObsDialog({ dialog = "" }, {
                TextButton({
                    val others = profiles.filterIndexed { i, _ -> i != index }.map { it.name }
                    update(p.copy(name = unique(name.trim(), others)))
                    dialog = ""
                }, enabled = name.isNotBlank()) { Text("Сохранить") }
            }, title = { Text("Название профиля") },
                text = { OutlinedTextField(name, { name = it }, singleLine = true) })
        }
        "delete" -> ObsDialog({ dialog = "" }, {
            TextButton({
                profiles = profiles.filterIndexed { i, _ -> i != index }
                index = 0
                changes++
                dialog = ""
            }) { Text("Удалить") }
        }, dismissButton = { TextButton({ dialog = "" }) { Text("Отмена") } },
            title = { Text("Удалить профиль «${p.name}»?") })
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Surface(
    Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
) { Column(content = content) }

@Composable
private fun RowScope.Quick(icon: ImageVector, title: String, value: String, on: Boolean, enabled: Boolean = true,
    click: () -> Unit) {
    Surface(onClick = click, enabled = enabled, modifier = Modifier.weight(1f).height(84.dp),
        shape = MaterialTheme.shapes.large,
        color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (on) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center) {
            Icon(icon, null, tint = if (enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline)
            Text(title, maxLines = 2, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
            Text(value, maxLines = 1, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RowScope.Stat(title: String, value: String) =
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        Text(value, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
    }

@Composable
private fun <T> Pick(current: String, options: List<T>, label: (T) -> String, modifier: Modifier = Modifier,
    enabled: Boolean = true, pick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton({ open = true }, Modifier.fillMaxWidth(), enabled = enabled,
            shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text(current, Modifier.weight(1f), maxLines = 1)
            Icon(Icons.Rounded.KeyboardArrowDown, null)
        }
        ObsMenu(open, { open = false }) {
            options.forEach { DropdownMenuItem({ Text(label(it)) }, { pick(it); open = false }) }
        }
    }
}

@Composable
private fun <T> RowScope.Param(title: String, current: String, options: List<T>, label: (T) -> String,
    enabled: Boolean = true, pick: (T) -> Unit) = Column(Modifier.weight(1f)) {
    Text(title, style = MaterialTheme.typography.labelMedium)
    Pick(current, options, label, Modifier.fillMaxWidth(), enabled, pick)
}

@Composable
private fun Details(state: StreamState) {
    val meters by Mixer.meters.collectAsStateWithLifecycle()
    Column {
        if (state.info.isNotEmpty()) Text(state.info)
        Text("Отправка в сеть: ${state.networkBps / 8000} КБ/с · всего ${state.bytes / 1_000_000} МБ")
        Text("Потеряно: видео ${state.droppedVideo}, аудио ${state.droppedAudio}")
        Text("AAC: ${state.audioPerSecond} пакетов/с")
        Text("Системный звук: ${meters.systemState}")
        Text("Микрофон: ${meters.micState}")
        if (state.active) OutlinedButton({ Streamer.reconnect() }) { Text("Переподключить") }
    }
}

/** Те же настройки, что в Audio Mixer: они общие для записи и эфира. */
@Composable
private fun AudioSources() {
    val s by Mixer.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var hint by remember { mutableStateOf("") }
    fun warn(on: Boolean) {
        val granted = context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        hint = if (on && !granted) "Разрешение на звук запрашивается при запуске захвата. " +
            "Если захват уже идёт, остановите его и запустите заново." else ""
    }
    Text("Звук", style = MaterialTheme.typography.titleMedium)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(s.systemOn, { Mixer.settings.value = s.copy(systemOn = it); warn(it) })
        Text("Системный звук ${(s.systemGain * 100).toInt()}%")
    }
    Slider(s.systemGain, { Mixer.settings.value = s.copy(systemGain = it) }, valueRange = 0f..2f, enabled = s.systemOn)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Switch(s.micOn, { Mixer.settings.value = s.copy(micOn = it); warn(it) })
        Text("Микрофон ${(s.micGain * 100).toInt()}%")
    }
    Slider(s.micGain, { Mixer.settings.value = s.copy(micGain = it) }, valueRange = 0f..2f, enabled = s.micOn)
    if (hint.isNotEmpty()) Text(hint)
}

/** Запуск эфира с последним сохранённым профилем; без профиля открывает настройки. */
@Composable
fun StreamButton(vm: StudioViewModel, setup: () -> Unit) {
    val context = LocalContext.current
    val last = context.getSharedPreferences("stream", 0).getString("last", null)
    val all = load(context)
    val p = all.firstOrNull { it.name == last } ?: all.firstOrNull()
    val state by Streamer.state.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val finishing by RecordingService.finishing.collectAsStateWithLifecycle()
    val capture = rememberCapture(VideoSettings(p?.height ?: 720, p?.fps ?: 30, p?.kbps ?: 3000), false,
        p?.audio ?: 128, p?.gop ?: 2) { Streamer.stop("Захват экрана отклонён") }
    Button({
        if (state.active) Streamer.stop()
        else if (p == null || p.url.isBlank() || (p.key.isBlank() && (p.url == YOUTUBE || p.url == TWITCH))) setup()
        else {
            Streamer.quality = StreamQuality(VideoSettings(p.height, p.fps, p.kbps), p.gop)
            Streamer.start(p.url, p.key, p.retries, p.delay)
            if (!running && Streamer.state.value.active) capture()
        }
    }, Modifier.fillMaxWidth().height(52.dp), enabled = state.active || !finishing,
        shape = MaterialTheme.shapes.medium,
        colors = if (state.active) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
        else ButtonDefaults.buttonColors()) {
        Text(if (state.active) "Остановить эфир" else "Начать трансляцию", maxLines = 1)
    }
}
