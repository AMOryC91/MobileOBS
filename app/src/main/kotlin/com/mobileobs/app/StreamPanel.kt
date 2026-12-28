package com.mobileobs.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.foundation.horizontalScroll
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

@Composable
fun StreamPanel(vm: StudioViewModel) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("stream", 0) }
    var profiles by remember { mutableStateOf(load(context)) }
    var p by remember {
        mutableStateOf(
            profiles.firstOrNull { it.name == prefs.getString("last", null) }
                ?: profiles.firstOrNull() ?: Profile("YouTube", YOUTUBE, "", 5, 5),
        )
    }
    var visible by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val state by Streamer.state.collectAsStateWithLifecycle()
    val running by RecordingService.running.collectAsStateWithLifecycle()
    val finishing by RecordingService.finishing.collectAsStateWithLifecycle()
    val capture = rememberCapture(VideoSettings(p.height, p.fps, p.kbps), false, p.audio, p.gop) {
        Streamer.stop("Захват экрана отклонён")
    }
    val custom = p.url != YOUTUBE && p.url != TWITCH

    val controls: @Composable () -> Unit = {
        Button(
            onClick = {
                if (state.active) Streamer.stop() else {
                    visible = false // ключ не должен попасть в эфир
                    prefs.edit().putString("last", p.name).apply()
                    Streamer.quality = StreamQuality(VideoSettings(p.height, p.fps, p.kbps), p.gop)
                    Streamer.start(p.url, p.key, p.retries, p.delay)
                    if (!running && Streamer.state.value.active) capture()
                }
            },
            modifier = Modifier.fillMaxWidth().height(64.dp),
            enabled = state.active || (!finishing && p.url.isNotBlank() && (custom || p.key.isNotBlank())),
            colors = if (state.active) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            else ButtonDefaults.buttonColors(),
        ) { Text(if (state.active) "Stop Streaming" else "Start Streaming", style = MaterialTheme.typography.titleLarge) }
        Statistics(state)
        RecordingPanel(vm)
    }

    val preview: @Composable () -> Unit = {
        OutputPreview(p.height)
    }

    val settings: @Composable () -> Unit = {
        Text("Профиль", style = MaterialTheme.typography.titleMedium)
        Chips(profiles.map { it.name to it }, p) { p = it }
        Chips(listOf("YouTube" to p.copy(url = YOUTUBE), "Twitch" to p.copy(url = TWITCH),
            "Custom RTMP" to p.copy(url = if (custom) p.url else "")), p) { p = it }
        OutlinedTextField(p.name, { p = p.copy(name = it) }, Modifier.fillMaxWidth(),
            label = { Text("Название профиля") }, singleLine = true)
        OutlinedTextField(p.url, { p = p.copy(url = it) }, Modifier.fillMaxWidth(),
            label = { Text("Server URL (rtmp:// или rtmps://)") }, singleLine = true)
        if (custom) Text("Telegram: «Начать трансляцию» → «Другое приложение», скопируйте сюда Server URL и Stream Key.")
        OutlinedTextField(p.key, { p = p.copy(key = it) }, Modifier.fillMaxWidth(),
            label = { Text("Stream Key") }, singleLine = true,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { TextButton({ visible = !visible }) { Text(if (visible) "Скрыть" else "Показать") } })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                message = runCatching {
                    profiles = profiles.filter { it.name != p.name } + p
                    store(context, profiles)
                    prefs.edit().putString("last", p.name).apply()
                    "Профиль сохранён"
                }.getOrElse { "Не удалось сохранить: ${it.javaClass.simpleName}" }
            }, enabled = p.name.isNotBlank()) { Text("Сохранить") }
            TextButton({
                runCatching { profiles = profiles.filter { it.name != p.name }; store(context, profiles) }
                message = "Профиль удалён"
            }) { Text("Удалить") }
        }
        val scope = rememberCoroutineScope()
        TextButton({
            val address = p.url
            message = "Проверяю сервер…"
            scope.launch {
                val error = withContext(Dispatchers.IO) { checkRtmp(address) }
                message = if (error == null) "RTMP handshake успешен. Ключ и публикация не проверялись."
                else "Проверка не пройдена: $error"
            }
        }) { Text("Проверить сервер") }
        if (message.isNotEmpty()) Text(message)

        Text("Видео (применяется при следующем старте)", style = MaterialTheme.typography.titleMedium)
        Chips(listOf("Low" to p.copy(height = 480, fps = 30, kbps = 1500),
            "Medium" to p.copy(height = 720, fps = 30, kbps = 3000),
            "High" to p.copy(height = 1080, fps = 30, kbps = 6000)), p) { p = it }
        val metrics = context.resources.displayMetrics
        val output by SceneBus.output.collectAsStateWithLifecycle()
        val heights = remember(p.fps, output.orientation) {
            listOf(480, 720, 1080, 1440, 2160).filter {
                val (w, h) = canvasSize(it, output.orientation, metrics.widthPixels, metrics.heightPixels)
                avcSupports(w, h, p.fps)
            }
        }
        Chips(heights.map { "${it}p" to p.copy(height = it) }, p) { p = it }
        Chips(listOf(30, 60).map { "$it FPS" to p.copy(fps = it) }, p) { p = it }
        Text("Bitrate: ${p.kbps} кбит/с")
        Slider(p.kbps.toFloat(), { p = p.copy(kbps = it.toInt()) }, valueRange = 500f..20000f)
        Chips(listOf(1, 2, 4).map { "Keyframe $it с" to p.copy(gop = it) }, p) { p = it }

        OutputControls()

        AudioSources()
        Chips(listOf(96, 128, 192).map { "AAC $it" to p.copy(audio = it) }, p) { p = it }
        if (running) Text("Битрейт AAC меняется только после остановки всего захвата.")

        Text("Переподключение: попыток ${p.retries}")
        Slider(p.retries.toFloat(), { p = p.copy(retries = it.toInt()) }, valueRange = 0f..20f)
        Text("Начальная пауза: ${p.delay} с (дальше растёт до 30 с)")
        Slider(p.delay.toFloat(), { p = p.copy(delay = it.toInt()) }, valueRange = 2f..30f)
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 720.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { preview(); controls() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { settings() }
        } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { controls(); preview(); settings() }
    }
}

@Composable
private fun Chips(items: List<Pair<String, Profile>>, current: Profile, pick: (Profile) -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp),
) { items.forEach { (label, value) -> FilterChip(current == value, { pick(value) }, { Text(label) }) } }

@Composable
private fun Statistics(state: StreamState) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { now = SystemClock.elapsedRealtime(); delay(1000) } }
    Text(if (state.live) "● LIVE" else state.status, style = MaterialTheme.typography.titleLarge)
    if (state.error.isNotEmpty()) Text(state.error, color = MaterialTheme.colorScheme.error)
    if (!state.active) return
    val seconds = if (state.since > 0) ((now - state.since) / 1000).coerceAtLeast(0) else 0
    Text("Время: %02d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60))
    if (state.info.isNotEmpty()) Text(state.info)
    Text("Bitrate кодеров: ${state.encoderBps / 1000} кбит/с · FPS: ${state.fps}")
    Text("Отправка в сеть: ${state.networkBps / 8000} КБ/с · всего ${state.bytes / 1_000_000} МБ")
    Text("Потеряно кадров: видео ${state.droppedVideo}, аудио ${state.droppedAudio}")
    val meters by Mixer.meters.collectAsStateWithLifecycle()
    Text("AAC: ${state.audioPerSecond} пакетов/с\nСистемный звук: ${meters.systemState}\nМикрофон: ${meters.micState}")
    OutlinedButton({ Streamer.reconnect() }) { Text("Переподключить") }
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
